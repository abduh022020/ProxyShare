# ProxyShare
Server SOCKS5 di Android. Buka folder ini di Android Studio, lalu Build > Build APK.

## Pemakaian lewat USB (tanpa Wi-Fi/hotspot)
1. Aktifkan USB debugging di HP, colok ke PC.
2. Di aplikasi: biarkan centang "Izinkan perangkat lain" KOSONG, tekan Mulai proxy (port 1080).
3. Di PC: `adb forward tcp:1080 tcp:1080`
4. Set proxy SOCKS5 127.0.0.1:1080 di browser/aplikasi (atau pakai Proxifier / tun2socks untuk seluruh sistem).

## Pemakaian lewat Wi-Fi
Centang "Izinkan perangkat lain", lalu set proxy SOCKS5 ke IP HP:1080 di perangkat lain.
Jangan aktifkan ini di jaringan publik (proxy tanpa password = open proxy).

## Build tanpa Android Studio
Upload isi folder ini ke repo GitHub (termasuk folder .github). Buka tab Actions > Build APK > Run workflow.
Setelah selesai, unduh APK dari bagian Artifacts, lalu pasang di HP.
