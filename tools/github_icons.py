"""Find a payload's icon inside its own GitHub repository.

Used by build_catalog.py (your Payload Manager source) and dashboard/tools/build_known.py
(the app's payload database). Looks through the repo's file tree for the files payloads
normally ship as their icon (sce_sys/icon0.png is the PS5 app icon), and returns a raw URL.
"""
import json
import os
import re
import urllib.parse
import urllib.request

API = "https://api.github.com/repos/"
SKIP_DIRS = re.compile(r"(^|/)(node_modules|vendor|third_party|external|test|tests|examples?|screenshots?|\.git)(/|$)", re.I)
IMAGE = re.compile(r"\.(png|jpe?g|webp|svg)$", re.I)


def _get_json(url):
    headers = {"Accept": "application/vnd.github+json", "User-Agent": "ps5-elfs"}
    token = os.environ.get("GITHUB_TOKEN")
    if token:
        headers["Authorization"] = f"Bearer {token}"
    with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=60) as r:
        return json.loads(r.read())


def repo_info(repo):
    return _get_json(API + repo)


def repo_tree(repo, branch):
    """[(path, size)] for every file in the repo."""
    t = _get_json(f"{API}{repo}/git/trees/{branch}?recursive=1")
    return [(e["path"], e.get("size", 0)) for e in t.get("tree", []) if e.get("type") == "blob"]


def score(path, size, repo_name=""):
    """Lower is better; None = not an icon candidate."""
    if not IMAGE.search(path) or SKIP_DIRS.search(path) or size > 2_000_000 or (size and size < 300):
        return None
    name = path.rsplit("/", 1)[-1].lower()
    stem = name.rsplit(".", 1)[0]
    if stem == "icon0":
        rank = 0                                                  # the PS5 app icon itself
    elif stem in ("app-icon", "app_icon", "appicon", "apple-touch-icon") or stem.startswith("app-icon"):
        rank = 1
    elif repo_name and re.sub(r"[^a-z0-9]", "", stem) == re.sub(r"[^a-z0-9]", "", repo_name.lower()):
        rank = 1.5                                                # CheatRunner/CheatRunner.png
    elif stem in ("logo", "icon", "favicon") or re.fullmatch(r"(icon|logo)[-_]?\d{2,4}(x\d{2,4})?", stem):
        rank = 2
    elif "icon" in stem or "logo" in stem:
        rank = 4
    else:
        return None
    if re.search(r"(badge|banner|screenshot|preview|social|button|sprite|favicon-16|16x16|32x32)", stem):
        rank += 3
    ext_penalty = {"png": 0, "webp": 0.2, "jpg": 0.3, "jpeg": 0.3, "svg": 0.6}[name.rsplit(".", 1)[-1]]
    return rank + ext_penalty + path.count("/") * 0.05


def pick_icon(files, repo_name=""):
    """Best icon path from [(path, size)], or None."""
    scored = [(score(p, s, repo_name), p) for p, s in files]
    scored = [(sc, p) for sc, p in scored if sc is not None]
    return min(scored)[1] if scored else None


def find_icon_url(repo):
    """Raw URL of the repo's icon, or None. Network errors return None."""
    try:
        branch = repo_info(repo).get("default_branch", "main")
        path = pick_icon(repo_tree(repo, branch), repo.split("/")[-1])
        return f"https://raw.githubusercontent.com/{repo}/{branch}/{urllib.parse.quote(path)}" if path else None
    except Exception:
        return None


def download(url):
    req = urllib.request.Request(url, headers={"User-Agent": "ps5-elfs"})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read()


# ---------- fallback: the icon Payload Manager's official catalogue uses ----------
MIRROR = "https://raw.githubusercontent.com/itsPLK/ps5-payloads-mirror/main/"
_catalog = None


def catalog_icon(repo):
    """data:image/... URI from the official catalogue for this GitHub repo, or None."""
    global _catalog
    try:
        if _catalog is None:
            payloads = json.loads(download(MIRROR + "payloads.json"))
            icons = json.loads(download(MIRROR + "icons.json"))
            icons = icons.get("icons", icons)
            _catalog = {}
            for p in payloads:
                m = re.search(r"github\.com/([^/]+/[^/]+)", p.get("source") or "")
                if m and p.get("icon_key") in icons:
                    _catalog[m.group(1).lower()] = icons[p["icon_key"]]
        return _catalog.get(repo.lower())
    except Exception:
        _catalog = _catalog or {}
        return None
