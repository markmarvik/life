package com.life.app.watch

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.life.app.data.lifeDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

data class WatchCompanionSettings(
    val enabled: Boolean,
    val device: String
)

object WatchCompanionPrefs {
    private val enabledKey = booleanPreferencesKey("watch_companion_enabled")
    private val deviceKey = stringPreferencesKey("watch_device")

    fun flow(context: Context): Flow<WatchCompanionSettings> =
        context.lifeDataStore.data.map { prefs ->
            WatchCompanionSettings(
                enabled = prefs[enabledKey] ?: false,
                device = prefs[deviceKey].orEmpty()
            )
        }

    suspend fun read(context: Context): WatchCompanionSettings = flow(context).first()

    suspend fun update(context: Context, enabled: Boolean? = null, device: String? = null) {
        context.lifeDataStore.edit { prefs ->
            if (enabled != null) prefs[enabledKey] = enabled
            if (device != null) prefs[deviceKey] = device.trim().uppercase()
        }
    }
}

object WatchCompanion {
    fun bindIfEnabled(context: Context) {
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            val settings = WatchCompanionPrefs.read(app)
            if (!settings.enabled) return@launch
            if (!WatchProtocol.isDeviceAddress(settings.device)) return@launch
            bind(app, settings.device)
        }
    }

    fun bind(context: Context, device: String) {
        if (!WatchProtocol.isDeviceAddress(device)) return
        val intent = Intent(WatchProtocol.ACTION_SEND).setPackage(WatchProtocol.GADGETBRIDGE_PACKAGE).apply {
            putExtra(WatchProtocol.EXTRA_DEVICE, device)
            putExtra(WatchProtocol.EXTRA_APP_ID, WatchProtocol.APP_ID)
            putExtra(WatchProtocol.EXTRA_REPLY_TO, replyTo(context))
        }
        context.sendBroadcast(intent)
    }

    fun send(context: Context, reply: WatchReply) {
        val intent = Intent(reply.action).setPackage(reply.packageName).apply {
            putExtra(WatchProtocol.EXTRA_DEVICE, reply.device)
            putExtra(WatchProtocol.EXTRA_APP_ID, reply.appId)
            putExtra(WatchProtocol.EXTRA_PAYLOAD, reply.payload)
            putExtra(WatchProtocol.EXTRA_REPLY_TO, replyTo(context))
        }
        context.sendBroadcast(intent)
    }

    private fun replyTo(context: Context): PendingIntent {
        val intent = Intent(context, WatchAppReceiver::class.java)
        return PendingIntent.getBroadcast(
            context,
            28480,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }
}
