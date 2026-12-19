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
 * Android AudioPort combining:
 * - Zero-asset procedural PCM synthesis (AudioTrack static buffers)
 * - Optional sampled SFX (SoundPool from raw res IDs)
 * - Optional looping BGM (MediaPlayer from raw res IDs)
 * - AudioFocus handling and safe resource cleanup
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
    private var currentMusicVolume: Float = 1f
    private var muted: Boolean = false
    private var pausedByFocus: Boolean = false
    private var released: Boolean = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        synchronized(lock) {
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    if (mediaPlayer?.isPlaying == true) {
                        mediaPlayer?.pause()
                        pausedByFocus = true
                    }
                }
                AudioManager.AUDIOFOCUS_LOSS -> {
                    stopMusicInternal()
                    pausedByFocus = false
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    if (pausedByFocus && !muted) {
                        pausedByFocus = false
                        runQuietly { mediaPlayer?.start() }
                    }
                }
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

        synchronized(lock) {
            if (released || muted || safeVol <= 0f) return

            val poolId = soundPoolIds[soundId]
            if (poolId != null && poolId in loadedPoolIds) {
                soundPool.play(poolId, safeVol, safeVol, 1, 0, safePitch)
                return
            }

            val pcm = synthBuffers[soundId] ?: return
            playPcmStaticLocked(pcm, safeVol, safePitch)
        }
    }

    override fun playMusic(trackId: String, volume: Float, loop: Boolean) {
        val safeVol = volume.coerceIn(0f, 1f)
        synchronized(lock) {
            if (released) return
            val resId = musicResIds[trackId] ?: return

            stopMusicInternal()
            currentMusicVolume = safeVol
            pausedByFocus = false

            if (!muted) {
                audioManager.requestAudioFocus(focusRequest)
            }

            val player = MediaPlayer.create(appContext, resId) ?: return
            player.isLooping = loop
            val appliedVol = if (muted) 0f else currentMusicVolume
            player.setVolume(appliedVol, appliedVol)
            player.start()
            mediaPlayer = player
        }
    }

    override fun stopMusic() {
        synchronized(lock) {
            stopMusicInternal()
            pausedByFocus = false
            audioManager.abandonAudioFocusRequest(focusRequest)
        }
    }

    override fun setMuted(muted: Boolean) {
        synchronized(lock) {
            this.muted = muted
            val vol = if (muted) 0f else currentMusicVolume
            runQuietly { mediaPlayer?.setVolume(vol, vol) }
            if (muted) {
                soundPool.autoPause()
                releaseAllTracksLocked()
            }
        }
    }

    fun isMuted(): Boolean = synchronized(lock) { muted }

    override fun stopAll() {
        synchronized(lock) {
            soundPool.autoPause()
            releaseAllTracksLocked()
            stopMusicInternal()
            pausedByFocus = false
            audioManager.abandonAudioFocusRequest(focusRequest)
        }
    }

    fun onPause() {
        synchronized(lock) {
            soundPool.autoPause()
            if (mediaPlayer?.isPlaying == true) {
                mediaPlayer?.pause()
                pausedByFocus = true
            }
        }
    }

    fun onResume() {
        synchronized(lock) {
            if (released) return
            soundPool.autoResume()
            if (pausedByFocus && !muted) {
                pausedByFocus = false
                runQuietly { mediaPlayer?.start() }
            }
        }
    }

    fun release() {
        synchronized(lock) {
            if (released) return
            released = true
            releaseAllTracksLocked()
            stopMusicInternal()
            runQuietly { soundPool.release() }
            audioManager.abandonAudioFocusRequest(focusRequest)
            synthBuffers.clear()
            soundPoolIds.clear()
            loadedPoolIds.clear()
            musicResIds.clear()
        }
    }

    private fun playPcmStaticLocked(pcm: ShortArray, volume: Float, pitch: Float) {
        pruneFinishedTracksLocked()
        while (activeTracks.size >= maxActiveSynthTracks) {
            val oldest = activeTracks.removeAt(0)
            releaseTrackSafely(oldest.track)
        }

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
            return
        }

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            return
        }

        val written = track.write(pcm, 0, pcm.size)
        if (written <= 0) {
            track.release()
            return
        }

        val targetRate = (sampleRate * pitch).toInt().coerceIn(8_000, 96_000)
        track.setPlaybackRate(targetRate)
        track.setVolume(volume)
        track.play()

        val durationNanos = (pcm.size.toDouble() / targetRate.toDouble() * 1_000_000_000.0).toLong()
        activeTracks.add(ActiveTrack(track, pcm.size, System.nanoTime() + durationNanos + 40_000_000L))
    }

    private fun pruneFinishedTracksLocked() {
        val now = System.nanoTime()
        val iterator = activeTracks.iterator()
        while (iterator.hasNext()) {
            val item = iterator.next()
            val finished = now >= item.endNanos ||
                runCatching { item.track.playbackHeadPosition >= item.expectedFrames }.getOrDefault(true)
            if (finished) {
                releaseTrackSafely(item.track)
                iterator.remove()
            }
        }
    }

    private fun releaseAllTracksLocked() {
        for (item in activeTracks) {
            releaseTrackSafely(item.track)
        }
        activeTracks.clear()
    }

    private fun releaseTrackSafely(track: AudioTrack) {
        runQuietly { track.stop() }
        runQuietly { track.release() }
    }

    private fun stopMusicInternal() {
        mediaPlayer?.let { player ->
            runQuietly { if (player.isPlaying) player.stop() }
            runQuietly { player.release() }
        }
        mediaPlayer = null
    }

    private inline fun runQuietly(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
            // Best-effort audio teardown/resume call.
        }
    }
}