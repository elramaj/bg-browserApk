# BG Browser

Browser Android sederhana (Kotlin) yang tetap memutar audio/video walaupun layar HP dimatikan.
Contohnya, YouTube tetap bunyi setelah tombol power dipencet. Dibuat untuk pemakaian pribadi.

## Fitur
- Address bar (ketik alamat atau kata kunci untuk dicari di Google) + tombol muat ulang
- Saklar **BG**: kalau nyala, audio tetap jalan saat layar mati atau aplikasi diminimize
- Notifikasi media (Putar/Jeda + Stop), juga muncul di lock screen
- Video bisa fullscreen
- Bisa **Bagikan** link dari aplikasi YouTube ke BG Browser, atau "Buka dengan" BG Browser
- Membuka lagi halaman terakhir yang dibuka

## Cara kerjanya
| Bagian | File | Fungsi |
|---|---|---|
| WebView tidak dijeda | `MainActivity.kt` (`onPause`/`onStop`) | Saat mode BG aktif, `webView.onPause()` tidak dipanggil |
| WebView "selalu kelihatan" | `BgWebView.kt` | Sinyal window tersembunyi ditahan, jadi Chromium tidak menganggap halaman hidden |
| Trik JavaScript | `BgScript.kt` | `document.hidden` dipaksa `false` dan event `visibilitychange` diblok |
| Foreground service | `PlaybackService.kt` | Supaya Android tidak membunuh aplikasi + notifikasi media |
| WakeLock + WifiLock | `PlaybackService.kt` | CPU & Wi-Fi tetap hidup, **hanya selama media diputar** (hemat baterai) |

## Build APK
1. Buka folder ini di **Android Studio** (File → Open → pilih folder `BgBrowser`).
2. Tunggu Gradle sync selesai. Kalau muncul tawaran upgrade AGP/Gradle, boleh di-upgrade.
3. Colok HP (USB debugging aktif) lalu klik ▶ Run, **atau**
   menu **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
   Hasilnya ada di `app/build/outputs/apk/debug/app-debug.apk`.
4. Lewat terminal juga bisa: `./gradlew assembleDebug`

## Setelah install
- Izinkan **notifikasi** (Android 13+).
- Izinkan **abaikan optimasi baterai** (diminta sekali waktu pertama buka).
- Khusus HP **Xiaomi/Redmi/POCO, Oppo, Vivo, Realme, Infinix**: buka Pengaturan → Aplikasi → BG Browser,
  lalu nyalakan **Autostart** dan set baterai ke **Tanpa batasan**.
  Di Xiaomi, kunci juga aplikasinya di recent apps (ikon gembok).

## Catatan
- Tombol Back di halaman pertama cuma meminimize aplikasi (audio tetap jalan). Untuk berhenti total,
  tekan **Stop** di notifikasi atau swipe aplikasinya dari recent apps.
- Kalau YouTube mengubah kode webnya, trik di `BgScript.kt` mungkin perlu disesuaikan.
- Hanya untuk pemakaian pribadi, jangan di-upload ke Play Store.
