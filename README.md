# Fadl's PS5 Payloads

Custom source for [PS5 Payload Manager](https://github.com/itsPLK/ps5-payload-manager):
HearBridge, Kraken Mount and VI-Patch, with their official icons.
Downloads come straight from each author's GitHub release, with SHA-256 checksums.

Add this under **Settings → Manage Sources → Add Source**:

    https://raw.githubusercontent.com/morsyfadl/PS5-elfs/main/payloads.json

## Add a payload

1. Add an entry to `sources.json`: `id`, `name`, GitHub `repo`, an `asset` regex
   matching the release file, and `icon` (file name in `icons/` without extension).
2. Drop a square logo in `icons/` (PNG, JPEG or SVG; it gets resized and compressed).
3. Run `push.bat`. The GitHub Action rebuilds `payloads.json` and `icons.json`.

The Action also runs daily and on Actions → Update payload catalog → Run workflow.
Don't edit `payloads.json` or `icons.json` by hand; they're regenerated.

## PS5 Dashboard (Android app)

`dashboard/` is a small Android app with a PS5-style home screen for the payload web
pages (Payload Manager, Kraken Mount, HearBridge, plus any you add). Each page opens
inside the app and stays alive in the background, so there are no browser tabs.

Pushing anything under `dashboard/` makes GitHub build it. Download the APK on your phone from
https://github.com/morsyfadl/PS5-elfs/releases/download/dashboard/PS5-Dashboard.apk

The signing key (`dashboard/signing.keystore`) lives in the repo so every build can
update the installed app in place. Only install APKs you built from this repo.
