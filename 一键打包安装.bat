@echo off
chcp 65001 >nul
title PhotoFix 一键打包安装

cd /d "%~dp0"

set JAVA_HOME=C:\Users\Administrator\.jdks\jbr-21.0.11
set ADB=C:\Users\Administrator\AppData\Local\Android\Sdk\platform-tools\adb.exe

echo.
echo ============================================
echo   PhotoFix 一键打包安装
echo ============================================
echo.

echo [1/3] 检查手机连接...
"%ADB%" devices >nul 2>&1
"%ADB%" get-state 2>nul | findstr /i "device" >nul
if errorlevel 1 (
    echo   [警告] 未检测到手机，请确认：
    echo     1. 数据线已连接
    echo     2. 手机已开启 USB 调试
    echo     3. 手机上点了"允许 USB 调试"
    echo.
    echo   仍继续打包，稍后可手动安装 APK。
) else (
    echo   手机已连接。
)

echo.
echo [2/3] 正在打包（使用 Java 21，跳过 Android Studio）...
call gradlew.bat assembleDebug --offline --console=plain
if errorlevel 1 (
    echo.
    echo [失败] 打包出错，请把上面的日志发给牛工。
    echo.
    pause
    exit /b 1
)

echo.
echo [3/3] 正在安装到手机...
"%ADB%" install -r app\build\outputs\apk\debug\app-debug.apk
if errorlevel 1 (
    echo.
    echo [提示] 自动安装失败，请手动安装：
    echo   %CD%\app\build\outputs\apk\debug\app-debug.apk
    echo   （vivo 手机需先关闭纯净模式）
) else (
    echo.
    echo [完成] 已安装到手机，可以直接打开使用了。
)

echo.
echo ============================================
pause
