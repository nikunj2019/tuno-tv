"""Build an Indi TV web app + local JS service with LG's TV-profile CLI."""
import argparse
import io
import json
import os
from pathlib import Path
import shutil
import subprocess
import tarfile
import tempfile
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parent
FILES = {
    "app": """app.js appinfo.json cinema.webp defaults.js icon.png index.html largeIcon.png
              player.css player.js portal.js style.css topics.webp webOSTV-LICENSE.txt webOSTV.js""".split(),
    "service": "index.js package.json services.json transport.js".split()
}


def build(output, preset=""):
    output = Path(output).resolve()
    if output.suffix.lower() != ".ipk":
        raise ValueError("Output needs an .ipk extension")
    if preset:
        url = urlsplit(preset)
        if (url.scheme != "https" or not url.hostname or url.username is not None or
                url.password is not None or url.query or url.fragment or url.port not in (None,443)
                or any(ord(c) < 33 or c == chr(92) for c in preset)):
            raise ValueError("Provide a plain HTTPS portal URL without credentials or parameters")
    cli = os.environ.get("ARES_PACKAGE", "ares-package")
    with tempfile.TemporaryDirectory() as tmp:
        stage = Path(tmp)
        for folder, names in FILES.items():
            (stage / folder).mkdir()
            for name in names:
                shutil.copyfile(ROOT / folder / name, stage / folder / name)
        defaults = stage / "app/defaults.js"
        defaults.write_text("window.IndiDefaultPortal = " + json.dumps(preset) + ";\n", encoding="utf-8")
        info = json.loads((stage / "app/appinfo.json").read_text())
        appid = info["id"]
        (stage / "out").mkdir()
        subprocess.run([cli, "-c", "app", "service"], cwd=stage, check=True)
        subprocess.run([cli, "app", "service", "-o", "out"], cwd=stage, check=True)
        artifact, = (stage / "out").glob("*.ipk")
        contents = subprocess.check_output(["ar", "p", artifact, "data.tar.gz"])
        with tarfile.open(fileobj=io.BytesIO(contents), mode="r:gz") as tar:
            paths = {m.name.lstrip("./"):m for m in tar if m.isfile()}
            for folder, base in (("app", "applications/" + appid), ("service", "services/" + appid + ".service")):
                for name in FILES[folder]:
                    item = paths["usr/palm/" + base + "/" + name]
                    # The TV packager minifies scripts and rewrites JSON metadata.
                    data = tar.extractfile(item).read()
                    if name.endswith(".js"):
                        if not data or (name == "defaults.js" and preset and preset.encode() not in data):
                            raise ValueError("Missing script content or portal preset")
                        continue
                    if name == "appinfo.json":
                        appinfo = json.loads(data)
                        if appinfo["id"] != appid or appinfo["version"] != info["version"]:
                            raise ValueError("Unexpected app metadata")
                        continue
                    if data != (stage / folder / name).read_bytes():
                        raise ValueError("Unexpected packaged file " + name)
            meta = json.loads(tar.extractfile(paths["usr/palm/packages/" + appid + "/packageinfo.json"]).read())
            if meta["id"] != appid or meta["version"] != info["version"] or appid+".service" not in meta["services"]:
                raise ValueError("Unexpected package metadata")
        output.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(artifact, output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--portal", default="", help="Optional public URL only. The MAC is always blank.")
    args = parser.parse_args()
    build(args.output, args.portal)
