package com.phonespeaker.receiver;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status;
    private Button start;
    private Button wifi;
    private final Runnable refresh = new Runnable() {
        public void run() {
            status.setText(ReceiverService.status);
            start.setText(ReceiverService.running ? "Stop receiver" : "Start Bluetooth receiver");
            wifi.setEnabled(!ReceiverService.running);
            handler.postDelayed(this, 500);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        layout.setPadding(32, 48, 32, 48);
        layout.setBackgroundColor(Color.rgb(245, 248, 252));
        TextView title = new TextView(this);
        title.setText("Phone Speaker");
        title.setTextSize(34);
        title.setTextColor(Color.rgb(21, 41, 65));
        layout.addView(title);
        TextView intro = new TextView(this);
        intro.setText("Play audio from Windows. Choose Bluetooth or connect both devices to the same Wi-Fi network.");
        intro.setTextSize(16);
        intro.setPadding(0, 16, 0, 32);
        layout.addView(intro);
        status = new TextView(this);
        status.setTextSize(20);
        status.setPadding(0, 12, 0, 24);
        layout.addView(status);
        start = new Button(this);
        start.setOnClickListener(v -> {
            if (ReceiverService.running) stopService(new Intent(this, ReceiverService.class));
            else startReceiver();
        });
        layout.addView(start);
        wifi = new Button(this);
        wifi.setText("Start Wi-Fi receiver");
        wifi.setOnClickListener(v -> launchReceiver(true));
        layout.addView(wifi);
        Button settings = new Button(this);
        settings.setText("Bluetooth settings");
        settings.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        layout.addView(settings);
        setContentView(layout);
    }

    private void startReceiver() {
        if (Build.VERSION.SDK_INT >= 31 &&
                checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 1);
            return;
        }
        BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
        if (adapter == null) {
            ReceiverService.status = "Bluetooth unavailable";
            return;
        }
        if (!adapter.isEnabled()) {
            startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), 2);
            return;
        }
        launchReceiver(false);
    }

    private void launchReceiver(boolean wifiMode) {
        startForegroundService(new Intent(this, ReceiverService.class).putExtra("wifi", wifiMode));
        if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 1 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startReceiver();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 2 && resultCode == RESULT_OK) startReceiver();
    }

    @Override protected void onStart() { super.onStart(); handler.post(refresh); }
    @Override protected void onStop() { handler.removeCallbacks(refresh); super.onStop(); }
}
