"""Extracts the sample photos from the photo branch and writes resized masters under <storage root>/items/demo-photos.

Usage: python scripts/demo/prepare_photos.py [storage root, default <repo>/uploads] [manifest csv]
With a manifest (demo_photos.csv, written by generate_demo.py) every listing in it also gets its own photo files.
Run `git fetch origin` first so the branch named in photo_catalog.PHOTO_REF exists locally.
"""
import csv
import html
import io
import re
import subprocess
import sys
import tarfile
from pathlib import Path

from PIL import Image, ImageOps

sys.path.insert(0, str(Path(__file__).resolve().parent))
from photo_catalog import (CATALOG, FOLDERS, FULL_SIZE, MASTERS, PHOTO_DIR_IN_REF, PHOTO_REF,  # noqa: E402
                           THUMB_SIZE, link_item, master_path)

repo = Path(__file__).resolve().parents[2]
root = Path(sys.argv[1]) if len(sys.argv) > 1 else repo / "uploads"
archive = subprocess.run(["git", "archive", "--format=tar", PHOTO_REF, PHOTO_DIR_IN_REF],
                         cwd=repo, check=True, capture_output=True).stdout
files = {}
with tarfile.open(fileobj=io.BytesIO(archive)) as tar:
    for member in tar.getmembers():
        if member.isfile():
            files[member.name[len(PHOTO_DIR_IN_REF) + 1:]] = tar.extractfile(member).read()

(root / MASTERS).mkdir(parents=True, exist_ok=True)
(root / MASTERS / "SOURCES.md").write_bytes(files["SOURCES.md"])


def credits_page(markdown):
    """SOURCES.md as a small HTML page (served at /uploads/items/demo-photos/nguon-anh.html, linked from the footer)."""
    def inline(text):
        return re.sub(r"\[([^\]]+)\]\(([^)]+)\)", r'<a href="\2" rel="noopener">\1</a>', html.escape(text, quote=False))
    out, in_list, in_table = [], False, False
    for line in markdown.splitlines():
        if not line.startswith("- ") and in_list:
            out.append("</ul>"); in_list = False
        if not line.startswith("|") and in_table:
            out.append("</table>"); in_table = False
        if line.startswith("# "):
            out.append(f"<h1>{inline(line[2:])}</h1>")
        elif line.startswith("- "):
            if not in_list:
                out.append("<ul>"); in_list = True
            out.append(f"<li>{inline(line[2:])}</li>")
        elif line.startswith("|"):
            cells = [c.strip() for c in line.strip("|").split("|")]
            if set("".join(cells)) <= set("-: "):
                continue
            if not in_table:
                out.append("<table>"); in_table = True
                out.append("<tr>" + "".join(f"<th>{inline(c)}</th>" for c in cells) + "</tr>")
            else:
                out.append("<tr>" + "".join(f"<td>{inline(c)}</td>" for c in cells) + "</tr>")
        elif line.strip():
            out.append(f"<p>{inline(line)}</p>")
    out.append("</ul>" if in_list else "</table>" if in_table else "")
    style = ("body{font-family:system-ui,sans-serif;max-width:860px;margin:2rem auto;padding:0 1rem;color:#222;line-height:1.5}"
             "table{border-collapse:collapse;width:100%;font-size:14px}td,th{border:1px solid #ddd;padding:4px 8px;text-align:left}"
             "a{color:#7a4a2a}")
    return ('<!DOCTYPE html><html lang="vi"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width">'
            f'<title>Nguồn ảnh minh họa - CampusFlow</title><style>{style}</style></head><body>'
            '<p><a href="/">&larr; Về CampusFlow</a></p>' + "\n".join(out) + "</body></html>")


(root / MASTERS / "nguon-anh.html").write_text(credits_page(files["SOURCES.md"].decode("utf-8")), encoding="utf-8")


def save(image, path, side):
    copy = image.copy()
    copy.thumbnail((side, side), Image.LANCZOS)
    copy.save(path, "JPEG", quality=85, optimize=True, progressive=True)  # a fresh save drops EXIF metadata


count = 0
for category, entries in CATALOG.items():
    for _title, _lo, _hi, photo in entries:
        original = ImageOps.exif_transpose(Image.open(io.BytesIO(files[f"{FOLDERS[category]}/{photo}.jpg"]))).convert("RGB")
        w, h = original.size
        # Variant b: a tighter crop; only the bicycle photos (no logos or text) are mirrored too
        crop = original.crop((int(w * 0.06), int(h * 0.04), int(w * 0.96), int(h * 0.97)))
        variant_b = ImageOps.mirror(crop) if category == 5 else crop
        for variant, image in (("a", original), ("b", variant_b)):
            save(image, master_path(root, photo, variant, False), FULL_SIZE)
            save(image, master_path(root, photo, variant, True), THUMB_SIZE)
        count += 1
print(f"{count} photos, {count * 4} files in {root / MASTERS}")

if len(sys.argv) > 2:
    with open(sys.argv[2], encoding="utf-8") as manifest:
        rows = list(csv.DictReader(manifest))
    for row in rows:
        link_item(root, int(row["item_id"]), row["photo"], row["variant"])
    print(f"{len(rows)} listings linked in {root / 'items/demo'}")
