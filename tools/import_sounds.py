"""Stage a user-owned Pixel audio tree for private builds. No network access."""
import argparse
import hashlib
from pathlib import Path
import tempfile
import shutil
import mutagen

ROOT = Path(__file__).resolve().parents[1]
CATEGORIES = ("ringtones", "notifications", "alarms", "ui")


def stage(source, output):
    if output.exists():
        raise FileExistsError("Move the existing private Pixel pack before importing another.")
    output.parent.mkdir(exist_ok=True, parents=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        target = Path(tmp) / "pixel"
        seen = set()
        for category in CATEGORIES:
            folder = target / category
            folder.mkdir(parents=True)
            for original in sorted((source / category).glob("*.ogg")):
                if original.is_symlink() or not original.stem.replace("_", "").isalnum():
                    raise ValueError(original.name)
                digest = hashlib.sha256(original.read_bytes()).digest()
                if digest in seen and category != "ui":
                    continue
                seen.add(digest)
                copy = folder / original.name
                shutil.copyfile(original, copy)
                audio = mutagen.File(copy)
                if audio is None or audio.info.length <= 0:
                    raise ValueError(copy.name)
                if category != "ui":
                    name = {"Schools_out": "School's Out", "Orders_up": "Order's Up"}.get(
                        copy.stem, copy.stem.replace("_", " ").title())
                    audio["title"] = [name]
                    audio.save()
            if not any(folder.iterdir()):
                raise ValueError("Missing " + category)
        mapping = ROOT / "app/src/main/assets/pixel/map"
        required = {line.split()[0] for line in mapping.read_text().splitlines() if line}
        required.update(["NFCSuccess", "NFCFailure", "VideoStop"])
        missing = required - {x.stem for x in (target / "ui").glob("*.ogg")}
        if missing:
            raise ValueError("Missing UI files: " + ", ".join(sorted(missing)))
        target.rename(output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("audio", type=Path, help="Local system/media/audio folder")
    stage(parser.parse_args().audio, ROOT / "private/assets/pixel")

