package com.avik.engine.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.SoundPool
import com.avik.engine.core.ports.AudioPort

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
        soundPool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) {
                synchronized(lock) {
                    loadedPoolIds.add(sampleId)
                }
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
        synchronized(lock) {
            synthBuffers[soundId] = samples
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
        val safePitch = pitch.coerceIn(0.5f, 2f)

        val pcmToPlay: ShortArray = synchronized(lock) {
            if (released || muted || pausedByLifecycle || safeVol <= 0f) return

            val poolId = soundPoolIds[soundId]
            if (poolId != null && poolId in loadedPoolIds) {
                soundPool.play(poolId, safeVol, safeVol, 1, 0, safePitch)
                return
            }
            synthBuffers[soundId] ?: return
        }

        // Build and write AudioTrack outside lock to avoid stalling callers.
        val prepared = buildAndWriteTrack(pcmToPlay, safeVol, safePitch) ?: return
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
            runQuietly { prepared.track.play() }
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
                .setBufferSizeInBytes(pcm.size * 2)
                .build()
        } catch (_: Throwable) {
            return null
        }

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            return null
        }

        val written = track.write(pcm, 0, pcm.size)
        if (written <= 0) {
            track.release()
            return null
        }

        val targetRate = (sampleRate * pitch).toInt().coerceIn(8_000, 96_000)
        track.setPlaybackRate(targetRate)
        track.setVolume(volume)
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
        runQuietly { track.stop() }
        runQuietly { track.release() }
    }

    private inline fun runQuietly(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
            // Best-effort audio teardown/resume call.
        }
    }

    companion object {
        private const val DUCK_FACTOR = 0.25f
    }
}