package com.example.geosilent

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class KeepAliveService : Service() {

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private val CHANNEL_ID = "KeepAliveChannel"

    override fun onCreate() {
        super.onCreate()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        // 1. 서비스 시작하자마자 알림 띄우기
        startForegroundService()

        // 2. 위치 업데이트 요청 (앱이 백그라운드에서도 GPS를 쓰도록 강제함)
        requestLocationUpdates()
    }

    private fun startForegroundService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "백그라운드 위치 감지",
                NotificationManager.IMPORTANCE_LOW // 알림 소리 없이 조용히 갱신
            )
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }

        // 초기 알림 생성
        val notification = getNotification("위치 감지 시작...")
        startForeground(1, notification)
    }

    // 알림 내용을 갱신해서 보여주는 함수
    private fun getNotification(contentText: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("GeoSilent 작동 중") // 제목 고정
            .setContentText(contentText) // 내용은 계속 바뀜 (시간/좌표)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true) // 사용자가 지울 수 없음
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    // 알림 업데이트 실행
    private fun updateNotification(text: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(1, getNotification(text))
    }

    @SuppressLint("MissingPermission")
    private fun requestLocationUpdates() {
        // 배터리를 좀 쓰더라도 확실하게 작동하도록 설정 (고정밀, 10초 간격)
        val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10000)
            .setMinUpdateIntervalMillis(5000) // 최소 5초마다 갱신
            .build()

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                // 위치가 감지될 때마다 여기로 들어옵니다.
                for (location in locationResult.locations) {
                    // 현재 시간 구하기
                    val time = SimpleDateFormat("HH:mm:ss", Locale.KOREA).format(Date())

                    // 🌟 [핵심] 상단바 알림 텍스트를 바꿉니다!
                    // 사용자는 이걸 보고 "아, 앱이 살아있구나" 알 수 있습니다.
                    val info = "📍 감지됨: $time (정확도 ${location.accuracy.toInt()}m)"
                    updateNotification(info)
                }
            }
        }

        try {
            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                locationCallback,
                Looper.getMainLooper()
            )
        } catch (e: SecurityException) {
            e.printStackTrace()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        fusedLocationClient.removeLocationUpdates(locationCallback)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY // 강제로 종료되어도 끈질기게 다시 살아남
    }
}