package com.example.geosilent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class GeofenceBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent)

        if (event == null || event.hasError()) {
            Log.e("GeofenceReceiver", "오류 발생: ${event?.errorCode}")
            return
        }

        val transition = event.geofenceTransition
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        createNotificationChannel(context, nm)

        val currentTime = SimpleDateFormat("HH:mm:ss", Locale.KOREA).format(Date())
        val prefs = context.getSharedPreferences("GeoSettings", Context.MODE_PRIVATE)
        val isRevertEnabled = prefs.getBoolean("AUTO_REVERT", true)

        val triggeringGeofences = event.triggeringGeofences ?: return

        for (geofence in triggeringGeofences) {
            val zoneId = geofence.requestId
            val zoneMode = prefs.getInt("MODE_$zoneId", 0)

            var title = ""
            var msg = ""

            when (transition) {
                Geofence.GEOFENCE_TRANSITION_ENTER -> {
                    // 1. 현재 볼륨 저장 (나갈 때 복구용)
                    prefs.edit()
                        .putInt("PREV_RINGER_MODE", audioManager.ringerMode)
                        .putInt("PREV_VOL_MUSIC", audioManager.getStreamVolume(AudioManager.STREAM_MUSIC))
                        .putInt("PREV_VOL_RING", audioManager.getStreamVolume(AudioManager.STREAM_RING))
                        .putInt("PREV_VOL_NOTI", audioManager.getStreamVolume(AudioManager.STREAM_NOTIFICATION))
                        .putInt("PREV_VOL_SYS", audioManager.getStreamVolume(AudioManager.STREAM_SYSTEM))
                        .apply()

                    title = "🔒 [$zoneId] 구역 진입"

                    when (zoneMode) {
                        0 -> { // [완전 무음] : 진동X, 소리X, 미디어X (알람 제외)
                            audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                            audioManager.setStreamVolume(AudioManager.STREAM_RING, 0, 0)
                            audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, 0, 0)
                            audioManager.setStreamVolume(AudioManager.STREAM_SYSTEM, 0, 0)
                            audioManager.ringerMode = AudioManager.RINGER_MODE_SILENT
                            msg = "🔇 완전 무음 모드 (미디어 포함)"
                        }
                        1 -> { // [진동 모드] : 진동O, 소리X, 미디어X
                            audioManager.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                            msg = "📳 진동 모드 (미디어 포함)"
                        }
                        2 -> { // [미디어만 끄기] : 진동O/소리O, 미디어X
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                            msg = "🔈 미디어(유튜브 등) 소리만 끔"
                        }
                        3 -> { // [벨소리만 끄기] : 진동X, 소리X, 미디어O (NEW!)
                            // 소리는 안 나지만 미디어는 나오게 하고 싶을 때
                            audioManager.ringerMode = AudioManager.RINGER_MODE_SILENT
                            // 미디어 볼륨은 건드리지 않음 (0으로 만들지 않음)
                            msg = "🔕 벨소리/알림만 무음 (미디어 허용)"
                        }
                    }
                }

                Geofence.GEOFENCE_TRANSITION_EXIT -> {
                    title = "👋 [$zoneId] 구역 이탈"
                    if (isRevertEnabled) {
                        // 1. 모드 복구
                        val prevMode = prefs.getInt("PREV_RINGER_MODE", AudioManager.RINGER_MODE_NORMAL)
                        audioManager.ringerMode = prevMode

                        // 2. 볼륨 복구
                        restoreVolume(audioManager, AudioManager.STREAM_MUSIC, prefs.getInt("PREV_VOL_MUSIC", 7))
                        restoreVolume(audioManager, AudioManager.STREAM_RING, prefs.getInt("PREV_VOL_RING", 7))
                        restoreVolume(audioManager, AudioManager.STREAM_NOTIFICATION, prefs.getInt("PREV_VOL_NOTI", 7))
                        restoreVolume(audioManager, AudioManager.STREAM_SYSTEM, prefs.getInt("PREV_VOL_SYS", 7))

                        msg = "🔙 원래 설정으로 복구했습니다."
                    } else {
                        msg = "설정을 유지합니다."
                    }
                }
            }

            sendNotification(context, nm, title, "$msg ($currentTime)")
        }
    }

    private fun restoreVolume(am: AudioManager, streamType: Int, vol: Int) {
        val max = am.getStreamMaxVolume(streamType)
        val safeVol = if (vol > max) max else vol
        try {
            am.setStreamVolume(streamType, safeVol, 0)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun sendNotification(context: Context, nm: NotificationManager, title: String, msg: String) {
        val notification = NotificationCompat.Builder(context, "GEO_EVENT_CHANNEL")
            .setSmallIcon(android.R.drawable.ic_dialog_map)
            .setContentTitle(title)
            .setContentText(msg)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .build()

        nm.notify(System.currentTimeMillis().toInt(), notification)
    }

    private fun createNotificationChannel(context: Context, nm: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "GEO_EVENT_CHANNEL",
                "지오펜스 알림",
                NotificationManager.IMPORTANCE_HIGH
            )
            nm.createNotificationChannel(channel)
        }
    }
}