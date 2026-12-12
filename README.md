# ProxyShare

Satu port melayani SOCKS5 (TCP + UDP) dan HTTP/HTTPS proxy. Koneksi keluar selalu dibuat oleh HP.

## Fitur
- SOCKS5: CONNECT dan UDP ASSOCIATE (DNS, game, VoIP bila aplikasinya mendukung SOCKS5 UDP)
- HTTP/HTTPS proxy (otomatis terdeteksi di port yang sama)
- Login username/password opsional (SOCKS5 RFC1929 dan HTTP Basic)
- Paksa lewat data seluler walau HP sedang tersambung Wi-Fi
- Mode root: set TTL/HL 64 untuk hotspot bawaan Android (butuh kernel yang mendukung target TTL)
- Foreground service + wake lock + Wi-Fi lock, tombol Stop di notifikasi, statistik trafik
- Skrip Windows (folder pc) untuk menyalakan proxy seluruh sistem lewat USB

## Pemakaian lewat USB
1. Aktifkan USB debugging, colok ke PC, pasang platform-tools (adb).
2. Di aplikasi, kosongkan centang "Izinkan perangkat lain", tekan Mulai proxy.
3. Di PC jalankan pc/connect.bat (adb forward + proxy sistem Windows).
   Aplikasi yang tidak mengikuti proxy sistem: pakai Proxifier atau tun2socks ke socks5://127.0.0.1:1080.

## Pemakaian lewat Wi-Fi / hotspot
Centang "Izinkan perangkat lain", lalu set proxy ke IP HP:port. Sangat disarankan isi password.

## Build tanpa Android Studio
Upload folder ini ke GitHub (termasuk .github), lalu Actions > Build APK > Run workflow.
