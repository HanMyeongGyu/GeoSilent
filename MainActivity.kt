package com.example.geosilent

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.SupportMapFragment
import com.google.android.gms.maps.model.Circle
import com.google.android.gms.maps.model.CircleOptions
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions

class MainActivity : AppCompatActivity(), OnMapReadyCallback {

    private lateinit var map: GoogleMap
    private lateinit var geofencingClient: GeofencingClient
    private var currentRadius = 100f

    // 마커/원 관리
    private val markersMap = HashMap<String, String>()
    private val circlesMap = HashMap<String, Circle>()

    private val geofencePendingIntent: PendingIntent by lazy {
        val intent = Intent(this, GeofenceBroadcastReceiver::class.java)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        PendingIntent.getBroadcast(this, 0, intent, flags)
    }

    private val requestPerms = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val fineLocation = result[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        val bgLocation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            result[Manifest.permission.ACCESS_BACKGROUND_LOCATION] ?: false
        } else true
        val postNoti = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            result[Manifest.permission.POST_NOTIFICATIONS] ?: false
        } else true

        if (fineLocation && bgLocation && postNoti) {
            startKeepAliveService()
            if (::map.isInitialized) checkLocationPermissions()
        } else {
            Toast.makeText(this, "모든 권한을 허용해야 백그라운드에서 정상 작동합니다.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        checkPermissionsAndStart()
        checkNotificationPolicyAccess()
        geofencingClient = LocationServices.getGeofencingClient(this)

        val mapFragment = supportFragmentManager.findFragmentById(R.id.map) as SupportMapFragment
        mapFragment.getMapAsync(this)

        setupControls()

        findViewById<Button>(R.id.btnReset).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("초기화")
                .setMessage("모든 구역을 삭제하시겠습니까?")
                .setPositiveButton("삭제") { _, _ ->
                    geofencingClient.removeGeofences(geofencePendingIntent)
                    map.clear()
                    markersMap.clear()
                    circlesMap.clear()
                    val prefs = getSharedPreferences("GeoSettings", Context.MODE_PRIVATE)
                    prefs.edit().clear().apply()
                    Toast.makeText(this, "모두 삭제되었습니다.", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("취소", null)
                .show()
        }

        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            showGlobalSettings()
        }
    }

    private fun checkPermissionsAndStart() {
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) perms.add(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) perms.add(Manifest.permission.POST_NOTIFICATIONS)

        var allGranted = true
        for (pm in perms) {
            if (ContextCompat.checkSelfPermission(this, pm) != PackageManager.PERMISSION_GRANTED) {
                allGranted = false
                break
            }
        }

        if (allGranted) {
            startKeepAliveService()
        } else {
            requestPerms.launch(perms.toTypedArray())
        }
    }

    private fun startKeepAliveService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return
        }
        val intent = Intent(this, KeepAliveService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    override fun onMapReady(googleMap: GoogleMap) {
        map = googleMap
        val seoulCityHall = LatLng(37.5665, 126.9780)
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(seoulCityHall, 16f))

        checkLocationPermissions()
        loadSavedGeofences()

        map.setOnMapLongClickListener { latLng -> showAddGeofenceDialog(latLng) }
        map.setOnMarkerClickListener { marker ->
            val zoneId = markersMap[marker.id]
            if (zoneId != null) showEditGeofenceDialog(zoneId, marker)
            true
        }
    }

    private fun loadSavedGeofences() {
        val prefs = getSharedPreferences("GeoSettings", Context.MODE_PRIVATE)
        val totalCount = prefs.getInt("ZONE_COUNT", 0)

        for (i in 1..totalCount) {
            val zoneId = "ZONE_$i"
            if (prefs.contains("LAT_$zoneId")) {
                val lat = prefs.getFloat("LAT_$zoneId", 0f).toDouble()
                val lng = prefs.getFloat("LNG_$zoneId", 0f).toDouble()
                val rad = prefs.getFloat("RAD_$zoneId", 100f).toDouble()
                val isEnabled = prefs.getBoolean("ENABLE_$zoneId", true)

                val latLng = LatLng(lat, lng)
                val marker = map.addMarker(MarkerOptions().position(latLng).title(zoneId))
                val circleColor = if (isEnabled) 0xFF0000FF.toInt() else Color.GRAY
                val fillColor = if (isEnabled) 0x220000FF else 0x22888888

                val circle = map.addCircle(
                    CircleOptions()
                        .center(latLng)
                        .radius(rad)
                        .strokeColor(circleColor)
                        .fillColor(fillColor)
                )

                if (marker != null) {
                    markersMap[marker.id] = zoneId
                    circlesMap[marker.id] = circle
                }

                if (isEnabled) {
                    registerGeofenceToSystem(zoneId, latLng, rad.toFloat())
                }
            }
        }
    }

    // 🌟 [수정됨] 4가지 옵션으로 변경된 추가 다이얼로그
    private fun showAddGeofenceDialog(latLng: LatLng) {
        val options = arrayOf(
            "🔇 완전 무음 (소리X + 진동X + 미디어X)",  // 0번
            "📳 진동 모드 (소리X + 진동O + 미디어X)",  // 1번
            "🔈 미디어만 끄기 (소리O + 미디어X)",     // 2번
            "🔕 벨소리만 끄기 (소리X + 진동X + 미디어O)" // 3번 (NEW: 미디어 허용, 벨소리 무음)
        )
        var selectedMode = 0
        AlertDialog.Builder(this)
            .setTitle("새로운 구역 추가")
            .setSingleChoiceItems(options, 0) { _, which -> selectedMode = which }
            .setPositiveButton("추가") { _, _ -> addGeofence(latLng, selectedMode) }
            .setNegativeButton("취소", null)
            .show()
    }

    // 🌟 [수정됨] 4가지 옵션으로 변경된 수정 다이얼로그
    private fun showEditGeofenceDialog(zoneId: String, marker: Marker) {
        val prefs = getSharedPreferences("GeoSettings", Context.MODE_PRIVATE)
        val currentMode = prefs.getInt("MODE_$zoneId", 0)
        val isEnabled = prefs.getBoolean("ENABLE_$zoneId", true)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(50, 20, 50, 20)
        }
        val switchEnable = Switch(this).apply {
            text = if (isChecked) "상태: 켜짐 (작동 중)" else "상태: 꺼짐 (중지됨)"
            isChecked = isEnabled
            textSize = 16f
            setOnCheckedChangeListener { _, checked ->
                text = if (checked) "상태: 켜짐 (작동 중)" else "상태: 꺼짐 (중지됨)"
            }
        }
        val radioGroup = RadioGroup(this)
        val options = arrayOf(
            "🔇 완전 무음 (진동X, 미디어X)",
            "📳 진동 모드 (진동O, 미디어X)",
            "🔈 미디어만 끄기 (벨소리O)",
            "🔕 벨소리만 끄기 (미디어O)"
        )
        options.forEachIndexed { index, title ->
            radioGroup.addView(RadioButton(this).apply {
                this.text = title
                id = index
                if (index == currentMode) isChecked = true
            })
        }
        layout.addView(switchEnable)
        layout.addView(TextView(this).apply { text = "\n변경할 모드 선택:"; textSize=14f })
        layout.addView(radioGroup)
        AlertDialog.Builder(this)
            .setTitle("구역 설정 ($zoneId)")
            .setView(layout)
            .setPositiveButton("저장") { _, _ ->
                val newMode = radioGroup.checkedRadioButtonId
                val newEnabled = switchEnable.isChecked
                prefs.edit().putInt("MODE_$zoneId", newMode).putBoolean("ENABLE_$zoneId", newEnabled).apply()
                updateGeofenceState(zoneId, marker, newEnabled)
                Toast.makeText(this, "설정이 변경되었습니다.", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("삭제") { _, _ ->
                removeSingleGeofence(zoneId)
                marker.remove()
                val circle = circlesMap[marker.id]
                circle?.remove()
                prefs.edit().remove("LAT_$zoneId").apply()
                Toast.makeText(this, "구역이 삭제되었습니다.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("닫기", null)
            .show()
    }

    @SuppressLint("MissingPermission")
    private fun addGeofence(latLng: LatLng, mode: Int) {
        val prefs = getSharedPreferences("GeoSettings", Context.MODE_PRIVATE)
        val count = prefs.getInt("ZONE_COUNT", 0) + 1
        prefs.edit().putInt("ZONE_COUNT", count).apply()
        val zoneId = "ZONE_$count"
        prefs.edit()
            .putInt("MODE_$zoneId", mode)
            .putBoolean("ENABLE_$zoneId", true)
            .putFloat("LAT_$zoneId", latLng.latitude.toFloat())
            .putFloat("LNG_$zoneId", latLng.longitude.toFloat())
            .putFloat("RAD_$zoneId", currentRadius)
            .apply()
        val marker = map.addMarker(MarkerOptions().position(latLng).title(zoneId))
        val circle = map.addCircle(
            CircleOptions()
                .center(latLng)
                .radius(currentRadius.toDouble())
                .strokeColor(0xFF0000FF.toInt())
                .fillColor(0x220000FF)
        )
        if (marker != null) {
            markersMap[marker.id] = zoneId
            circlesMap[marker.id] = circle
        }
        registerGeofenceToSystem(zoneId, latLng, currentRadius)
        Toast.makeText(this, "구역 추가됨!", Toast.LENGTH_SHORT).show()
    }

    @SuppressLint("MissingPermission")
    private fun registerGeofenceToSystem(id: String, latLng: LatLng, radius: Float) {
        val geofence = Geofence.Builder()
            .setRequestId(id)
            .setCircularRegion(latLng.latitude, latLng.longitude, radius)
            .setExpirationDuration(Geofence.NEVER_EXPIRE)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
            .build()
        val request = GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER)
            .addGeofence(geofence)
            .build()
        geofencingClient.addGeofences(request, geofencePendingIntent)
    }

    private fun updateGeofenceState(zoneId: String, marker: Marker, isEnabled: Boolean) {
        val circle = circlesMap[marker.id]
        if (isEnabled) {
            val prefs = getSharedPreferences("GeoSettings", Context.MODE_PRIVATE)
            val lat = prefs.getFloat("LAT_$zoneId", 0.0f).toDouble()
            val lng = prefs.getFloat("LNG_$zoneId", 0.0f).toDouble()
            val rad = prefs.getFloat("RAD_$zoneId", 100f)
            registerGeofenceToSystem(zoneId, LatLng(lat, lng), rad)
            circle?.strokeColor = 0xFF0000FF.toInt()
            circle?.fillColor = 0x220000FF
            marker.alpha = 1.0f
        } else {
            geofencingClient.removeGeofences(listOf(zoneId))
            circle?.strokeColor = 0xFF888888.toInt()
            circle?.fillColor = 0x22888888
            marker.alpha = 0.5f
        }
    }

    private fun removeSingleGeofence(zoneId: String) {
        geofencingClient.removeGeofences(listOf(zoneId))
    }

    @SuppressLint("MissingPermission")
    private fun checkLocationPermissions() {
        val fineGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (fineGranted) {
            map.isMyLocationEnabled = true
        }
    }

    private fun showGlobalSettings() {
        val prefs = getSharedPreferences("GeoSettings", Context.MODE_PRIVATE)
        val isRevert = prefs.getBoolean("AUTO_REVERT", true)
        val checkBox = CheckBox(this).apply {
            text = "구역 벗어나면 원래 상태로 복구"
            isChecked = isRevert
            setPadding(50, 50, 50, 50)
        }
        AlertDialog.Builder(this)
            .setTitle("기본 설정")
            .setView(checkBox)
            .setPositiveButton("저장") { _, _ ->
                prefs.edit().putBoolean("AUTO_REVERT", checkBox.isChecked).apply()
                Toast.makeText(this, "설정이 저장되었습니다.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("닫기", null)
            .show()
    }

    private fun setupControls() {
        val seekBar = findViewById<SeekBar>(R.id.seekBarRadius)
        val tvRadius = findViewById<TextView>(R.id.tvRadius)
        val btnHalve = findViewById<Button>(R.id.btnHalve)
        val btnDouble = findViewById<Button>(R.id.btnDouble)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) { seekBar.min = 50 }
        fun updateRadiusUI(newRadius: Int) {
            var safeRadius = newRadius
            if (safeRadius < 50) safeRadius = 50
            if (safeRadius > 1000) safeRadius = 1000
            currentRadius = safeRadius.toFloat()
            seekBar.progress = safeRadius
            tvRadius.text = "현재 설정 반경: ${safeRadius}m"
        }
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) updateRadiusUI(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        btnHalve.setOnClickListener { updateRadiusUI((currentRadius / 2).toInt()) }
        btnDouble.setOnClickListener { updateRadiusUI((currentRadius * 2).toInt()) }
    }

    private fun checkNotificationPolicyAccess() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !nm.isNotificationPolicyAccessGranted) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
    }
}