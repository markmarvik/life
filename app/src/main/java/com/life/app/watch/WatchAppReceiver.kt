package com.life.app.watch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.life.app.data.AndroidLifeRepository
import com.life.app.data.AppDataLock
import com.life.app.needle.CaptureRuntime
import com.life.app.reminders.LifeAlarms
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.ZoneId
import java.util.UUID

class WatchAppReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != WatchProtocol.ACTION_MESSAGE &&
            action != WatchProtocol.ACTION_VOICE &&
            action != WatchProtocol.ACTION_VOICE_TEXT
        ) return
        val appId = intent.getStringExtra(WatchProtocol.EXTRA_APP_ID)
        val device = intent.getStringExtra(WatchProtocol.EXTRA_DEVICE).orEmpty().trim().uppercase()
        val payload = intent.getStringExtra(WatchProtocol.EXTRA_PAYLOAD).orEmpty()
        val text = intent.getStringExtra(WatchProtocol.EXTRA_TEXT).orEmpty()
        val sampleRate = intent.getIntExtra(WatchProtocol.EXTRA_SAMPLE_RATE, 0)
        val bitDepth = intent.getIntExtra(WatchProtocol.EXTRA_BIT_DEPTH, 0)
        val channels = intent.getIntExtra(WatchProtocol.EXTRA_CHANNELS, 0)
        val codec = intent.getIntExtra(WatchProtocol.EXTRA_CODEC, -1)
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = WatchCompanionPrefs.read(app)
                if (!WatchProtocol.accepts(settings.enabled, appId)) return@launch
                if (device.isNotEmpty()) WatchCompanionPrefs.update(app, device = device)
                if (WatchProtocol.isDeviceAddress(device)) WatchCompanion.bind(app, device)
                val audio = if (action == WatchProtocol.ACTION_VOICE) WatchProtocol.decodePayload(payload) else null
                val voice = if (audio != null && sampleRate > 0 && bitDepth > 0 && channels > 0 && codec in 0..2) {
                    audio
                } else {
                    null
                }
                if (voice != null) {
                    VoicePayloadStore.write(
                        File(app.filesDir, "watch-voice"),
                        System.currentTimeMillis(),
                        voice,
                        sampleRate,
                        bitDepth,
                        channels,
                        codec
                    )
                }
                val transcript = if (voice != null) transcribe(voice, bitDepth, channels, codec) else null
                val repo = AndroidLifeRepository(app)
                val session = WatchAppSession(
                    ids = FileClientIdStore(File(app.filesDir, "watch-client-ids.json")),
                    sttOn = CaptureRuntime.sttReady.value,
                    newId = { UUID.randomUUID().toString() },
                    zone = ZoneId.systemDefault()
                )
                val outcome = AppDataLock.mutex.withLock {
                    val data = repo.appDataFlow.first()
                    val now = System.currentTimeMillis()
                    val next = when (action) {
                        WatchProtocol.ACTION_MESSAGE -> session.handle(data, device, payload, now)
                        WatchProtocol.ACTION_VOICE_TEXT -> session.handleVoiceText(data, device, text, now)
                        else -> if (voice != null) {
                            session.handleVoiceAudio(data, device, voice, transcript, now)
                        } else {
                            WatchOutcome(data, null)
                        }
                    }
                    if (next.data != data) {
                        repo.saveData(next.data)
                        LifeAlarms.schedule(app, next.data)
                    }
                    next
                }
                outcome.reply?.let { WatchCompanion.send(app, it) }
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun transcribe(audio: ByteArray, bitDepth: Int, channels: Int, codec: Int): String? {
        if (codec != 0 || bitDepth != 16 || channels != 1) return null
        if (!CaptureRuntime.sttReady.value) return null
        return CaptureRuntime.transcribe(audio, "en")
    }
}
