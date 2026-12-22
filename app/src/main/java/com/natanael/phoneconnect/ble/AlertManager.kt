package com.natanael.phoneconnect.ble

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin

/**
 * Mengelola alarm suara keras dan getar yang tetap berbunyi walau HP
 * berada di mode Silent atau Getar menggunakan kanal STREAM_ALARM / USAGE_ALARM.
 */
class AlertManager(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val manager = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
        manager.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        appContext.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    }

    private var mediaPlayer: MediaPlayer? = null
    private var sirenThread: Thread? = null
    @Volatile
    private var sirenRunning = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var savedAlarmVolume: Int? = null

    private val _isRinging = MutableStateFlow(false)
    val isRinging: StateFlow<Boolean> = _isRinging.asStateFlow()

    @Synchronized
    fun startAlert() {
        if (_isRinging.value) return
        _isRinging.value = true

        acquireWakeLock()
        boostAlarmVolume()
        startAlarmSound()
        startVibration()
    }

    @Synchronized
    fun stopAlert() {
        if (!_isRinging.value && mediaPlayer == null && !sirenRunning) return
        _isRinging.value = false

        stopAlarmSound()
        stopVibration()
        restoreAlarmVolume()
        releaseWakeLock()
    }

    private fun boostAlarmVolume() {
        runCatching {
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
            if (savedAlarmVolume == null) {
                savedAlarmVolume = currentVol
            }
            if (currentVol < maxVol) {
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, maxVol, 0)
            }
        }
    }

    private fun restoreAlarmVolume() {
        val previous = savedAlarmVolume ?: return
        savedAlarmVolume = null
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, previous, 0)
        }
    }

    private fun startAlarmSound() {
        val alarmAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

        val startedMediaPlayer = if (uri != null) {
            runCatching {
                val player = MediaPlayer().apply {
                    setAudioAttributes(alarmAttributes)
                    setDataSource(appContext, uri)
                    isLooping = true
                    setVolume(1.0f, 1.0f)
                    prepare()
                    start()
                }
                mediaPlayer = player
                true
            }.getOrDefault(false)
        } else {
            false
        }

        // Cadangan sirene sintesis jika perangkat tidak memiliki nada alarm bawaan
        if (!startedMediaPlayer) {
            startFallbackSiren(alarmAttributes)
        }
    }

    private fun startFallbackSiren(attributes: AudioAttributes) {
        if (sirenRunning) return
        sirenRunning = true
        sirenThread = thread(start = true, isDaemon = true, name = "PhoneConnectSiren") {
            val sampleRate = 22050
            val chunkSamples = sampleRate / 2
            val buffer = ShortArray(chunkSamples)
            val minBufBytes = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(chunkSamples * 2)

            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBufBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }.getOrNull() ?: return@thread

            try {
                track.play()
                var highTone = true
                while (sirenRunning) {
                    val freq = if (highTone) 1200.0 else 850.0
                    for (i in buffer.indices) {
                        val t = i.toDouble() / sampleRate
                        buffer[i] = (sin(2.0 * PI * freq * t) * Short.MAX_VALUE * 0.9).toInt().toShort()
                    }
                    track.write(buffer, 0, buffer.size)
                    highTone = !highTone
                }
            } catch (_: Exception) {
                // Abaikan jika AudioTrack dihentikan paksa
            } finally {
                runCatching {
                    track.stop()
                    track.release()
                }
            }
        }
    }

    private fun stopAlarmSound() {
        sirenRunning = false
        sirenThread = null
        mediaPlayer?.let { player ->
            runCatching {
                if (player.isPlaying) player.stop()
                player.reset()
                player.release()
            }
        }
        mediaPlayer = null
    }

    private fun startVibration() {
        runCatching {
            val pattern = longArrayOf(0, 650, 220, 650, 220)
            val effect = VibrationEffect.createWaveform(pattern, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_ALARM)
                    .build()
                vibrator.vibrate(effect, attrs)
            } else {
                val audioAttrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .build()
                @Suppress("DEPRECATION")
                vibrator.vibrate(effect, audioAttrs)
            }
        }
    }

    private fun stopVibration() {
        runCatching { vibrator.cancel() }
    }

    private fun acquireWakeLock() {
        runCatching {
            if (wakeLock == null) {
                wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "PhoneConnect:AlarmWakeLock"
                ).apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld != true) {
                wakeLock?.acquire(MAX_WAKE_LOCK_MS)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
    }

    companion object {
        private const val MAX_WAKE_LOCK_MS = 5 * 60 * 1000L
    }
}
