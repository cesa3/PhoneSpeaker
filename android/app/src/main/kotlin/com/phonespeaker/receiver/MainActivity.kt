package com.phonespeaker.receiver

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var start: Button
    private lateinit var wifi: Button

    private val refresh = object : Runnable {
        override fun run() {
            status.text = ReceiverService.status
            start.text = if (ReceiverService.running) "Stop receiver" else "Start Bluetooth receiver"
            wifi.isEnabled = !ReceiverService.running
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(32, 48, 32, 48)
            setBackgroundColor(Color.rgb(245, 248, 252))
        }

        layout.addView(TextView(this).apply {
            text = "Phone Speaker"
            textSize = 34f
            setTextColor(Color.rgb(21, 41, 65))
        })
        layout.addView(TextView(this).apply {
            text = "Play audio from Windows. Choose Bluetooth or connect both devices to the same Wi-Fi network."
            textSize = 16f
            setPadding(0, 16, 0, 32)
        })

        status = TextView(this).apply {
            textSize = 20f
            setPadding(0, 12, 0, 24)
        }
        layout.addView(status)

        start = Button(this).apply {
            setOnClickListener {
                if (ReceiverService.running) {
                    stopService(Intent(this@MainActivity, ReceiverService::class.java))
                } else {
                    startReceiver()
                }
            }
        }
        layout.addView(start)

        wifi = Button(this).apply {
            text = "Start Wi-Fi receiver"
            setOnClickListener { launchReceiver(wifiMode = true) }
        }
        layout.addView(wifi)

        layout.addView(Button(this).apply {
            text = "Bluetooth settings"
            setOnClickListener { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        })
        setContentView(layout)
    }

    private fun startReceiver() {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
            return
        }

        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null) {
            ReceiverService.status = "Bluetooth unavailable"
            return
        }
        if (!adapter.isEnabled) {
            startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), 2)
            return
        }
        launchReceiver(wifiMode = false)
    }

    private fun launchReceiver(wifiMode: Boolean) {
        startForegroundService(Intent(this, ReceiverService::class.java).putExtra("wifi", wifiMode))
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3)
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == 1 && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) startReceiver()
    }

    @Deprecated("Uses the Bluetooth enable activity result.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 2 && resultCode == RESULT_OK) startReceiver()
    }

    override fun onStart() {
        super.onStart()
        handler.post(refresh)
    }

    override fun onStop() {
        handler.removeCallbacks(refresh)
        super.onStop()
    }
}
