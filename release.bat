@echo off
setlocal EnableExtensions
REM Publish a new version: double-click and type the version, or run  release.bat 0.2.0
REM 1) add a "## 0.2.0" section to CHANGELOG.md with what changed
REM 2) run this. It pushes your changes, tags v0.2.0, and GitHub builds the signed APK and the release page.

cd /d "%~dp0"
set "V=%~1"
if "%V%"=="" set /p "V=Version to release (like 0.2.0): "
if "%V%"=="" goto :fail
findstr /b /c:"## %V%" CHANGELOG.md >nul || ( echo CHANGELOG.md has no "## %V%" section yet. Add one first. & goto :fail )

call push.bat "Release %V%" || goto :fail
git tag -a "v%V%" -m "PS5 elfs Dashboard %V%" || goto :fail
git push origin "v%V%" || goto :fail

echo.
echo Tagged v%V%. GitHub is building it now:
echo   https://github.com/morsyfadl/PS5-elfs/actions
echo The release appears here in about 3 minutes:
echo   https://github.com/morsyfadl/PS5-elfs/releases
pause
exit /b 0

:fail
pause
exit /b 1
