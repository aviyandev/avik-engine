package com.avik.engine.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.SoundPool
import android.util.Log
import com.avik.engine.core.ports.AudioPort
import java.io.File
import kotlin.math.abs

/**
 * Android AudioPort combining procedural PCM synthesis, SoundPool SFX,
 * MediaPlayer BGM, AudioFocus ducking, and non-blocking audio creation outside the state lock.
 */
class AndroidAudioEngine(
    context: Context,
    loadDefaultPresets: Boolean = true,
    private val sampleRate: Int = SynthGenerator.DEFAULT_SAMPLE_RATE,
    maxPoolStreams: Int = 8,
    private val maxActiveSynthTracks: Int = 10
) : AudioPort {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val lock = Any()

    private val gameAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val soundPool = SoundPool.Builder()
        .setMaxStreams(maxPoolStreams)
        .setAudioAttributes(gameAttributes)
        .build()

    private val soundPoolIds = mutableMapOf<String, Int>()
    private val loadedPoolIds = mutableSetOf<Int>()
    private val synthBuffers = mutableMapOf<String, ShortArray>()
    private val musicResIds = mutableMapOf<String, Int>()
    private val warnedUnknownSfxIds = mutableSetOf<String>()
    private var debugPlayLogCount = 0

    private class ActiveTrack(
        val track: AudioTrack,
        val expectedFrames: Int,
        val endNanos: Long
    )

    private val activeTracks = mutableListOf<ActiveTrack>()

    private var mediaPlayer: MediaPlayer? = null
    private var musicGeneration: Long = 0L
    private var musicShouldBePlaying: Boolean = false
    private var currentMusicVolume: Float = 1f
    private var muted: Boolean = false
    private var pausedByLifecycle: Boolean = false
    private var pausedByFocus: Boolean = false
    private var isDucked: Boolean = false
    private var released: Boolean = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                synchronized(lock) {
                    isDucked = true
                    applyMusicVolumeLocked()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                val toPause = synchronized(lock) {
                    pausedByFocus = true
                    mediaPlayer
                }
                pausePlayerQuietly(toPause)
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                val toStop = synchronized(lock) {
                    musicGeneration++
                    musicShouldBePlaying = false
                    pausedByFocus = false
                    isDucked = false
                    detachMediaPlayerLocked()
                }
                stopAndReleasePlayer(toStop)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                val toResume = synchronized(lock) {
                    pausedByFocus = false
                    isDucked = false
                    applyMusicVolumeLocked()
                    if (musicShouldBePlaying && !pausedByLifecycle && !muted) mediaPlayer else null
                }
                startPlayerQuietly(toResume)
            }
        }
    }

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(gameAttributes)
        .setOnAudioFocusChangeListener(focusListener)
        .build()

    init {
        logAudioEnvironment()
        soundPool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) {
                synchronized(lock) {
                    loadedPoolIds.add(sampleId)
                }
                Log.d(TAG, "SoundPool loaded sampleId=$sampleId status=0")
            } else {
                Log.w(TAG, "SoundPool load failed sampleId=$sampleId status=$status")
            }
        }
        if (loadDefaultPresets) {
            DefaultSfxPresets.ALL.forEach { (id, patch) ->
                registerSynthSfx(id, patch)
            }
        }
    }

    fun registerSynthSfx(soundId: String, patch: SynthPatch) {
        val samples = SynthGenerator.generatePcm16(patch, sampleRate)
        var peak = 0
        for (s in samples) {
            val a = abs(s.toInt())
            if (a > peak) peak = a
        }
        Log.d(TAG, "registerSynthSfx id=$soundId samples=${samples.size} rate=$sampleRate peak=$peak")

        synchronized(lock) {
            synthBuffers[soundId] = samples
        }

        // Cache tiny WAV on disk and load into SoundPool so OEM HALs don't drop short static AudioTracks.
        try {
            val wavBytes = SynthGenerator.encodeWav16Mono(samples, sampleRate)
            val safeName = soundId.replace(SAFE_FILENAME_REGEX, "_")
            val wavFile = File(appContext.cacheDir, "avik_sfx_${safeName}_$sampleRate.wav")
            if (!wavFile.exists() || wavFile.length() != wavBytes.size.toLong()) {
                wavFile.writeBytes(wavBytes)
            }
            val sampleId = soundPool.load(wavFile.absolutePath, 1)
            if (sampleId > 0) {
                synchronized(lock) {
                    soundPoolIds[soundId] = sampleId
                }
            } else {
                Log.w(TAG, "soundPool.load returned invalid sampleId=$sampleId for '$soundId'")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "WAV cache SoundPool load failed for '$soundId', falling back to AudioTrack: ${t.message}", t)
        }
    }

    fun registerSfxRes(soundId: String, rawResId: Int) {
        val sampleId = soundPool.load(appContext, rawResId, 1)
        synchronized(lock) {
            soundPoolIds[soundId] = sampleId
        }
    }

    fun registerMusicRes(trackId: String, rawResId: Int) {
        synchronized(lock) {
            musicResIds[trackId] = rawResId
        }
    }

    override fun playSfx(soundId: String, volume: Float, pitch: Float) {
        val safeVol = volume.coerceIn(0f, 1f)
        // SoundPool.play supports rate in [0.5f..2.0f].
        val safePitch = pitch.coerceIn(0.5f, 2f)

        var poolSampleId: Int? = null
        var logDetail = false
        val pcmToPlay: ShortArray? = synchronized(lock) {
            if (released || muted || pausedByLifecycle || safeVol <= 0f) {
                if (debugPlayLogCount < MAX_DEBUG_PLAY_LOGS) {
                    debugPlayLogCount++
                    Log.d(
                        TAG,
                        "playSfx skipped id=$soundId released=$released muted=$muted paused=$pausedByLifecycle vol=$safeVol"
                    )
                }
                return
            }
            if (debugPlayLogCount < MAX_DEBUG_PLAY_LOGS) {
                debugPlayLogCount++
                logDetail = true
            }

            val id = soundPoolIds[soundId]
            if (id != null && id in loadedPoolIds) {
                poolSampleId = id
                null
            } else {
                val fallback = synthBuffers[soundId]
                if (fallback == null) {
                    if (warnedUnknownSfxIds.add(soundId)) {
                        Log.w(TAG, "playSfx: unknown soundId='$soundId'")
                    }
                    return
                }
                fallback
            }
        }

        poolSampleId?.let { sampleId ->
            val streamId = soundPool.play(sampleId, safeVol, safeVol, 1, 0, safePitch)
            if (streamId == 0) {
                Log.w(TAG, "SoundPool.play returned streamId=0 for id=$soundId sampleId=$sampleId vol=$safeVol pitch=$safePitch")
            } else if (logDetail) {
                Log.d(TAG, "playSfx id=$soundId backend=SoundPool streamId=$streamId vol=$safeVol pitch=$safePitch")
            }
            return
        }

        val pcm = pcmToPlay ?: return

        // AudioTrack fallback while SoundPool sample is still loading (or if load failed).
        val prepared = buildAndWriteTrack(pcm, safeVol, safePitch) ?: return
        val evicted = mutableListOf<AudioTrack>()
        var shouldStart = false

        synchronized(lock) {
            if (!released && !muted && !pausedByLifecycle) {
                pruneFinishedTracksLocked(evicted)
                while (activeTracks.size >= maxActiveSynthTracks) {
                    evicted.add(activeTracks.removeAt(0).track)
                }
                activeTracks.add(prepared)
                shouldStart = true
            }
        }

        if (shouldStart) {
            try {
                prepared.track.play()
                if (logDetail) {
                    Log.d(
                        TAG,
                        "playSfx id=$soundId backend=AudioTrackFallback state=${prepared.track.state} " +
                            "playState=${prepared.track.playState} head=${prepared.track.playbackHeadPosition} " +
                            "vol=$safeVol pitch=$safePitch"
                    )
                }
            } catch (t: Throwable) {
                Log.w(TAG, "AudioTrack.play() failed for '$soundId': ${t.message}", t)
                evicted.add(prepared.track)
            }
        } else {
            evicted.add(prepared.track)
        }
        for (old in evicted) {
            releaseTrackSafely(old)
        }
    }

    override fun playMusic(trackId: String, volume: Float, loop: Boolean) {
        val safeVol = volume.coerceIn(0f, 1f)
        val (resId, gen, oldPlayer, shouldRequestFocus) = synchronized(lock) {
            if (released) return
            val id = musicResIds[trackId] ?: return
            musicGeneration++
            currentMusicVolume = safeVol
            musicShouldBePlaying = true
            pausedByFocus = false
            isDucked = false
            PlaybackPrep(
                resId = id,
                generation = musicGeneration,
                oldPlayer = detachMediaPlayerLocked(),
                requestFocus = !muted && !pausedByLifecycle
            )
        }

        stopAndReleasePlayer(oldPlayer)
        if (shouldRequestFocus) {
            audioManager.requestAudioFocus(focusRequest)
        }

        // Create MediaPlayer outside lock.
        val newPlayer = try {
            MediaPlayer.create(appContext, resId)
        } catch (_: Throwable) {
            null
        } ?: return

        var keepAndStart = false
        var appliedVol = 0f
        synchronized(lock) {
            if (!released && musicGeneration == gen) {
                newPlayer.isLooping = loop
                mediaPlayer = newPlayer
                appliedVol = effectiveMusicVolumeLocked()
                keepAndStart = !muted && !pausedByLifecycle && !pausedByFocus
            }
        }

        if (keepAndStart) {
            runQuietly { newPlayer.setVolume(appliedVol, appliedVol) }
            runQuietly { newPlayer.start() }
        } else {
            val stale = synchronized(lock) {
                if (mediaPlayer === newPlayer) {
                    runQuietly { newPlayer.setVolume(0f, 0f) }
                    null
                } else {
                    newPlayer
                }
            }
            stopAndReleasePlayer(stale)
        }
    }

    override fun stopMusic() {
        val oldPlayer = synchronized(lock) {
            musicGeneration++
            musicShouldBePlaying = false
            pausedByFocus = false
            isDucked = false
            detachMediaPlayerLocked()
        }
        stopAndReleasePlayer(oldPlayer)
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    override fun setMuted(muted: Boolean) {
        val (toEvict, resumeSoundPool, toResumeMusic) = synchronized(lock) {
            this.muted = muted
            applyMusicVolumeLocked()
            if (muted) {
                val tracks = drainTracksLocked()
                MuteAction(tracks, resumePool = false, resumePlayer = null)
            } else {
                val canPlay = !released && !pausedByLifecycle
                val player = if (canPlay && musicShouldBePlaying && !pausedByFocus) mediaPlayer else null
                MuteAction(emptyList(), resumePool = canPlay, resumePlayer = player)
            }
        }

        if (muted) {
            soundPool.autoPause()
            for (t in toEvict) releaseTrackSafely(t)
        } else {
            if (resumeSoundPool) soundPool.autoResume()
            startPlayerQuietly(toResumeMusic)
        }
    }

    fun isMuted(): Boolean = synchronized(lock) { muted }

    override fun stopAll() {
        val (tracks, oldPlayer) = synchronized(lock) {
            musicGeneration++
            musicShouldBePlaying = false
            pausedByFocus = false
            isDucked = false
            drainTracksLocked() to detachMediaPlayerLocked()
        }
        soundPool.autoPause()
        for (t in tracks) releaseTrackSafely(t)
        stopAndReleasePlayer(oldPlayer)
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    fun onPause() {
        val toPause = synchronized(lock) {
            pausedByLifecycle = true
            mediaPlayer
        }
        soundPool.autoPause()
        pausePlayerQuietly(toPause)
    }

    fun onResume() {
        val (resumePool, toResume) = synchronized(lock) {
            if (released) return
            pausedByLifecycle = false
            applyMusicVolumeLocked()
            val canResume = !muted
            val player = if (canResume && musicShouldBePlaying && !pausedByFocus) mediaPlayer else null
            canResume to player
        }
        if (resumePool) soundPool.autoResume()
        startPlayerQuietly(toResume)
    }

    fun release() {
        val (tracks, oldPlayer) = synchronized(lock) {
            if (released) return
            released = true
            musicGeneration++
            musicShouldBePlaying = false
            synthBuffers.clear()
            soundPoolIds.clear()
            loadedPoolIds.clear()
            musicResIds.clear()
            drainTracksLocked() to detachMediaPlayerLocked()
        }
        for (t in tracks) releaseTrackSafely(t)
        stopAndReleasePlayer(oldPlayer)
        runQuietly { soundPool.release() }
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    private data class PlaybackPrep(
        val resId: Int,
        val generation: Long,
        val oldPlayer: MediaPlayer?,
        val requestFocus: Boolean
    )

    private data class MuteAction(
        val evictedTracks: List<AudioTrack>,
        val resumePool: Boolean,
        val resumePlayer: MediaPlayer?
    )

    private fun buildAndWriteTrack(pcm: ShortArray, volume: Float, pitch: Float): ActiveTrack? {
        val minBufBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val requiredSamples = if (minBufBytes > 0) {
            maxOf(pcm.size, (minBufBytes + 1) / 2)
        } else {
            pcm.size
        }
        val targetPcm = if (requiredSamples > pcm.size) pcm.copyOf(requiredSamples) else pcm

        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(gameAttributes)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(targetPcm.size * 2)
                .build()
        } catch (t: Throwable) {
            Log.w(TAG, "AudioTrack.Builder.build() failed (samples=${targetPcm.size}, rate=$sampleRate): ${t.message}", t)
            return null
        }

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            Log.w(TAG, "AudioTrack not initialized: state=${track.state}, bufferBytes=${targetPcm.size * 2}")
            track.release()
            return null
        }

        val written = track.write(targetPcm, 0, targetPcm.size)
        if (written <= 0) {
            Log.w(TAG, "AudioTrack.write() failed: code=$written, expected=${targetPcm.size}")
            track.release()
            return null
        }
        if (written < targetPcm.size) {
            Log.w(TAG, "AudioTrack.write() partial write: written=$written/${targetPcm.size}")
        }

        val targetRate = (sampleRate * pitch).toInt().coerceIn(8_000, 96_000)
        val rateStatus = try {
            track.setPlaybackRate(targetRate)
        } catch (t: Throwable) {
            Log.w(TAG, "AudioTrack.setPlaybackRate($targetRate) threw: ${t.message}", t)
            AudioTrack.ERROR_INVALID_OPERATION
        }
        if (rateStatus != AudioTrack.SUCCESS) {
            Log.w(TAG, "AudioTrack.setPlaybackRate($targetRate) returned status=$rateStatus")
        }

        val volStatus = try {
            track.setVolume(volume)
        } catch (t: Throwable) {
            Log.w(TAG, "AudioTrack.setVolume($volume) threw: ${t.message}", t)
            AudioTrack.ERROR_INVALID_OPERATION
        }
        if (volStatus != AudioTrack.SUCCESS) {
            Log.w(TAG, "AudioTrack.setVolume($volume) returned status=$volStatus")
        }

        val durationNanos = (pcm.size.toDouble() / targetRate.toDouble() * 1_000_000_000.0).toLong()
        return ActiveTrack(track, pcm.size, System.nanoTime() + durationNanos + 40_000_000L)
    }

    private fun effectiveMusicVolumeLocked(): Float {
        if (muted) return 0f
        return if (isDucked) currentMusicVolume * DUCK_FACTOR else currentMusicVolume
    }

    private fun applyMusicVolumeLocked() {
        val vol = effectiveMusicVolumeLocked()
        val player = mediaPlayer ?: return
        runQuietly { player.setVolume(vol, vol) }
    }

    private fun detachMediaPlayerLocked(): MediaPlayer? {
        val player = mediaPlayer
        mediaPlayer = null
        return player
    }

    private fun pruneFinishedTracksLocked(outEvicted: MutableList<AudioTrack>) {
        val now = System.nanoTime()
        val iterator = activeTracks.iterator()
        while (iterator.hasNext()) {
            val item = iterator.next()
            val finished = now >= item.endNanos ||
                try {
                    item.track.playbackHeadPosition >= item.expectedFrames
                } catch (_: Throwable) {
                    true
                }
            if (finished) {
                outEvicted.add(item.track)
                iterator.remove()
            }
        }
    }

    private fun drainTracksLocked(): List<AudioTrack> {
        if (activeTracks.isEmpty()) return emptyList()
        val copy = activeTracks.map { it.track }
        activeTracks.clear()
        return copy
    }

    private fun pausePlayerQuietly(player: MediaPlayer?) {
        player ?: return
        runQuietly {
            if (player.isPlaying) player.pause()
        }
    }

    private fun startPlayerQuietly(player: MediaPlayer?) {
        player ?: return
        runQuietly {
            if (!player.isPlaying) player.start()
        }
    }

    private fun stopAndReleasePlayer(player: MediaPlayer?) {
        player ?: return
        runQuietly {
            if (player.isPlaying) player.stop()
        }
        runQuietly { player.release() }
    }

    private fun releaseTrackSafely(track: AudioTrack) {
        runQuietly {
            if (track.playState != AudioTrack.PLAYSTATE_STOPPED) {
                track.stop()
            }
        }
        runQuietly { track.release() }
    }

    private fun logAudioEnvironment() {
        try {
            val vol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val ringer = audioManager.ringerMode
            val musicActive = audioManager.isMusicActive
            val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .joinToString(",") { "${it.type}" }
            Log.d(
                TAG,
                "AudioInit streamMusic=$vol/$maxVol ringerMode=$ringer isMusicActive=$musicActive outputDeviceTypes=[$devices]"
            )
        } catch (t: Throwable) {
            Log.w(TAG, "logAudioEnvironment failed: ${t.message}")
        }
    }

    private inline fun runQuietly(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
            // Best-effort audio teardown/resume call.
        }
    }

    companion object {
        private const val TAG = "AvikAudio"
        private const val DUCK_FACTOR = 0.25f
        private const val MAX_DEBUG_PLAY_LOGS = 12
        private val SAFE_FILENAME_REGEX = Regex("[^a-zA-Z0-9_-]")
    }
}