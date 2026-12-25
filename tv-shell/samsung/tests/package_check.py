"""Check Indi TV's source tree or unsigned Samsung WGT before device signing."""

import argparse
import re
import struct
import xml.etree.ElementTree as ET
import zipfile
from html.parser import HTMLParser
from pathlib import Path, PurePosixPath
from urllib.parse import urlsplit


APP = Path(__file__).resolve().parents[1] / "app"
WIDGET = "{http://www.w3.org/ns/widgets}"
TIZEN = "{http://tizen.org/ns/widgets}"
WEBAPIS = "$WEBAPIS/webapis/webapis.js"
PERMISSIONS = {"internet", "tv.inputdevice", "download", "filesystem.read", "filesystem.write"}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def bundle(path):
    if path.is_dir():
        return {p.relative_to(path).as_posix(): p.read_bytes()
                for p in path.rglob("*") if p.is_file()}
    with zipfile.ZipFile(path) as archive:
        files = {}
        for item in archive.infolist():
            name = item.filename
            parts = name.rstrip("/").split("/")
            require("\\" not in name and not {"", ".", ".."}.intersection(parts),
                    f"Invalid archive path {name!r}")
            if item.is_dir():
                continue
            require(name not in files, f"Duplicate archive entry {name}")
            require(item.compress_type in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED),
                    f"Unsupported compression for {name}")
            files[name] = archive.read(item)  # Also verifies the entry CRC.
        return files


class Assets(HTMLParser):
    def __init__(self):
        super().__init__()
        self.scripts = []
        self.stylesheets = []

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if tag == "script" and attrs.get("src"):
            self.scripts.append(attrs["src"])
        if tag == "link" and attrs.get("rel") == "stylesheet":
            self.stylesheets.append(attrs.get("href", ""))


def check(files):
    for name in ("config.xml", "index.html", "icon.png", "defaults.js", "cinema.webp", "topics.webp"):
        require(files.get(name), f"Missing or empty {name} at widget root")
    for name in files:
        require(not name.lower().endswith((".p12", ".pem", ".key", ".pfx", ".jks", ".keystore")),
                f"Remove private credentials from widget: {name}")
        require(not re.fullmatch(r"(?:author-signature|signature\d+)\.xml", name),
                "Check the unsigned widget before signing it on the installer")

    root = ET.fromstring(files["config.xml"])
    require(root.tag == WIDGET + "widget" and root.get("id"), "Wrong widget root")
    require(root.findtext(WIDGET + "name") == "Indi TV", "Incorrect display name")
    version = root.get("version", "")
    require(re.fullmatch(r"\d+\.\d+\.\d+", version) and
            all(int(n) <= limit for n, limit in zip(version.split("."), (255, 255, 65535))),
            "Invalid Tizen widget version")
    expected = {
        TIZEN + "application": {"package": "IndiTVq8Lm", "id": "IndiTVq8Lm.IndiTV", "required_version": "5.0"},
        TIZEN + "profile": {"name": "tv-samsung"},
        WIDGET + "access": {"origin": "*"},
        WIDGET + "content": {"src": "index.html"},
        WIDGET + "icon": {"src": "icon.png"},
    }
    for tag, attrs in expected.items():
        nodes = root.findall(tag)
        require(len(nodes) == 1 and attrs.items() <= nodes[0].attrib.items(),
                f"Missing or incorrect {tag} in config.xml")
    declared = {tag.get("name") for tag in root.findall(TIZEN + "privilege")}
    require(declared == {"http://tizen.org/privilege/" + p for p in PERMISSIONS},
            "Unexpected or missing privileges")

    icon = files["icon.png"]
    require(icon.startswith(b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR") and
            icon[16:24] == struct.pack(">II", 117, 117), "Expected 117x117 PNG launcher icon")
    assets = Assets()
    assets.feed(files["index.html"].decode("utf-8"))
    assets.close()
    require(WEBAPIS in assets.scripts, "Missing Samsung WebAPIs script")
    for url in assets.scripts + assets.stylesheets:
        if url != WEBAPIS:
            parsed = urlsplit(url)
            require(not parsed.scheme and not parsed.netloc and files.get(str(PurePosixPath(parsed.path))),
                    f"Missing or external application resource {url!r}")
    require(not re.search(rb"(?i)\b(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}\b", files["defaults.js"]),
            "Remove the default MAC address before distributing this build")
    return version


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("path", type=Path, nargs="?", default=APP, help="Widget directory or unsigned .wgt")
    args = parser.parse_args()
    try:
        data = bundle(args.path)
        print(f"OK: Indi TV {check(data)}, Tizen 5.0+, {len(data)} files")
    except (OSError, ValueError, ET.ParseError, zipfile.BadZipFile) as error:
        parser.exit(1, f"Package check failed: {error}\n")
