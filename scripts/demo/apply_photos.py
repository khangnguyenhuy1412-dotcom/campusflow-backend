"""Gives the demo listings already in the local database a matching photo, title and price.

Usage (repository root, after prepare_photos.py): python scripts/demo/apply_photos.py [storage root, default ./uploads]
Only seeded listings (id >= 10000) without photos are touched:
- a listing with no deal yet gets any photo of its category, that photo's title and a price in its range;
- a listing with a fixed price (accepted or completed request, a pending request with its own offer, or any
  payment, even refunded) keeps its price, because
  offers, payments and wallets point to it, and gets the least used photo whose price range is near that price;
  when nothing in the category is near, it keeps its old title and stays without a photo;
- any other listing (no request, or only rejected, cancelled or plain pending ones) is treated like one with no deal.
Listings shown on the home page are served first, so they rarely share a photo.
"""
import ast
import math
import random
import re
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from photo_catalog import CATALOG, PHOTO_CATEGORY, item_urls, link_item, variant_for  # noqa: E402

MYSQL = ["docker", "exec", "-i", "campusflow-mysql", "sh", "-c",
         'mysql --default-character-set=utf8mb4 -N -B -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DATABASE"']
KEEP_TITLE_PHOTOS = {"MacBook Pro M2 14 inch 16GB/512GB": "laptop-man-hinh-sang"}
NEAR_PRICE = math.log(1.6)   # "near": within 1.6x of a photo's price range
MAX_PRICE_GAP = math.log(2.5)


def mysql(sql):
    result = subprocess.run(MYSQL, input=sql.encode("utf-8"), capture_output=True, check=True)
    return [line.split("\t") for line in result.stdout.decode("utf-8").splitlines() if line]


def q(text):
    return "'" + text.replace("\\", "\\\\").replace("'", "''") + "'"


def old_titles():
    """Titles of the catalogue the demo seed used before the photo catalogue."""
    source = subprocess.run(["git", "show", "HEAD:scripts/demo/generate_demo.py"], capture_output=True, check=True,
                            cwd=Path(__file__).resolve().parents[2])
    literal = re.search(r"CATALOG = (\{.*?\n\})\n", source.stdout.decode("utf-8"), re.S).group(1)
    return {t for entries in ast.literal_eval(literal).values() for t, *_ in entries}


def price_gap(price, lo, hi):
    if price <= 0:
        return 0.0
    if lo <= price <= hi:
        return 0.0
    return abs(math.log(price / (lo if price < lo else hi)))


random.seed(20261221)
root = Path(sys.argv[1] if len(sys.argv) > 1 else "uploads")
known = old_titles()
rows = mysql("""SELECT i.id, i.category_id, i.title, CAST(i.price AS UNSIGNED), i.item_type, i.status,
                       EXISTS (SELECT 1 FROM exchange_requests er WHERE er.item_id = i.id
                               AND (er.status IN ('ACCEPTED', 'COMPLETED')
                                    OR (er.status = 'PENDING' AND er.offer_price IS NOT NULL)
                                    OR EXISTS (SELECT 1 FROM payments p WHERE p.exchange_request_id = er.id)))
                FROM items i
                WHERE i.id >= 10000 AND NOT EXISTS (SELECT 1 FROM item_images im WHERE im.item_id = i.id)""")
visible = [r for r in rows if r[5] in ("AVAILABLE", "IN_TRANSACTION")]
others = [r for r in rows if r[5] not in ("AVAILABLE", "IN_TRANSACTION")]
random.shuffle(visible)
random.shuffle(others)

uses = {photo: 0 for photo in PHOTO_CATEGORY}
sql, skipped, done = ["START TRANSACTION;"], [], 0
for item_id, category, title, price, item_type, status, locked in visible + others:
    item_id, category, price = int(item_id), int(category), int(price)
    new_title, new_price, photo = None, None, None
    if title in KEEP_TITLE_PHOTOS:
        photo = KEEP_TITLE_PHOTOS[title]
    elif title in known and category in CATALOG:
        entries = CATALOG[category]
        if locked == "1":
            gaps = [(price_gap(price, lo * 1000, hi * 1000), e) for e in entries for lo, hi in [e[1:3]]]
            near = [e for gap, e in gaps if gap <= NEAR_PRICE]
            if near:
                least = min(uses[e[3]] for e in near)
                entry = random.choice([e for e in near if uses[e[3]] == least])
            else:
                gap, entry = min(gaps, key=lambda ge: ge[0])
                entry = entry if gap <= MAX_PRICE_GAP else None
            if entry:
                new_title, photo = entry[0], entry[3]
        else:
            least = min(uses[p] for *_, p in entries)
            t, lo, hi, photo = random.choice([e for e in entries if uses[e[3]] == least])
            new_title = t
            if item_type == "SALE":
                new_price = random.randint(lo // 5, hi // 5) * 5 * 1000
    if photo is None:
        skipped.append(f"{item_id} {status} {title} ({price:,}đ)")
        continue
    variant = variant_for(uses[photo])
    uses[photo] += 1
    link_item(root, item_id, photo, variant)
    url, thumb = item_urls(item_id)
    changes = []
    if new_title:
        changes.append(f"title = {q(new_title)}")
    if new_price is not None:
        changes.append(f"price = {new_price}")
    if changes:
        sql.append(f"UPDATE items SET {', '.join(changes)} WHERE id = {item_id};")
    sql.append("INSERT INTO item_images (item_id, image_url, thumbnail_url, is_primary, sort_order, created_at) "
               f"SELECT id, {q(url)}, {q(thumb)}, 1, 0, created_at FROM items WHERE id = {item_id};")
    done += 1
sql.append("COMMIT;")

mysql("\n".join(sql))
print(f"photos added to {done} listings, {len(skipped)} left without a photo:")
for line in skipped:
    print("  " + line)
shared = sorted(((n, p) for p, n in uses.items() if n > 2), reverse=True)[:5]
print("most reused photos:", ", ".join(f"{p} x{n}" for n, p in shared) or "none")
