# BG Browser

Browser Android sederhana (Kotlin) yang tetap memutar audio/video walaupun layar HP dimatikan.
Contohnya, YouTube tetap bunyi setelah tombol power dipencet. Dibuat untuk pemakaian pribadi.

## Fitur
- **Beranda**: pintasan situs (tambah lewat tombol +, tahan lama untuk hapus), **Antrean**, dan "Terakhir dibuka"
- **Address bar di bawah** (enak dipakai satu tangan) + tombol **⋮ menu**: Muat ulang, Tambah ke antrean,
  Jadikan pintasan, Picture-in-Picture, Pengaturan
- **Tombol BG**: kalau nyala, audio tetap jalan saat layar mati atau aplikasi diminimize
- **Mini player** di beranda: judul, thumbnail, progress, play/pause; ketuk untuk balik ke halaman
- **Notifikasi media**: Sebelumnya / Putar-Jeda / Berikutnya / Stop + seek bar + thumbnail (juga di lock screen)
- **Earphone/Bluetooth**: play/pause/next/prev; pause otomatis saat earphone dicabut
- **Telepon masuk / aplikasi lain bunyi**: ditangani otomatis oleh WebView (Chromium)
- **Hemat kuota** (YouTube): 144p saat layar mati, 240p di jendela PiP, 360p di data seluler, otomatis di Wi-Fi
- **Lanjut dari posisi terakhir**: video ≥ 5 menit (podcast, dll.) otomatis lanjut dari menit terakhir
- **Antrean "dengerin nanti"**: tambah dari menu ⋮ atau Bagikan link dari aplikasi YouTube; begitu video
  selesai, otomatis lanjut ke antrean berikutnya. Tombol Berikutnya di notifikasi juga ikut antrean
- **Picture-in-Picture**: video jadi jendela kecil (manual dari menu ⋮, atau otomatis saat keluar aplikasi)
- Video bisa fullscreen

## Pengaturan (ikon ⚙ di beranda atau menu ⋮)
| Opsi | Bawaan |
|---|---|
| Hemat kuota | Nyala |
| Lanjutkan video dari posisi terakhir | Nyala |
| Picture-in-Picture otomatis saat keluar aplikasi | Mati |

## Cara kerjanya
| Bagian | File | Fungsi |
|---|---|---|
| WebView tidak dijeda | `MainActivity.kt` (`onPause`/`onStop`) | Saat mode BG aktif, `webView.onPause()` tidak dipanggil |
| WebView "selalu kelihatan" | `BgWebView.kt` | Sinyal window tersembunyi ditahan, jadi Chromium tidak menganggap halaman hidden |
| Trik JavaScript | `BgScript.kt` | `document.hidden` dipaksa `false` dan event `visibilitychange` diblok |
| Foreground service | `PlaybackService.kt` | Supaya Android tidak membunuh aplikasi + notifikasi media, audio focus, earphone |
| Info media | `PlayerBridge.kt` + `BgScript.kt` | Membaca judul/thumbnail/next/prev dari Media Session situs |
| Pintasan, riwayat, antrean, posisi | `BrowserStore.kt` | Disimpan di SharedPreferences (JSON) |
| Hemat kuota | `MainActivity.kt` (`applyQuality`) + `BgScript.kt` | Atur kualitas lewat API player YouTube |
| Picture-in-Picture | `MainActivity.kt` | Jendela 16:9 + tombol prev/play/next |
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
- Tombol Back di halaman pertama membuka beranda; Back di beranda meminimize aplikasi (audio tetap jalan). Untuk berhenti total,
  tekan **Stop** di notifikasi atau swipe aplikasinya dari recent apps.
- Kalau YouTube mengubah kode webnya, trik di `BgScript.kt` mungkin perlu disesuaikan.
- Hanya untuk pemakaian pribadi, jangan di-upload ke Play Store.
