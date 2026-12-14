@echo off
setlocal EnableExtensions
REM Push this folder to github.com/morsyfadl/PS5-elfs
REM Usage: double-click, or run:  push.bat "message"

set "OWNER=morsyfadl"
set "REPO=PS5-elfs"
set "REMOTE=https://github.com/%OWNER%/%REPO%.git"

cd /d "%~dp0"

where git >nul 2>&1 || (
  echo Git is not installed. Get it from https://git-scm.com/download/win and run this again.
  goto :fail
)

REM --- create the GitHub repo if the GitHub CLI is available and the repo doesn't exist yet
where gh >nul 2>&1 && gh auth status >nul 2>&1 && (
  gh repo view %OWNER%/%REPO% >nul 2>&1 || (
    echo Creating public repo %OWNER%/%REPO% ...
    gh repo create %OWNER%/%REPO% --public --description "Custom source for PS5 Payload Manager" || goto :fail
  )
)

REM --- first run: make this folder a git repo linked to GitHub
if not exist ".git" (
  git init -b main || goto :fail
  git remote add origin "%REMOTE%" || goto :fail
)
git config user.name >nul 2>&1 || git config user.name "%OWNER%"
git config user.email >nul 2>&1 || git config user.email "%OWNER%@users.noreply.github.com"

REM --- commit local changes
set "MSG=%~1"
if "%MSG%"=="" set "MSG=Update sources %DATE% %TIME:~0,5%"
git add -A
git diff --cached --quiet || git commit -m "%MSG%" || goto :fail

REM --- bring in the daily bot updates first (skipped while the GitHub repo is still empty)
git ls-remote --exit-code --heads origin main >nul 2>&1 && (
  git pull --rebase --autostash origin main || (
    echo.
    echo Pull hit a conflict. Nothing was pushed. Running "git rebase --abort" to undo.
    git rebase --abort
    goto :fail
  )
)

git push -u origin main || goto :fail

echo.
echo Done. Source URL for Payload Manager:
echo   https://raw.githubusercontent.com/%OWNER%/%REPO%/main/payloads.json
echo The GitHub Action rebuilds payloads.json in a minute or two:
echo   https://github.com/%OWNER%/%REPO%/actions
pause
exit /b 0

:fail
echo.
echo Stopped. See the message above.
echo If it says "repository not found", create an EMPTY public repo named %REPO%
echo at https://github.com/new (no README), then run this again.
pause
exit /b 1
