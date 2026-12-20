@echo off
where pwsh.exe >nul 2>nul
if errorlevel 1 (
  echo PowerShell 7.4 or newer is required. Install it, then run this file again.
  pause
  exit /b 1
)
pwsh.exe -NoProfile -File "%~dp0setup.ps1"
if errorlevel 1 (
  echo Setup failed. Check the message above; no Windows Pebrel binary was replaced.
) else (
  echo Setup complete. Restart Pi inside official Pebrel and run /mobile-reader.
)
pause
