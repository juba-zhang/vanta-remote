@echo off
setlocal
chcp 65001 >nul
set "DEST=%VANTA_INSTALL_DIR%"
if "%DEST%"=="" set "DEST=%LOCALAPPDATA%\Programs\VANTA PC"
echo.
echo   VANTA PC  -  installing to: %DEST%
echo.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0install.ps1" -Dest "%DEST%" -Zip "%~dp0payload.zip"
if errorlevel 1 (
  echo.
  echo   Installation failed.
  pause
  exit /b 1
)
echo.
echo   Done.  VANTA PC has been installed.
echo   Shortcuts: Desktop + Start Menu   Uninstall: "Apps and Features" or uninstall.cmd
echo.
start "" "%DEST%\VANTA PC.exe"
ping -n 3 127.0.0.1 >nul
exit /b 0