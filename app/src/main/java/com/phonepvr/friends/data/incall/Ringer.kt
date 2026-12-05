package com.phonepvr.friends.data.incall

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.ContactsContract
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Plays the system default ringtone and vibrates while an incoming call is
 * ringing. Bondwidth's InCallService is declared with
 * IN_CALL_SERVICE_RINGING="true", which means the platform stops ringing on
 * our behalf — we own playback. Without this, an incoming call lands silent.
 *
 * Honours the user's ringer mode: silent → nothing, vibrate → vibrate only,
 * normal → ringtone + vibrate.
 */
@Singleton
class Ringer @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var waitingTone: ToneGenerator? = null

    /**
     * Persists across snapshot republishes within a single incoming-call
     * session. When the user silences the ringer (volume / power button),
     * the InCallService can still re-publish the RINGING snapshot for any
     * reason — without this guard, [start] would just begin ringing again.
     * Cleared by [stop] when the ringing session is truly over (call
     * answered, rejected, or hung up).
     */
    private var silenced = false

    // 0ms wait, 1s buzz, 1s silence — the canonical incoming-call cadence.
    private val vibrationPattern = longArrayOf(0L, 1000L, 1000L)
    private val vibrationAmps = intArrayOf(0, 255, 0)

    /**
     * Start ringing. When [callerNumber] resolves to a contact with a
     * custom ringtone, that URI plays instead of the system default —
     * mirroring stock-dialer behaviour. A null or unknown number falls
     * back to the system default.
     */
    @Synchronized
    fun start(callerNumber: String? = null) {
        if (silenced || player != null || vibrator != null) return
        // The call in progress just ended while a second one rang: swap the
        // call-waiting beep for the full ringtone.
        stopWaitingTone()
        val audioManager =
            context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val mode = audioManager.ringerMode
        if (mode == AudioManager.RINGER_MODE_SILENT) return
        if (mode == AudioManager.RINGER_MODE_NORMAL) {
            playRingtone(lookupCustomRingtone(callerNumber))
        }
        startVibration()
    }

    /**
     * User asked to silence the ringer (volume / power button on the
     * incoming-call screen). Kills audio and vibration immediately AND
     * latches the silenced flag so a subsequent snapshot republish doesn't
     * restart it. The call itself keeps ringing for the network until the
     * user accepts / rejects / it times out.
     */
    /**
     * Stops our ringtone + vibration and latches [silenced] so a snapshot
     * republish can't restart it. Driven by InCallService.onSilenceRinger()
     * (the platform's volume/power-button hook) and, as a fallback, the
     * in-call Activity's key handling.
     *
     * Deliberately does NOT call TelecomManager.silenceRinger(): with
     * IN_CALL_SERVICE_RINGING the framework routes that straight back into
     * onSilenceRinger(), which calls us — so doing it here would recurse.
     */
    /**
     * Call waiting: a second call rings while the user is on another. Plays
     * the network-standard call-waiting beep in the earpiece (voice-call
     * stream) instead of the ringtone, with no vibration — what the stock
     * dialer does. With IN_CALL_SERVICE_RINGING declared, the platform leaves
     * this tone to us too. The tone repeats on its own until [stop].
     */
    @Synchronized
    fun startCallWaitingTone() {
        if (silenced || waitingTone != null) return
        // A ringtone still playing (e.g. first call answered elsewhere) gives way.
        stopRinging()
        runCatching {
            waitingTone = ToneGenerator(AudioManager.STREAM_VOICE_CALL, WAITING_TONE_VOLUME).also {
                it.startTone(ToneGenerator.TONE_SUP_CALL_WAITING)
            }
        }
    }

    @Synchronized
    fun silence() {
        stopInternal()
        silenced = true
    }

    @Synchronized
    fun stop() {
        stopInternal()
        // Ringing session over — reset so the next incoming call rings.
        silenced = false
    }

    private fun stopInternal() {
        stopRinging()
        stopWaitingTone()
    }

    private fun stopWaitingTone() {
        runCatching {
            waitingTone?.stopTone()
            waitingTone?.release()
        }
        waitingTone = null
    }

    private fun stopRinging() {
        runCatching {
            player?.stop()
            player?.release()
        }
        player = null
        runCatching { vibrator?.cancel() }
        vibrator = null
    }

    /**
     * Resolves [number] to its system contact and returns the custom
     * ringtone URI when one is set. PhoneLookup handles formatting
     * variants on the platform side so we don't have to normalise here.
     * Null means "use the default" — covers unknown callers, contacts
     * without a custom tone, and any provider error.
     */
    private fun lookupCustomRingtone(number: String?): Uri? {
        if (number.isNullOrBlank()) return null
        val lookupUri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(number),
        )
        return runCatching {
            context.contentResolver.query(
                lookupUri,
                arrayOf(ContactsContract.PhoneLookup.CUSTOM_RINGTONE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun playRingtone(customUri: Uri? = null) {
        val uri = customUri
            ?: RingtoneManager.getActualDefaultRingtoneUri(
                context,
                RingtoneManager.TYPE_RINGTONE,
            )
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: return
        runCatching {
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                setDataSource(context, uri)
                isLooping = true
                prepare()
                start()
            }
        }
    }

    private fun startVibration() {
        val v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE)
                as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } ?: return
        if (!v.hasVibrator()) return
        runCatching {
            val effect = VibrationEffect.createWaveform(vibrationPattern, vibrationAmps, 1)
            v.vibrate(effect)
            vibrator = v
        }
    }

    private companion object {
        /** ToneGenerator volume, 0–100. Matches AOSP Telecom's in-call tones. */
        const val WAITING_TONE_VOLUME = 80
    }
}
