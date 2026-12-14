# Releasing

1. Add a section for the new version at the top of [CHANGELOG.md](../CHANGELOG.md):
   ```
   ## 0.2.0

   - What changed
   ```
2. Double-click `release.bat` and type `0.2.0` (or create the release `v0.2.0` on github.com). It pushes your changes and tags `v0.2.0`.
   From a phone instead: on GitHub, Releases > Draft a new release > tag `v0.2.0` > Publish.
   The build then attaches the APK and replaces the notes with the changelog section.
3. GitHub builds the signed APK and creates the release with that changelog section as its notes
   (about 3 minutes). Check it under [Actions](https://github.com/morsyfadl/PS5-elfs/actions).

Pushes without a tag only make a test build (attached to the Actions run, not a release).

## Signing key

Releases are signed with the key in the repo secrets `KEYSTORE_B64` (the keystore, base64) and
`KEYSTORE_PASS` (its password). Keep a private backup of both: an installed app only accepts
updates signed with the same key. Without the secrets, release builds stop with an error.

## What updates by itself

- `payloads.json` / `icons.json` (the Payload Manager source): every 3 hours, from the payloads' releases.
- `dashboard/known.json` (the app's payload list and icon links): every 3 hours, from
  `dashboard/tools/known_payloads.json` and the payloads' GitHub repos. The app downloads it at start.
