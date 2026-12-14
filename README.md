# PS5 elfs Dashboard

**All your PS5 payload web pages in one Android app.**

<p>
  <img src="docs/screenshots/home.jpg" width="200" alt="Home">
  <img src="docs/screenshots/inside-app.jpg" width="200" alt="A payload page open inside the app">
  <img src="docs/screenshots/scan.jpg" width="200" alt="Scanning the PS5 for payloads">
</p>

Payload Manager, Kraken Mount, HearBridge, CheatRunner, ShadowMount+… each one has its own
web page on its own port. PS5 elfs Dashboard finds them and puts them in one app: tap a tile and the page
opens inside the app, and it stays loaded while you switch to another one. No bookmarks, no pile
of browser tabs.

## Get it

On your phone, open the [latest release](https://github.com/morsyfadl/PS5-elfs/releases/latest),
download **PS5-elfs.apk** and open it (allow installing apps when Android asks). Android 8 or newer.

## How it works

- **First run:** tap *Find my PS5*. The PS5 needs to be jailbroken, on the same Wi-Fi, with at least one payload running.
- **Scan:** finds every payload page that's running and adds it with its name and icon. Payloads with
  unusual ports show up with a *Deep scan*. Loader ports (like 9021) are never touched.
- **Use:** tap to open, hold for options (copy address, rename, the project's GitHub page). The dot shows if it's running.

## Missing a payload?

The app knows about 20 payloads by name, port and icon. If yours shows up as "Port 1234" or not at all,
[open an issue](https://github.com/morsyfadl/PS5-elfs/issues) with its name and GitHub link, or add it to
[`dashboard/tools/known_payloads.json`](dashboard/tools/known_payloads.json). The app downloads that list
when it starts, so new entries reach everyone without an app update.

## Bonus: a Payload Manager source

This repo is also a custom source for [PS5 Payload Manager](https://github.com/itsPLK/ps5-payload-manager)
with HearBridge, Kraken Mount and VI-Patch, updated every 3 hours from their releases:

```
https://raw.githubusercontent.com/morsyfadl/PS5-elfs/main/payloads.json
```

Want your own? Fork the repo and add payloads to [`sources.json`](sources.json). The repo and the release
file name are enough; name, description and icon are taken from the payload's GitHub:

```json
{ "repo": "owner/project", "asset": "^project.*\\.elf$" }
```

## Credits

Payload icons belong to their projects and are loaded from their GitHub repos (or
[Payload Manager's catalogue](https://github.com/itsPLK/ps5-payloads-mirror)). Not affiliated with Sony.
Releasing a new version: [docs/RELEASING.md](docs/RELEASING.md). License: [MIT](LICENSE).
