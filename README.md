# Phone Speaker

Turn an Android phone into a speaker for a Windows PC using Bluetooth Classic or a local Wi-Fi network. No root required. The Windows app captures system audio with WASAPI and the Android app plays it through AudioTrack.

## Download

Get the Windows x64 ZIP and Android APK from [GitHub Releases](https://github.com/cesa3/PhoneSpeaker/releases/latest).

- Windows 10 (version 2004+) or Windows 11, x64.
- Android 8 (API 26) or newer.

## Wi-Fi setup

1. Connect the phone and PC to the same Wi-Fi network.
2. Open the Android app and choose **Start Wi-Fi receiver**. A six-digit pairing code and the phone's IP address appear.
3. On Windows, open PhoneSpeaker.exe, select **Wi-Fi**, and click **Find phones on Wi-Fi**.
4. Choose the phone's IP address from the list or enter the address manually if discovery is blocked.
5. Enter its pairing code and click **Start streaming**.

The devices communicate directly on the local network. Wi-Fi uses TCP port 45879 and UDP broadcast discovery on port 45880. The pairing code limits casual access but the network audio is not encrypted. Use a trusted local network.

## Bluetooth setup

1. Pair the phone with Windows in Settings > Bluetooth & devices.
2. Open the Android app, grant the Nearby devices permission, then choose **Start Bluetooth receiver**.
3. In the Windows app, select **Bluetooth**, refresh the paired devices, choose the phone and click **Start streaming**.

Stop the stream from either app. The Android receiver continues running as a foreground service while the screen is off.

## Current limitations

- 24 kHz, 16-bit mono audio over either transport.
- The PC's audio may also continue playing locally.
- The Bluetooth transport requires both apps because standard Android phones generally do not expose an A2DP Sink to third-party apps.
- Latency and connection stability depend on the devices and network. Real Windows-to-Android audio playback still needs testing on physical hardware.
- Some guest Wi-Fi networks isolate devices, which prevents local streaming.

## Build from source

Windows (.NET 8 SDK):

```powershell
cd windows
dotnet publish -c Release -r win-x64 --self-contained true
```

Android (Kotlin 2.1.10, JDK 17 or 21, Android SDK 35):

```sh
cd android
./gradlew assembleDebug
```

The APK is at `android/app/build/outputs/apk/debug/app-debug.apk`. Android Kotlin sources are in `android/app/src/main/kotlin`, and the Gradle build uses Kotlin DSL. The Java and Kotlin compiler targets are both JVM 17.

## ภาษาไทย

แอปนี้ใช้โทรศัพท์ Android เป็นลำโพงของ Windows ได้ผ่าน Bluetooth หรือ Wi-Fi วงเดียวกัน โดยไม่ต้องรูทเครื่อง

- Wi-Fi: เปิด Start Wi-Fi receiver บนมือถือ จากนั้นเลือก Wi-Fi บน Windows ค้นหามือถือหรือกรอก IP แล้วใส่รหัส 6 หลัก
- Bluetooth: จับคู่ทั้งสองเครื่องผ่านการตั้งค่าระบบ เปิด Start Bluetooth receiver แล้วเลือกโทรศัพท์ในแอป Windows
- หากต้องการหยุด ให้กด Stop streaming หรือ Stop receiver
- คุณภาพเสียงปัจจุบัน 24 kHz mono ต้องทดสอบความหน่วงบนเครื่องจริง

## API references

- [Android Bluetooth RFCOMM](https://developer.android.com/develop/connectivity/bluetooth/connect-bluetooth-devices)
- [Windows RFCOMM](https://learn.microsoft.com/en-us/windows/uwp/devices-sensors/send-or-receive-files-with-rfcomm)
- [WASAPI loopback capture](https://learn.microsoft.com/en-us/windows/win32/coreaudio/loopback-recording)

## License

MIT
