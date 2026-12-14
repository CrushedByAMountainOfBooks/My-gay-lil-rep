#!/usr/bin/env python3
"""Rebuild payloads.json and icons.json for PS5 Payload Manager.

Add a payload by adding {"repo": "owner/name", "asset": "regex for the release file"} to
sources.json. Everything else is filled in from GitHub: the name (repo name), the description
(repo description), and the icon (found in the repo itself, else the one Payload Manager's
official catalogue uses). Any of "id", "name", "description", "category", "icon" in
sources.json overrides the automatic value.

- payloads.json: one entry per repo in sources.json, from its latest GitHub release.
  Download links point at the author's own release; every entry carries a SHA-256.
- icons.json: every image in icons/ (PNG/JPEG/SVG), resized to 128x128 and squeezed
  under the manager's 12,288-character data-URI limit. Needs Pillow for PNG/JPEG.
"""
import base64
import hashlib
import io
import json
import os
import re
import sys
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent
CATALOG_NAME = "Fadl's PS5 Payloads"
API = "https://api.github.com/repos/{repo}/releases/latest"
ICON_LIMIT = 12288
ICON_DARK_BG = (24, 24, 27)


def get(url, accept="application/vnd.github+json"):
    headers = {"Accept": accept, "User-Agent": "payload-catalog"}
    token = os.environ.get("GITHUB_TOKEN")
    if token and url.startswith("https://api.github.com/"):
        headers["Authorization"] = f"Bearer {token}"
    with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=120) as r:
        return r.read()


# ---------- payloads ----------

def sha256_of(asset):
    digest = asset.get("digest") or ""
    if digest.startswith("sha256:"):
        return digest.split(":", 1)[1]
    return hashlib.sha256(get(asset["browser_download_url"], "application/octet-stream")).hexdigest()


def build_entry(src, release):
    pattern = re.compile(src["asset"])
    matches = [a for a in release.get("assets", []) if pattern.search(a["name"])]
    if not matches:
        raise RuntimeError(f"{src['repo']} {release.get('tag_name')}: no asset matches {src['asset']}")
    asset = matches[0]
    entry = {
        "id": src["id"],
        "name": src["name"],
        "filename": asset["name"],
        "url": asset["browser_download_url"],
        "version": release["tag_name"],
        "last_update": (release.get("published_at") or "")[:10],
        "description": src.get("description", ""),
        "category": src.get("category", "Uncategorized"),
        "checksum": sha256_of(asset),
        "author": src.get("author", src["repo"].split("/")[0]),
        "source": f"https://github.com/{src['repo']}",
        "details_url": f"https://github.com/{src['repo']}#readme",
    }
    if src.get("icon"):
        entry["icon_key"] = src["icon"]
    return entry


# ---------- icons ----------

def data_uri(mime, raw):
    return f"data:{mime};base64,{base64.b64encode(raw).decode()}"


def encode_icon(path):
    if path.suffix.lower() == ".svg":
        uri = data_uri("image/svg+xml", path.read_bytes())
        if len(uri) > ICON_LIMIT:
            raise RuntimeError(f"{path.name}: SVG too large ({len(uri)} chars)")
        return uri

    from PIL import Image  # only needed for raster icons

    src = Image.open(path).convert("RGBA")
    for size in (128, 112, 96):
        im = src.resize((size, size), Image.LANCZOS)
        # 1) plain PNG, 2) palette PNG (keeps transparency), 3) JPEG on a dark tile
        attempts = [("image/png", lambda b, im=im: im.save(b, "PNG", optimize=True))]
        for colors in (256, 128, 64, 32):
            attempts.append(("image/png", lambda b, c=colors, im=im:
                             im.quantize(c, method=Image.FASTOCTREE).save(b, "PNG", optimize=True)))
        flat = Image.new("RGB", im.size, ICON_DARK_BG)
        flat.paste(im, mask=im.split()[3])
        for q in (90, 82, 75, 65, 55):
            attempts.append(("image/jpeg", lambda b, q=q, flat=flat:
                             flat.save(b, "JPEG", quality=q, optimize=True, progressive=True)))
        for mime, save in attempts:
            buf = io.BytesIO()
            save(buf)
            uri = data_uri(mime, buf.getvalue())
            if len(uri) <= ICON_LIMIT:
                return uri
    raise RuntimeError(f"{path.name}: could not fit under {ICON_LIMIT} chars")


def build_icons():
    icon_dir = ROOT / "icons"
    icons = {}
    if icon_dir.is_dir():
        for p in sorted(icon_dir.iterdir()):
            if p.suffix.lower() in (".png", ".jpg", ".jpeg", ".webp", ".svg"):
                icons[p.stem] = encode_icon(p)
    (ROOT / "icons.json").write_text(json.dumps({"icons": icons}, indent=2) + "\n")
    return icons


# ---------- main ----------

sys.path.insert(0, str(ROOT / "tools"))
import github_icons  # noqa: E402


def fill_defaults(src):
    """Name, id, description and icon key from GitHub when sources.json leaves them out."""
    repo_name = src["repo"].split("/")[-1]
    src.setdefault("id", re.sub(r"[^a-z0-9]+", "-", repo_name.lower()).strip("-"))
    src.setdefault("icon", src["id"])
    if "name" not in src or "description" not in src:
        try:
            info = github_icons.repo_info(src["repo"])
        except Exception:
            info = {}
        src.setdefault("name", repo_name)
        src.setdefault("description", info.get("description") or "")
    return src


def fetch_missing_icon(src):
    """Saves icons/<icon>.<ext> from the payload's own repo (or the official catalogue) if there's none yet."""
    icon_dir = ROOT / "icons"
    icon_dir.mkdir(exist_ok=True)
    if list(icon_dir.glob(src["icon"] + ".*")):
        return
    url = github_icons.find_icon_url(src["repo"])
    try:
        if url:
            data, ext = github_icons.download(url), url.rsplit(".", 1)[-1].lower()
        else:
            uri = github_icons.catalog_icon(src["repo"])
            if not uri:
                print(f"WARN {src['repo']}: no icon found; it will use the default", file=sys.stderr)
                return
            mime, b64 = uri[5:].split(";base64,", 1)
            data, ext = base64.b64decode(b64), {"image/jpeg": "jpg", "image/webp": "webp", "image/svg+xml": "svg"}.get(mime, "png")
        if ext == "jpeg":
            ext = "jpg"
        (icon_dir / f"{src['icon']}.{ext}").write_bytes(data)
        print(f"icon for {src['repo']}: {url or 'official catalogue'}")
    except Exception as e:
        print(f"WARN {src['repo']}: icon download failed ({e})", file=sys.stderr)


def main():
    sources = [fill_defaults(s) for s in json.loads((ROOT / "sources.json").read_text())]
    for src in sources:
        fetch_missing_icon(src)
    icons = build_icons()

    out_path = ROOT / "payloads.json"
    old = {}
    if out_path.exists():
        old = {p.get("id", p["name"]): p for p in json.loads(out_path.read_text()).get("payloads", [])}

    payloads, failed = [], []
    for src in sources:
        if src.get("icon") and src["icon"] not in icons:
            print(f"WARN {src['name']}: no icons/{src['icon']}.png, it will use the default icon", file=sys.stderr)
        try:
            release = json.loads(get(API.format(repo=src["repo"])))
            payloads.append(build_entry(src, release))
        except Exception as e:  # keep the last good entry rather than dropping the payload
            print(f"WARN {src['repo']}: {e}", file=sys.stderr)
            failed.append(src["repo"])
            if src["id"] in old:
                payloads.append(old[src["id"]])

    catalog = {"name": CATALOG_NAME, "icons_url": "icons.json", "payloads": payloads}
    out_path.write_text(json.dumps(catalog, indent=2, ensure_ascii=False) + "\n")
    print(f"wrote {len(payloads)} payloads, {len(icons)} icons" + (f", failed: {failed}" if failed else ""))
    return 1 if failed and len(failed) == len(sources) else 0


if __name__ == "__main__":
    sys.exit(main())
