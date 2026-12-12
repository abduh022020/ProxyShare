@echo off
rem Menghubungkan PC ke ProxyShare lewat USB (butuh adb / platform-tools di PATH)
set PORT=1080
adb forward tcp:%PORT% tcp:%PORT%
reg add "HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings" /v ProxyEnable /t REG_DWORD /d 1 /f
reg add "HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings" /v ProxyServer /t REG_SZ /d "127.0.0.1:%PORT%" /f
echo.
echo Proxy sistem Windows aktif (127.0.0.1:%PORT%). Jalankan disconnect.bat untuk mematikan.
pause
