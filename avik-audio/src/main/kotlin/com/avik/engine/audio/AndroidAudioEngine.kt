package com.avik.engine.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import com.avik.engine.core.ports.AudioPort
import java.io.File
import kotlin.math.abs

/**
 * Non-blocking Android AudioPort backed by a dedicated [HandlerThread] ("AvikAudioWorker").
 * Caller-facing methods (`playSfx`, `setMuted`, `onPause`, `onResume`, `release`) never block on
 * SoundPool, AudioTrack, MediaPlayer, or AudioManager Binder IPC.
 */
class AndroidAudioEngine(
    context: Context,
    loadDefaultPresets: Boolean = true,
    private val sampleRate: Int = SynthGenerator.DEFAULT_SAMPLE_RATE,
    private val maxPoolStreams: Int = 8,
    private val maxActiveSynthTracks: Int = 10,
    private val debugLogging: Boolean = false
) : AudioPort {
    private val appContext = context.applicationContext

    @Volatile
    private var muted: Boolean = false

    @Volatile
    private var pausedByLifecycle: Boolean = false

    @Volatile
    private var released: Boolean = false

    private val queueLock = Any()
    private val sfxQueue = BoundedSfxQueue<SfxCommand>(MAX_PENDING_SFX)
    private val sfxCooldown = SfxCooldownTracker(SfxCooldownTracker.DEFAULT_COOLDOWN_NANOS)
    private var sfxDrainScheduled = false

    private val workerThread = HandlerThread("AvikAudioWorker", Process.THREAD_PRIORITY_AUDIO).apply {
        isDaemon = true
        start()
    }
    private val workerHandler = Handler(workerThread.looper)

    // --- Worker-thread-only state (accessed strictly on AvikAudioWorker) ---
    private var audioManager: AudioManager? = null
    private var soundPool: SoundPool? = null
    private var focusRequest: AudioFocusRequest? = null
    private val gameAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val soundPoolIds = mutableMapOf<String, Int>()
    private val sampleIdToSoundId = mutableMapOf<Int, String>()
    private val loadedPoolIds = mutableSetOf<Int>()
    private val failedPoolIds = mutableSetOf<Int>()
    private val synthBuffers = mutableMapOf<String, ShortArray>()
    private val musicResIds = mutableMapOf<String, Int>()
    private val warnedUnknownSfxIds = mutableSetOf<String>()
    private val warnedFallbackSfxIds = mutableSetOf<String>()
    private val activeTracks = mutableListOf<ActiveTrack>()
    private var debugPlayLogCount = 0

    private var mediaPlayer: MediaPlayer? = null
    private var musicGeneration: Long = 0L
    private var musicShouldBePlaying: Boolean = false
    private var currentMusicVolume: Float = 1f
    private var pausedByFocus: Boolean = false
    private var isDucked: Boolean = false

    private data class SfxCommand(
        val soundId: String,
        val volume: Float,
        val pitch: Float,
        val enqueuedAtNanos: Long
    )

    private class ActiveTrack(
        val track: AudioTrack,
        val expectedFrames: Int,
        val endNanos: Long
    )

    private val drainSfxRunnable = Runnable { drainSfxOnWorker() }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        workerHandler.post { handleFocusChangeOnWorker(change) }
    }

    init {
        workerHandler.post { initAudioOnWorker(loadDefaultPresets) }
    }

    fun registerSynthSfx(soundId: String, patch: SynthPatch) {
        if (released) return
        workerHandler.post {
            if (!released) registerSynthSfxOnWorker(soundId, patch)
        }
    }

    fun registerSfxRes(soundId: String, rawResId: Int) {
        if (released) return
        workerHandler.post {
            if (released) return@post
            val pool = soundPool ?: return@post
            val sampleId = pool.load(appContext, rawResId, 1)
            soundPoolIds[soundId] = sampleId
            if (sampleId > 0) {
                sampleIdToSoundId[sampleId] = soundId
            } else {
                failedPoolIds.add(sampleId)
                Log.w(TAG, "soundPool.load(res) returned invalid sampleId=$sampleId for '$soundId'")
            }
        }
    }

    fun registerMusicRes(trackId: String, rawResId: Int) {
        if (released) return
        workerHandler.post {
            if (!released) {
                musicResIds[trackId] = rawResId
            }
        }
    }

    override fun playSfx(soundId: String, volume: Float, pitch: Float) {
        if (released || muted || pausedByLifecycle || !volume.isFinite() || volume <= 0f) return
        val safeVol = volume.coerceIn(0f, 1f)
        val safePitch = if (pitch.isFinite()) pitch.coerceIn(0.5f, 2f) else 1f
        val nowNanos = System.nanoTime()

        val shouldSchedule: Boolean
        synchronized(queueLock) {
            if (released || muted || pausedByLifecycle) return
            if (!sfxCooldown.shouldAllow(soundId, nowNanos)) return
            sfxQueue.offerDropOldest(SfxCommand(soundId, safeVol, safePitch, nowNanos))
            shouldSchedule = !sfxDrainScheduled
            if (shouldSchedule) {
                sfxDrainScheduled = true
            }
        }
        if (shouldSchedule) {
            workerHandler.post(drainSfxRunnable)
        }
    }

    override fun playMusic(trackId: String, volume: Float, loop: Boolean) {
        if (released) return
        val safeVol = if (volume.isFinite()) volume.coerceIn(0f, 1f) else 1f
        workerHandler.post {
            if (!released) playMusicOnWorker(trackId, safeVol, loop)
        }
    }

    override fun stopMusic() {
        if (released) return
        workerHandler.post { stopMusicOnWorker() }
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
        if (muted) {
            synchronized(queueLock) {
                sfxQueue.clear()
            }
        }
        if (!released) {
            workerHandler.post { applyMuteOnWorker(muted) }
        }
    }

    fun isMuted(): Boolean = muted

    override fun stopAll() {
        synchronized(queueLock) {
            sfxQueue.clear()
            sfxCooldown.clear()
        }
        if (!released) {
            workerHandler.post { stopAllOnWorker() }
        }
    }

    fun onPause() {
        pausedByLifecycle = true
        synchronized(queueLock) {
            sfxQueue.clear()
        }
        if (!released) {
            workerHandler.post { pauseOnWorker() }
        }
    }

    fun onResume() {
        pausedByLifecycle = false
        if (!released) {
            workerHandler.post { resumeOnWorker() }
        }
    }

    fun release() {
        if (released) return
        released = true
        synchronized(queueLock) {
            sfxQueue.clear()
            sfxCooldown.clear()
            sfxDrainScheduled = false
        }
        workerHandler.removeCallbacks(drainSfxRunnable)
        workerHandler.post { releaseOnWorker() }
    }

    // --- Worker-thread implementation ---

    private fun initAudioOnWorker(loadDefaultPresets: Boolean) {
        if (released) return
        val mgr = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager = mgr
        focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(gameAttributes)
            .setOnAudioFocusChangeListener(focusListener)
            .build()

        val pool = SoundPool.Builder()
            .setMaxStreams(maxPoolStreams)
            .setAudioAttributes(gameAttributes)
            .build()
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            workerHandler.post { onSampleLoadCompleteOnWorker(sampleId, status) }
        }
        soundPool = pool

        if (debugLogging) {
            logAudioEnvironmentOnWorker(mgr)
        }
        if (loadDefaultPresets) {
            DefaultSfxPresets.ALL.forEach { (id, patch) ->
                registerSynthSfxOnWorker(id, patch)
            }
        }
    }

    private fun onSampleLoadCompleteOnWorker(sampleId: Int, status: Int) {
        if (released) return
        if (status == 0) {
            loadedPoolIds.add(sampleId)
            failedPoolIds.remove(sampleId)
            if (debugLogging) {
                Log.d(TAG, "SoundPool loaded sampleId=$sampleId status=0")
            }
        } else {
            failedPoolIds.add(sampleId)
            Log.w(TAG, "SoundPool load failed sampleId=$sampleId status=$status")
        }
    }

    private fun registerSynthSfxOnWorker(soundId: String, patch: SynthPatch) {
        val samples = SynthGenerator.generatePcm16(patch, sampleRate)
        if (debugLogging) {
            var peak = 0
            for (s in samples) {
                val a = abs(s.toInt())
                if (a > peak) peak = a
            }
            Log.d(TAG, "registerSynthSfx id=$soundId samples=${samples.size} rate=$sampleRate peak=$peak")
        }
        synthBuffers[soundId] = samples

        val pool = soundPool ?: return
        try {
            val wavBytes = SynthGenerator.encodeWav16Mono(samples, sampleRate)
            val cacheDir = appContext.cacheDir
            val prefix = SynthGenerator.wavCachePrefix(soundId)
            val fileName = SynthGenerator.wavCacheFileName(soundId, sampleRate, wavBytes)
            val wavFile = File(cacheDir, fileName)

            cacheDir.listFiles()?.forEach { existing ->
                if (existing.isFile && existing.name.startsWith(prefix) && existing.name != fileName) {
                    existing.delete()
                }
            }

            if (!wavFile.exists() || wavFile.length() != wavBytes.size.toLong()) {
                val tmpFile = File(cacheDir, "$fileName.tmp")
                tmpFile.writeBytes(wavBytes)
                if (!tmpFile.renameTo(wavFile)) {
                    wavFile.writeBytes(wavBytes)
                    tmpFile.delete()
                }
            }

            val sampleId = pool.load(wavFile.absolutePath, 1)
            if (sampleId > 0) {
                soundPoolIds[soundId] = sampleId
                sampleIdToSoundId[sampleId] = soundId
            } else {
                val syntheticFailKey = -(soundPoolIds.size + 1)
                soundPoolIds[soundId] = syntheticFailKey
                failedPoolIds.add(syntheticFailKey)
                Log.w(TAG, "soundPool.load returned invalid sampleId=$sampleId for '$soundId'")
            }
        } catch (t: Throwable) {
            val syntheticFailKey = -(soundPoolIds.size + 1)
            soundPoolIds[soundId] = syntheticFailKey
            failedPoolIds.add(syntheticFailKey)
            Log.w(TAG, "WAV cache SoundPool load failed for '$soundId': ${t.message}", t)
        }
    }

    private fun drainSfxOnWorker() {
        while (true) {
            val cmd: SfxCommand? = synchronized(queueLock) {
                val next = sfxQueue.poll()
                if (next == null) {
                    sfxDrainScheduled = false
                }
                next
            }
            if (cmd == null) break
            if (released || muted || pausedByLifecycle) continue

            val now = System.nanoTime()
            if (SfxCooldownTracker.isStale(cmd.enqueuedAtNanos, now)) {
                if (debugLogging) {
                    val ageMs = (now - cmd.enqueuedAtNanos) / 1_000_000f
                    Log.d(TAG, "Dropped stale SFX id=${cmd.soundId} ageMs=${"%.1f".format(ageMs)}")
                }
                continue
            }
            executeSfxOnWorker(cmd)
        }
    }

    private fun executeSfxOnWorker(cmd: SfxCommand) {
        val sampleId = soundPoolIds[cmd.soundId]
        val pool = soundPool
        if (pool != null && sampleId != null && sampleId in loadedPoolIds) {
            val t0 = System.nanoTime()
            val streamId = pool.play(sampleId, cmd.volume, cmd.volume, 1, 0, cmd.pitch)
            val tookMs = (System.nanoTime() - t0) / 1_000_000f
            if (streamId == 0) {
                Log.w(TAG, "SoundPool.play returned streamId=0 for id=${cmd.soundId} sampleId=$sampleId")
            } else if (debugLogging && (tookMs > 10f || debugPlayLogCount < MAX_DEBUG_PLAY_LOGS)) {
                debugPlayLogCount++
                Log.d(
                    TAG,
                    "playSfx id=${cmd.soundId} backend=SoundPool streamId=$streamId " +
                        "tookMs=${"%.1f".format(tookMs)} vol=${cmd.volume} pitch=${cmd.pitch}"
                )
            }
            return
        }

        // Do NOT trigger heavy AudioTrack fallbacks while a SoundPool sample is simply still loading.
        if (sampleId != null && sampleId !in failedPoolIds) {
            return
        }

        val pcm = synthBuffers[cmd.soundId]
        if (pcm == null) {
            if (warnedUnknownSfxIds.add(cmd.soundId)) {
                Log.w(TAG, "playSfx: unknown soundId='${cmd.soundId}'")
            }
            return
        }

        if (warnedFallbackSfxIds.add(cmd.soundId)) {
            Log.w(TAG, "Using AudioTrack fallback for '${cmd.soundId}' (SoundPool load failed)")
        }

        val t0 = System.nanoTime()
        val prepared = buildAndWriteTrack(pcm, cmd.volume, cmd.pitch) ?: return
        val evicted = mutableListOf<AudioTrack>()
        pruneFinishedTracksOnWorker(evicted)
        while (activeTracks.size >= maxActiveSynthTracks) {
            evicted.add(activeTracks.removeAt(0).track)
        }
        activeTracks.add(prepared)
        try {
            prepared.track.play()
        } catch (t: Throwable) {
            Log.w(TAG, "AudioTrack.play() failed for '${cmd.soundId}': ${t.message}", t)
            activeTracks.remove(prepared)
            evicted.add(prepared.track)
        }
        val tookMs = (System.nanoTime() - t0) / 1_000_000f
        if (debugLogging && tookMs > 10f) {
            Log.d(TAG, "playSfx id=${cmd.soundId} backend=AudioTrack tookMs=${"%.1f".format(tookMs)}")
        }
        for (old in evicted) {
            releaseTrackSafely(old)
        }
    }

    private fun playMusicOnWorker(trackId: String, safeVol: Float, loop: Boolean) {
        val resId = musicResIds[trackId] ?: return
        musicGeneration++
        val gen = musicGeneration
        currentMusicVolume = safeVol
        musicShouldBePlaying = true
        pausedByFocus = false
        isDucked = false

        val oldPlayer = detachMediaPlayer()
        stopAndReleasePlayer(oldPlayer)

        if (!muted && !pausedByLifecycle) {
            focusRequest?.let { req -> audioManager?.requestAudioFocus(req) }
        }

        val newPlayer = try {
            MediaPlayer.create(appContext, resId)
        } catch (t: Throwable) {
            Log.w(TAG, "MediaPlayer.create failed for '$trackId': ${t.message}", t)
            null
        } ?: return

        if (released || musicGeneration != gen) {
            stopAndReleasePlayer(newPlayer)
            return
        }

        newPlayer.isLooping = loop
        mediaPlayer = newPlayer
        val appliedVol = effectiveMusicVolume()
        runQuietly { newPlayer.setVolume(appliedVol, appliedVol) }
        if (!muted && !pausedByLifecycle && !pausedByFocus) {
            runQuietly { newPlayer.start() }
        }
    }

    private fun stopMusicOnWorker() {
        musicGeneration++
        musicShouldBePlaying = false
        pausedByFocus = false
        isDucked = false
        stopAndReleasePlayer(detachMediaPlayer())
        focusRequest?.let { req -> runQuietly { audioManager?.abandonAudioFocusRequest(req) } }
    }

    private fun applyMuteOnWorker(isMutedNow: Boolean) {
        applyMusicVolume()
        if (isMutedNow) {
            soundPool?.autoPause()
            for (item in activeTracks) releaseTrackSafely(item.track)
            activeTracks.clear()
        } else if (!released && !pausedByLifecycle) {
            soundPool?.autoResume()
            if (musicShouldBePlaying && !pausedByFocus) {
                startPlayerQuietly(mediaPlayer)
            }
        }
    }

    private fun stopAllOnWorker() {
        musicGeneration++
        musicShouldBePlaying = false
        pausedByFocus = false
        isDucked = false
        soundPool?.autoPause()
        for (item in activeTracks) releaseTrackSafely(item.track)
        activeTracks.clear()
        stopAndReleasePlayer(detachMediaPlayer())
        focusRequest?.let { req -> runQuietly { audioManager?.abandonAudioFocusRequest(req) } }
    }

    private fun pauseOnWorker() {
        soundPool?.autoPause()
        pausePlayerQuietly(mediaPlayer)
    }

    private fun resumeOnWorker() {
        if (released) return
        applyMusicVolume()
        if (!muted) {
            soundPool?.autoResume()
            if (musicShouldBePlaying && !pausedByFocus) {
                startPlayerQuietly(mediaPlayer)
            }
        }
    }

    private fun releaseOnWorker() {
        musicGeneration++
        musicShouldBePlaying = false
        synthBuffers.clear()
        soundPoolIds.clear()
        sampleIdToSoundId.clear()
        loadedPoolIds.clear()
        failedPoolIds.clear()
        musicResIds.clear()
        for (item in activeTracks) releaseTrackSafely(item.track)
        activeTracks.clear()
        stopAndReleasePlayer(detachMediaPlayer())
        runQuietly { soundPool?.release() }
        soundPool = null
        focusRequest?.let { req -> runQuietly { audioManager?.abandonAudioFocusRequest(req) } }
        workerThread.quitSafely()
    }

    private fun handleFocusChangeOnWorker(change: Int) {
        if (released) return
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                isDucked = true
                applyMusicVolume()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                pausedByFocus = true
                pausePlayerQuietly(mediaPlayer)
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                musicGeneration++
                musicShouldBePlaying = false
                pausedByFocus = false
                isDucked = false
                stopAndReleasePlayer(detachMediaPlayer())
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                pausedByFocus = false
                isDucked = false
                applyMusicVolume()
                if (musicShouldBePlaying && !pausedByLifecycle && !muted) {
                    startPlayerQuietly(mediaPlayer)
                }
            }
        }
    }

    private fun buildAndWriteTrack(pcm: ShortArray, volume: Float, pitch: Float): ActiveTrack? {
        val minBufBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val requiredSamples = if (minBufBytes > 0) maxOf(pcm.size, (minBufBytes + 1) / 2) else pcm.size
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
            Log.w(TAG, "AudioTrack.Builder.build() failed (samples=${targetPcm.size}): ${t.message}", t)
            return null
        }

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            Log.w(TAG, "AudioTrack not initialized: state=${track.state}")
            track.release()
            return null
        }

        val written = track.write(targetPcm, 0, targetPcm.size)
        if (written <= 0) {
            Log.w(TAG, "AudioTrack.write() failed: code=$written")
            track.release()
            return null
        }

        val targetRate = (sampleRate * pitch).toInt().coerceIn(8_000, 96_000)
        val rateStatus = runCatching { track.setPlaybackRate(targetRate) }.getOrElse { AudioTrack.ERROR_INVALID_OPERATION }
        if (rateStatus != AudioTrack.SUCCESS) {
            Log.w(TAG, "AudioTrack.setPlaybackRate($targetRate) status=$rateStatus")
        }
        val volStatus = runCatching { track.setVolume(volume) }.getOrElse { AudioTrack.ERROR_INVALID_OPERATION }
        if (volStatus != AudioTrack.SUCCESS) {
            Log.w(TAG, "AudioTrack.setVolume($volume) status=$volStatus")
        }

        val durationNanos = (pcm.size.toDouble() / targetRate.toDouble() * 1_000_000_000.0).toLong()
        return ActiveTrack(track, pcm.size, System.nanoTime() + durationNanos + 40_000_000L)
    }

    private fun effectiveMusicVolume(): Float {
        if (muted) return 0f
        return if (isDucked) currentMusicVolume * DUCK_FACTOR else currentMusicVolume
    }

    private fun applyMusicVolume() {
        val vol = effectiveMusicVolume()
        val player = mediaPlayer ?: return
        runQuietly { player.setVolume(vol, vol) }
    }

    private fun detachMediaPlayer(): MediaPlayer? {
        val player = mediaPlayer
        mediaPlayer = null
        return player
    }

    private fun pruneFinishedTracksOnWorker(outEvicted: MutableList<AudioTrack>) {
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

    private fun pausePlayerQuietly(player: MediaPlayer?) {
        player ?: return
        runQuietly { if (player.isPlaying) player.pause() }
    }

    private fun startPlayerQuietly(player: MediaPlayer?) {
        player ?: return
        runQuietly { if (!player.isPlaying) player.start() }
    }

    private fun stopAndReleasePlayer(player: MediaPlayer?) {
        player ?: return
        runQuietly { if (player.isPlaying) player.stop() }
        runQuietly { player.release() }
    }

    private fun releaseTrackSafely(track: AudioTrack) {
        runQuietly {
            if (track.playState != AudioTrack.PLAYSTATE_STOPPED) track.stop()
        }
        runQuietly { track.release() }
    }

    private fun logAudioEnvironmentOnWorker(mgr: AudioManager) {
        try {
            val vol = mgr.getStreamVolume(AudioManager.STREAM_MUSIC)
            val maxVol = mgr.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val ringer = mgr.ringerMode
            val musicActive = mgr.isMusicActive
            val devices = mgr.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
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
        private const val MAX_PENDING_SFX = 24
        private const val MAX_DEBUG_PLAY_LOGS = 12
    }
}
