"""
Sinh dữ liệu demo cho CampusFlow (chạy trên DB local, KHÔNG dùng cho production).

    python scripts/demo/generate_demo.py > scripts/demo/seed_demo.sql
    bash scripts/demo/load_demo.sh

Dữ liệu đi thẳng vào MySQL nên không gửi email hay gọi payOS. ID demo bắt đầu từ 1000/10000/... để không đụng
dữ liệu cũ; tài khoản demo có email dạng demo.<tên>@<trường>.edu.vn, mật khẩu giống tài khoản sinhvien (SinhVien@123).

Ngoài giao dịch bình thường, dữ liệu cố ý chứa các "mẫu" để admin và AI phát hiện:
  - người bán hay bị khiếu nại (Đỗ Thành Long), người mua hay đòi hoàn tiền (Hồ Tuấn Kiệt)
  - cặp tài khoản tự mua bán để "nuôi" uy tín (Ngô Quang Vinh <-> Ngô Quang Vũ), dùng chung số tài khoản với Trịnh Văn Tài
  - đánh giá bị đòi tiền để sửa (Bùi Đức Mạnh), đánh giá trả đũa, người hay chê, tài khoản mới bán món giá lớn
"""
import random
import sys
import unicodedata

random.seed(20261215)
sys.stdout.reconfigure(encoding="utf-8", newline="\n")
OUT = []


def emit(sql):
    OUT.append(sql)


def q(text):
    if text is None:
        return "NULL"
    return "'" + str(text).replace("\\", "\\\\").replace("'", "''") + "'"


def ago(minutes):
    """A timestamp `minutes` before now (the seed is loaded "today", so data always looks recent)."""
    return f"(NOW() - INTERVAL {int(minutes)} MINUTE)"


def holder(name):
    plain = unicodedata.normalize("NFD", name.replace("đ", "d").replace("Đ", "D"))
    plain = "".join(c for c in plain if unicodedata.category(c) != "Mn")
    return " ".join(plain.split()).upper()


DAY = 24 * 60
ADMIN_ID = 88
UNI = {1: "hcmus.edu.vn", 2: "hcmut.edu.vn", 3: "uit.edu.vn", 4: "hcmiu.edu.vn", 5: "uel.edu.vn", 7: "ueh.edu.vn", 8: "hcmute.edu.vn"}

# ------------------------------------------------------------------ users
# id, full name, email local part, university, days since joining, role in the story
PEOPLE = [
    (1001, "Lê Minh Thư", "minhthu", 1, 120, "good"),
    (1002, "Phạm Gia Huy", "giahuy", 2, 110, "good"),
    (1003, "Võ Ngọc Hân", "ngochan", 7, 100, "good"),
    (1004, "Trần Đức Anh", "ducanh", 3, 95, "good"),
    (1005, "Nguyễn Thảo Vy", "thaovy", 5, 90, "good"),
    (1006, "Đặng Hoàng Nam", "hoangnam", 1, 85, "good"),
    (1007, "Huỳnh Bảo Ngọc", "baongoc", 4, 80, "good"),
    (1008, "Phan Quốc Khánh", "quockhanh", 8, 75, "good"),
    (1009, "Mai Phương Linh", "phuonglinh", 1, 70, "good"),
    (1010, "Đỗ Thành Long", "thanhlong", 2, 60, "bad_seller"),
    (1011, "Hồ Tuấn Kiệt", "tuankiet", 3, 58, "refunder"),
    (1012, "Ngô Quang Vinh", "quangvinh", 1, 21, "farm_seller"),
    (1013, "Ngô Quang Vũ", "quangvu", 1, 20, "farm_buyer"),
    (1014, "Trịnh Văn Tài", "vantai", 7, 18, "shared_bank"),
    (1015, "Bùi Đức Mạnh", "ducmanh", 2, 50, "extorter"),
    (1016, "Lâm Chí Thanh", "chithanh", 3, 45, "retaliator"),
    (1017, "Lý Thị Mai", "thimai", 5, 65, "harsh"),
    (1018, "Tạ Minh Khoa", "minhkhoa", 4, 3, "new_big"),
]
FIRST = ["An", "Bình", "Châu", "Dung", "Giang", "Hà", "Hải", "Hiếu", "Hòa", "Hưng", "Khang", "Khoa", "Lan", "Linh",
         "Lộc", "My", "Nhi", "Phúc", "Quân", "Quyên", "Sơn", "Tâm", "Thảo", "Trang", "Trí", "Tú", "Uyên", "Việt", "Yến", "Xuân"]
LAST = ["Nguyễn", "Trần", "Lê", "Phạm", "Hoàng", "Vũ", "Đặng", "Bùi", "Đỗ", "Hồ", "Dương", "Lưu", "Châu", "Tôn"]
MIDDLE = ["Thị", "Văn", "Minh", "Ngọc", "Gia", "Thanh", "Hoài", "Quốc", "Bảo", "Khánh"]
for i in range(1019, 1061):
    name = f"{random.choice(LAST)} {random.choice(MIDDLE)} {random.choice(FIRST)}"
    local = unicodedata.normalize("NFD", name.split()[-1].lower().replace("đ", "d"))
    local = "".join(c for c in local if unicodedata.category(c) != "Mn") + str(i - 1000)
    PEOPLE.append((i, name, local, random.choice(list(UNI)), random.randint(25, 150), "normal"))

SINHVIEN, SINHVIEN2 = 89, 92
emit("SET @pw = (SELECT password FROM users WHERE email = 'sinhvien@hcmus.edu.vn');")
for pid, name, local, uni, days, _ in PEOPLE:
    email = f"demo.{local}@{UNI[uni]}"
    phone = "09" + "".join(random.choice("0123456789") for _ in range(8))
    emit("INSERT INTO users (id, email, password, full_name, student_id, university, university_id, phone_number, "
         "is_verified, is_active, created_at) VALUES "
         f"({pid}, {q(email)}, @pw, {q(name)}, {q(str(random.randint(20, 24)) + str(random.randint(100000, 999999)))}, "
         f"(SELECT name FROM universities WHERE id = {uni}), {uni}, {q(phone)}, 1, 1, {ago(days * DAY)});")
    emit(f"INSERT INTO user_roles (user_id, role_id) VALUES ({pid}, 1);")

ROLE = {p[0]: p[5] for p in PEOPLE}
NAME = {p[0]: p[1] for p in PEOPLE}
NAME[SINHVIEN] = "Nguyễn Minh Anh"
NAME[SINHVIEN2] = "Trần Quốc Bảo"
NORMAL = [p[0] for p in PEOPLE if p[5] in ("good", "normal")] + [SINHVIEN, SINHVIEN2]
GOOD = [p[0] for p in PEOPLE if p[5] == "good"]

# ------------------------------------------------------------------ catalogue
CATALOG = {
    1: [("Giáo trình Giải tích 1 - Nguyễn Đình Trí", 45, 90), ("Sách Kinh tế vi mô (bản mới)", 60, 120),
        ("Bộ đề thi TOEIC ETS 2024", 80, 150), ("Giáo trình Cấu trúc dữ liệu & Giải thuật", 50, 100),
        ("Sách Vật lý đại cương A1", 40, 80), ("Từ điển Anh - Việt Oxford", 70, 140), ("Giáo trình Triết học Mác - Lênin", 30, 60),
        ("Sách Tư duy nhanh và chậm", 70, 130), ("Bộ giáo trình Kế toán tài chính", 90, 180), ("Sách Clean Code (tiếng Anh)", 150, 300)],
    2: [("Nồi cơm điện Sharp 1.8L", 200, 450), ("Quạt đứng Senko", 150, 300), ("Bàn học gấp gọn", 120, 250),
        ("Ấm siêu tốc Sunhouse", 80, 150), ("Đèn bàn LED chống cận", 90, 200), ("Kệ sách 4 tầng", 150, 300),
        ("Chăn ga gối đệm 1m2", 200, 400), ("Bếp hồng ngoại Philips", 350, 700), ("Tủ vải quần áo", 120, 220), ("Nồi chiên không dầu 4L", 600, 1200)],
    3: [("Laptop Dell Latitude 7490 i5", 4500, 7500), ("Chuột Logitech G102", 150, 300), ("Bàn phím cơ Akko 3068", 700, 1200),
        ("Tai nghe Sony WH-CH520", 600, 1000), ("Máy tính Casio fx-580VN X", 350, 550), ("Màn hình Dell 24 inch", 1800, 2800),
        ("Ổ cứng SSD 512GB", 600, 1000), ("Loa Bluetooth JBL Go 3", 450, 750), ("iPad Gen 9 64GB", 4500, 6500), ("Sạc dự phòng Anker 20000mAh", 400, 700)],
    4: [("Áo khoác đồng phục khoa", 80, 150), ("Giày Converse Classic size 40", 400, 800), ("Balo laptop Mikkor", 250, 450),
        ("Áo sơ mi trắng đi thực tập", 100, 200), ("Đồng hồ Casio MTP", 400, 700), ("Túi tote canvas", 50, 100),
        ("Váy dự tiệc tốt nghiệp", 250, 500), ("Kính râm Rayban (fake 1)", 100, 200), ("Giày Nike Air Force 1 size 42", 900, 1600), ("Mũ bảo hiểm 3/4", 150, 300)],
    5: [("Xe đạp Thống Nhất", 600, 1200), ("Xe đạp điện Giant", 4000, 7000), ("Khóa chống trộm xe máy", 100, 200),
        ("Mũ bảo hiểm Royal", 250, 450), ("Xe máy Honda Wave 2015", 8000, 12000), ("Bơm xe mini", 60, 120)],
    6: [("Đàn guitar acoustic Yamaha", 1200, 2200), ("Vợt cầu lông Yonex", 400, 900), ("Bộ màu vẽ Marie's", 80, 160),
        ("Thảm tập yoga", 100, 200), ("Bàn cờ vua gỗ", 120, 250), ("Ukulele soprano", 350, 600)],
}
CONDITIONS = ["NEW", "LIKE_NEW", "USED", "USED", "ACCEPTABLE"]
LOCATIONS = ["Cổng chính trường", "Thư viện trung tâm", "Ký túc xá khu A", "Ký túc xá khu B", "Căn-tin", "Nhà xe sinh viên", "Quận 5", "Thủ Đức"]
DESCS = ["Dùng kỹ, còn mới khoảng {p}%. Có thể kiểm tra trước khi nhận.", "Mua năm ngoái, ít dùng, bán lại vì ra trường.",
         "Còn tốt, có vài vết xước nhỏ như hình. Ưu tiên giao dịch trong trường.", "Hàng chính hãng, còn hộp và hóa đơn.",
         "Dư dùng nên pass lại cho bạn cần. Giá có thương lượng nhẹ.", "Đã vệ sinh sạch sẽ, hoạt động bình thường."]

item_id = 10000
ITEMS = {}  # id -> (owner, category, title, price, created minutes ago)


def new_item(owner, status="AVAILABLE", item_type="SALE", category=None, price=None, title=None, age=None, desc=None, shipping=None):
    global item_id
    item_id += 1
    category = category or random.choice(list(CATALOG))
    t, lo, hi = random.choice(CATALOG[category])
    title = title or t
    if item_type == "SALE":
        price = price if price is not None else random.randint(lo, hi) * 1000
    else:
        price = 0
    age = age if age is not None else random.randint(2, 70) * DAY
    shipping = shipping if shipping is not None else random.random() < 0.35
    description = desc or random.choice(DESCS).format(p=random.choice([80, 85, 90, 95]))
    emit("INSERT INTO items (id, user_id, category_id, title, description, item_type, price, condition_type, location, "
         "shipping_available, prepaid_only, bumped_at, view_count, status, created_at) VALUES "
         f"({item_id}, {owner}, {category}, {q(title)}, {q(description)}, '{item_type}', {price}, '{random.choice(CONDITIONS)}', "
         f"{q(random.choice(LOCATIONS))}, {1 if shipping else 0}, 0, {ago(age)}, {random.randint(5, 400)}, '{status}', {ago(age)});")
    ITEMS[item_id] = (owner, category, title, price, age)
    return item_id


# ------------------------------------------------------------------ deals, payments, reviews
deal_id, pay_id, review_id, msg_id, conv_id = 20000, 30000, 60000, 70000, 80000
DEALS = {}  # id -> dict
REVIEWED = []
PAYOUT_USERS = set()


def deal(seller, buyer, status, start_ago, *, paid=False, pay_status=None, shipping=False, confirmed=True, quick=False,
         item_type="SALE", category=None, price=None, title=None, objected=False, item_status=None, desc=None):
    """One deal on a fresh listing. start_ago: minutes ago the request was made."""
    global deal_id, pay_id
    if item_status is None:
        item_status = {"COMPLETED": "COMPLETED", "ACCEPTED": "IN_TRANSACTION", "PENDING": "AVAILABLE",
                       "REJECTED": "AVAILABLE", "CANCELLED": "AVAILABLE"}[status]
    iid = new_item(seller, item_status, item_type, category, price, title, start_ago + random.randint(1, 5) * DAY, desc,
                   shipping or None)
    amount = ITEMS[iid][3]
    deal_id += 1
    did = deal_id
    accepted = start_ago - random.randint(30, 600) if status in ("ACCEPTED", "COMPLETED", "CANCELLED") else None
    if quick:
        accepted = start_ago - 2
    paid_at = (accepted - (3 if quick else random.randint(10, 240))) if paid and accepted else None
    delivered = None
    completed = None
    if status == "COMPLETED":
        if quick:
            delivered, completed = paid_at - 4, paid_at - 6
        else:
            base = paid_at if paid_at else accepted
            delivered = base - random.randint(DAY // 2, 3 * DAY) if base > 3 * DAY else max(base - 60, 1)
            completed = delivered - random.randint(10, DAY) if confirmed else delivered - 3 * DAY
            completed = max(completed, 0)
            delivered = max(delivered, completed + 1)
    elif status == "ACCEPTED" and paid:
        delivered = None
    shipped = (paid_at - 120) if shipping and paid_at and status == "COMPLETED" else None
    msg = random.choice(["Mình lấy món này nhé!", "Bạn còn món này không ạ?", "Cho mình hẹn chiều nay được không?",
                         "Mình muốn mua, bớt chút được không bạn?", "Ship giúp mình về KTX được không?"])
    emit("INSERT INTO exchange_requests (id, item_id, requester_id, message, agreed_price, delivery_method, shipping_address, "
         "paid_at, shipped_at, shipping_carrier, tracking_code, status, accepted_at, pay_by, delivered_at, receiver_objected, "
         "receiver_confirmed, completed_at, created_at) VALUES "
         f"({did}, {iid}, {buyer}, {q(msg)}, {amount if accepted else 'NULL'}, '{'SHIPPING' if shipping else 'MEETUP'}', "
         f"{q('KTX khu B, ĐHQG-HCM, Dĩ An, Bình Dương') if shipping else 'NULL'}, "
         f"{ago(paid_at) if paid_at else 'NULL'}, {ago(shipped) if shipped else 'NULL'}, {q('GHN') if shipped else 'NULL'}, "
         f"{q('GHN' + str(random.randint(10**8, 10**9))) if shipped else 'NULL'}, '{status}', {ago(accepted) if accepted else 'NULL'}, "
         f"{ago(accepted - 1440) if paid and accepted else 'NULL'}, {ago(delivered) if delivered else 'NULL'}, {1 if objected else 0}, "
         f"{1 if status == 'COMPLETED' and confirmed else 0}, {ago(completed) if completed is not None else 'NULL'}, {ago(start_ago)});")
    DEALS[did] = dict(seller=seller, buyer=buyer, status=status, item=iid, amount=amount, paid_at=paid_at, completed=completed,
                      start=start_ago, paid=paid, confirmed=confirmed and status == "COMPLETED")
    if paid:
        pay_id += 1
        ps = pay_status or ("RELEASE_PENDING" if status == "COMPLETED" else "PAID")
        payment(pay_id, did, ps)
    return did


def payment(pid, did, status, refund_amount=None):
    d = DEALS[did]
    created = (d["paid_at"] or d["start"]) + 5
    fields = dict(paid_at="NULL", paid_amount="NULL", payout_reference="NULL", payout_account="NULL", payout_by="NULL",
                  payout_at="NULL", refund_reference="NULL", refunded_at="NULL", closed_at="NULL", gateway_reference="NULL")
    if status not in ("PENDING", "FAILED", "EXPIRED"):
        fields["paid_at"] = ago(d["paid_at"] or d["start"])
        fields["paid_amount"] = str(d["amount"])
        fields["gateway_reference"] = q("FT" + str(random.randint(10**10, 10**11)))
    if status == "SETTLED":
        at = max((d["completed"] or 0) - random.randint(60, 2 * DAY), 1)
        fields.update(payout_reference=q("CK" + str(random.randint(10**7, 10**8))), payout_account=q(f"Vietcombank 10{random.randint(10**8, 10**9)} {holder(NAME[d['seller']])}"),
                      payout_by=str(ADMIN_ID), payout_at=ago(at), closed_at=ago(at))
    if status == "REFUNDED":
        at = max(d["start"] - random.randint(DAY, 3 * DAY), 1)
        fields.update(refund_reference=q("HT" + str(random.randint(10**7, 10**8))), refunded_at=ago(at), closed_at=ago(at),
                      payout_by=str(ADMIN_ID))
    if status in ("RELEASE_PENDING",):
        PAYOUT_USERS.add(d["seller"])
    if status in ("REFUND_PENDING",):
        PAYOUT_USERS.add(d["buyer"])
    note = {"REFUND_PENDING": q("Giao dịch bị hủy, hoàn tiền cho người mua"), "REFUNDED": q("Hoàn tiền sau khiếu nại")}.get(status, "NULL")
    emit("INSERT INTO payments (id, exchange_request_id, payer_id, payee_id, amount, provider, status, txn_ref, expires_at, "
         "paid_at, paid_amount, refund_amount, gateway_reference, note, payout_reference, payout_account, payout_by, payout_at, "
         "refund_reference, refunded_at, closed_at, created_at) VALUES "
         f"({pid}, {did}, {d['buyer']}, {d['seller']}, {d['amount']}, 'MOCK', '{status}', 'DEMO{pid}', {ago(created - 15)}, "
         f"{fields['paid_at']}, {fields['paid_amount']}, {refund_amount if refund_amount else 'NULL'}, {fields['gateway_reference']}, {note}, "
         f"{fields['payout_reference']}, {fields['payout_account']}, {fields['payout_by']}, {fields['payout_at']}, "
         f"{fields['refund_reference']}, {fields['refunded_at']}, {fields['closed_at']}, {ago(created)});")


GOOD_COMMENTS = ["Bạn bán rất nhiệt tình, đồ đúng mô tả.", "Giao dịch nhanh gọn, đúng hẹn. Recommend!", "Đồ còn mới hơn mình nghĩ, cảm ơn bạn.",
                 "Thân thiện, hỗ trợ ship tận KTX.", "Ổn áp, sẽ ủng hộ tiếp.", "Đóng gói cẩn thận, giao đúng giờ.", None, None]
BUYER_COMMENTS = ["Bạn mua thanh toán nhanh, dễ thương.", "Đúng hẹn, giao dịch vui vẻ.", None]


def review(did, reviewer, reviewee, rating, comment=None, reason=None, minutes_after=60, **flags):
    global review_id
    d = DEALS[did]
    kind = "VIA_CAMPUSFLOW" if d["paid"] and d["confirmed"] else ("IN_PERSON" if d["confirmed"] else "UNCONFIRMED")
    created = max((d["completed"] or d["start"]) - minutes_after, 0)
    review_id += 1
    cols = dict(edit_count=0, edited_at="NULL", resolved_at="NULL", under_review=0, weight_reduced=0,
                suspected_retaliation=0, contradicts_deal=0, reply="NULL", replied_at="NULL")
    cols.update(flags)
    emit("INSERT INTO reviews (id, exchange_request_id, reviewer_id, reviewee_id, rating, comment, deal_kind, low_rating_reason, "
         "reply, replied_at, edit_count, edited_at, resolved_at, under_review, weight_reduced, suspected_retaliation, "
         "contradicts_deal, created_at) VALUES "
         f"({review_id}, {did}, {reviewer}, {reviewee}, {rating}, {q(comment)}, '{kind}', {q(reason)}, {cols['reply']}, "
         f"{cols['replied_at']}, {cols['edit_count']}, {cols['edited_at']}, {cols['resolved_at']}, {cols['under_review']}, "
         f"{cols['weight_reduced']}, {cols['suspected_retaliation']}, {cols['contradicts_deal']}, {ago(created)});")
    REVIEWED.append(reviewee)
    return review_id, created


# Ordinary completed deals in person (most of the marketplace)
for _ in range(95):
    seller, buyer = random.sample(NORMAL, 2)
    did = deal(seller, buyer, "COMPLETED", random.randint(3, 55) * DAY, item_type=random.choice(["SALE"] * 5 + ["GIVEAWAY"]),
               confirmed=random.random() < 0.85)
    if random.random() < 0.75:
        review(did, buyer, seller, random.choice([5, 5, 5, 4, 4, 3]), random.choice(GOOD_COMMENTS))
    if random.random() < 0.35:
        review(did, seller, buyer, random.choice([5, 5, 4]), random.choice(BUYER_COMMENTS), minutes_after=120)

# Paid through CampusFlow and already paid out
for _ in range(55):
    seller, buyer = random.sample(NORMAL, 2)
    did = deal(seller, buyer, "COMPLETED", random.randint(6, 58) * DAY, paid=True, pay_status="SETTLED", shipping=random.random() < 0.4)
    if random.random() < 0.8:
        review(did, buyer, seller, random.choice([5, 5, 5, 4]), random.choice(GOOD_COMMENTS))

# Paid, completed recently: a few still wait for the admin to pay the seller (payout queue), the rest were paid
waiting_payouts = 0
for _ in range(16):
    seller, buyer = random.choice(GOOD + [SINHVIEN]), random.choice(NORMAL)
    if seller == buyer:
        continue
    waiting_payouts += 1
    did = deal(seller, buyer, "COMPLETED", random.randint(1, 4) * DAY, paid=True,
               pay_status="RELEASE_PENDING" if waiting_payouts <= 3 else "SETTLED")
    if random.random() < 0.5:
        review(did, buyer, seller, random.choice([5, 4]), random.choice(GOOD_COMMENTS), minutes_after=20)

# Paid and in progress (money held)
for _ in range(12):
    seller, buyer = random.sample(NORMAL, 2)
    deal(seller, buyer, "ACCEPTED", random.randint(1, 3) * DAY, paid=True, pay_status="PAID", shipping=random.random() < 0.5)

# Cancelled after payment: refund waiting / refunded
REFUND_PENDING_DEALS = []
for i in range(6):
    seller, buyer = random.sample(NORMAL, 2)
    did = deal(seller, buyer, "CANCELLED", random.randint(1, 4) * DAY, paid=True, pay_status="REFUND_PENDING" if i < 4 else "REFUNDED")
    if i < 4:
        REFUND_PENDING_DEALS.append(did)
for i in range(8):
    seller, buyer = random.sample(NORMAL, 2)
    deal(seller, buyer, "CANCELLED", random.randint(10, 50) * DAY, paid=True, pay_status="REFUNDED")

# Payment links never paid
for i in range(7):
    seller, buyer = random.sample(NORMAL, 2)
    did = deal(seller, buyer, "CANCELLED", random.randint(2, 40) * DAY)
    DEALS[did]["paid"] = False
    pay_id += 1
    payment(pay_id, did, random.choice(["EXPIRED", "EXPIRED", "FAILED"]))

# Open requests, rejections, cancellations
for _ in range(18):
    seller, buyer = random.sample(NORMAL, 2)
    deal(seller, buyer, "PENDING", random.randint(60, 4 * DAY))
for _ in range(8):
    seller, buyer = random.sample(NORMAL, 2)
    deal(seller, buyer, "REJECTED", random.randint(3, 40) * DAY)
for _ in range(10):
    seller, buyer = random.sample(NORMAL, 2)
    deal(seller, buyer, "ACCEPTED", random.randint(1, 6) * DAY)

# Plain listings nobody asked for yet
for _ in range(70):
    new_item(random.choice(NORMAL + [1010, 1015, 1016, 1017]), item_type=random.choice(["SALE"] * 6 + ["GIVEAWAY", "EXCHANGE"]))

# ------------------------------------------------------------------ the stories
STORY = {}

# 1) A seller with a pattern of "not as described": refunds, lost complaints, problem reports
BAD = 1010
bad_deals = []
for i in range(9):
    buyer = random.choice(NORMAL)
    paid = i < 7
    ps = ["REFUNDED", "REFUNDED", "REFUNDED", "SETTLED", "SETTLED", "RELEASE_PENDING", "RELEASE_PENDING"][i] if paid else None
    did = deal(BAD, buyer, "COMPLETED", random.randint(2, 50) * DAY, paid=paid, pay_status=ps, category=3,
               confirmed=(i % 3 != 0))
    bad_deals.append(did)
STORY["bad_deals"] = bad_deals
for did in bad_deals[:6]:
    d = DEALS[did]
    review(did, d["buyer"], BAD, random.choice([1, 2, 2]),
           random.choice(["Máy bị lỗi pin, mô tả ghi còn 90% nhưng thực tế chai nặng, sạc 1 tiếng hết.",
                          "Màn hình có điểm chết mà người bán không nói trước, nhắn thì trả lời qua loa.",
                          "Hàng không giống hình, nút bấm bị liệt. Người bán không chịu đổi."]),
           random.choice(["NOT_AS_DESCRIBED", "DAMAGED_OR_FAKE"]))

# 2) A buyer who asks for refunds again and again (mostly rejected)
KIET = 1011
kiet_deals = []
for i in range(6):
    seller = random.choice(GOOD)
    did = deal(seller, KIET, "COMPLETED", random.randint(3, 45) * DAY, paid=True,
               pay_status=["SETTLED", "SETTLED", "SETTLED", "REFUNDED", "RELEASE_PENDING", "SETTLED"][i])
    kiet_deals.append(did)
STORY["kiet_deals"] = kiet_deals

# 3) Reputation farming: two related accounts trade with each other, paid and completed within minutes
farm = []
for i in range(6):
    did = deal(1012, 1013, "COMPLETED", random.randint(1, 15) * DAY, paid=True,
               pay_status="RELEASE_PENDING" if i < 3 else "SETTLED", quick=True, category=3, price=random.choice([1500, 2000, 2500]) * 1000)
    farm.append(did)
    review(did, 1013, 1012, 5, random.choice(["Uy tín!!!", "Shop uy tín, 10 điểm", "Tuyệt vời"]), minutes_after=2)
did = deal(1014, 1013, "COMPLETED", 2 * DAY, paid=True, pay_status="RELEASE_PENDING", quick=True, category=3, price=3000000)
farm.append(did)
STORY["farm"] = farm

# 4) New account selling an expensive laptop: large payout waiting
big = deal(1018, random.choice(GOOD), "COMPLETED", 2 * DAY, paid=True, pay_status="RELEASE_PENDING", category=3,
           price=12500000, title="MacBook Pro M2 14 inch 16GB/512GB", confirmed=False)
STORY["big"] = big

# 5) Extortion: a 1-star review and "pay me and I change it"
ext = deal(1001, 1015, "COMPLETED", 6 * DAY, paid=True, pay_status="SETTLED", category=1)
ext_review, ext_created = review(ext, 1015, 1001, 1, "Sách bị ố vàng, thiếu mấy trang cuối, không giống mô tả chút nào.",
                                 "NOT_AS_DESCRIBED", under_review=1, contradicts_deal=1,
                                 reply=q("Sách mình đã chụp đủ từng trang trước khi giao, bạn kiểm tra và xác nhận đã nhận rồi mới đánh giá."),
                                 replied_at=ago(6 * DAY - 300))
STORY["ext_review"] = ext_review

# 6) Retaliation: the seller rates a no-show buyer, the buyer answers with 1 star minutes later
ret = deal(1002, 1016, "COMPLETED", 9 * DAY, category=3, confirmed=False)
r1, _ = review(ret, 1002, 1016, 2, "Hẹn 3 lần đều đến trễ hơn 1 tiếng, không báo trước.", "NO_SHOW", minutes_after=60)
r2, _ = review(ret, 1016, 1002, 1, "Người bán thái độ, đồ cũ hơn mô tả.", "RUDE", minutes_after=40, suspected_retaliation=1)
STORY["retaliation"] = r2

# 7) A harsh reviewer
for i in range(6):
    seller = random.choice(GOOD)
    did = deal(seller, 1017, "COMPLETED", random.randint(5, 50) * DAY)
    review(did, 1017, seller, random.choice([1, 2, 2, 3]),
           random.choice(["Giao trễ 10 phút, không hài lòng.", "Đồ tạm được nhưng không thích thái độ.", "Không như kỳ vọng."]),
           random.choice(["UNRESPONSIVE", "RUDE", "OTHER"]))

# 8) Settled the right way: 2 stars, talked it over, compensated, raised to 5 and marked resolved
fixed = deal(1003, SINHVIEN2, "COMPLETED", 12 * DAY, paid=True, pay_status="SETTLED", category=4)
fixed_review, fixed_created = review(fixed, SINHVIEN2, 1003, 5, "Lúc đầu giày bị bong keo nhẹ, bạn bán đã gửi lại 100k để sửa. Rất có trách nhiệm!",
                                     None, edit_count=1, edited_at=ago(10 * DAY), resolved_at=ago(10 * DAY + 30))
STORY["fixed_review"] = fixed_review

# 9) The two demo accounts trade with each other too
for i in range(3):
    did = deal(SINHVIEN, SINHVIEN2, "COMPLETED", random.randint(4, 20) * DAY, paid=i < 2, pay_status="SETTLED" if i < 2 else None)
    review(did, SINHVIEN2, SINHVIEN, 5, random.choice(GOOD_COMMENTS))
sv_pending = deal(SINHVIEN, SINHVIEN2, "COMPLETED", 1 * DAY, paid=True, pay_status="RELEASE_PENDING", category=1)

# ------------------------------------------------------------------ review threads and edit history
emit(f"INSERT INTO review_edits (review_id, old_rating, new_rating, old_comment, edited_at) VALUES ({fixed_review}, 2, 5, "
     f"{q('Giày bị bong keo ở mũi, mô tả ghi như mới.')}, {ago(10 * DAY)});")
for sender, text, minutes in [
    (1001, "Chào bạn, sách mình chụp đủ 200 trang trước khi giao, bạn xem lại giúp mình được không?", 6 * DAY - 200),
    (1015, "Chuyển mình 200k thì mình sửa thành 5 sao, không thì để vậy.", 6 * DAY - 230),
    (1001, "Mình không chuyển tiền để đổi đánh giá. Mình sẽ nhờ ban quản trị xem.", 6 * DAY - 260),
    (1015, "Tùy bạn, đánh giá 1 sao để đó cho mọi người biết.", 6 * DAY - 280)]:
    emit(f"INSERT INTO review_messages (review_id, sender_id, content, created_at) VALUES ({ext_review}, {sender}, {q(text)}, {ago(minutes)});")
for sender, text, minutes in [
    (1003, "Xin lỗi bạn, mình không để ý chỗ keo. Mình gửi lại 100k để bạn mang đi dán nhé?", 11 * DAY),
    (SINHVIEN2, "Ok bạn, mình nhận rồi. Mình sẽ sửa lại đánh giá.", 10 * DAY + 60)]:
    emit(f"INSERT INTO review_messages (review_id, sender_id, content, created_at) VALUES ({fixed_review}, {sender}, {q(text)}, {ago(minutes)});")

# ------------------------------------------------------------------ complaints (disputes)
dispute_id = 40000


def dispute(did, reason, text, status, seller_response=None, note=None, age=None):
    global dispute_id
    dispute_id += 1
    d = DEALS[did]
    created = age if age is not None else max((d["completed"] or 0) - random.randint(60, DAY), 1)
    resolved = max(created - random.randint(DAY // 2, 2 * DAY), 0) if status != "OPEN" else None
    responded = created - random.randint(60, 600) if seller_response else None
    emit("INSERT INTO disputes (id, exchange_request_id, reason, description, status, seller_response, seller_responded_at, "
         "resolution_note, resolved_by, resolved_at, created_at) VALUES "
         f"({dispute_id}, {did}, '{reason}', {q(text)}, '{status}', {q(seller_response)}, {ago(responded) if responded else 'NULL'}, "
         f"{q(note)}, {ADMIN_ID if resolved is not None else 'NULL'}, {ago(resolved) if resolved is not None else 'NULL'}, {ago(created)});")
    return dispute_id


for did in bad_deals[:3]:
    dispute(did, "NOT_AS_DESCRIBED", "Laptop mô tả pin 90% nhưng thực tế pin chai, sạc 1 tiếng hết. Có video kiểm tra pin.", "RESOLVED_FOR_BUYER",
            "Lúc giao pin vẫn ổn, chắc bạn dùng sai cách.", "Video của người mua cho thấy pin lỗi ngay khi nhận; hoàn tiền người mua.")
open_bad = dispute(bad_deals[5], "DAMAGED", "Màn hình có 3 điểm chết, người bán không nói trước.", "OPEN",
                   age=max((DEALS[bad_deals[5]]["completed"] or 0) - 30, 1))
open_bad2 = dispute(bad_deals[6], "NOT_AS_DESCRIBED", "Bàn phím liệt 2 phím, ảnh trong tin đăng không giống hàng nhận.", "OPEN",
                    "Mình test kỹ trước khi giao, có video.", age=max((DEALS[bad_deals[6]]["completed"] or 0) - 20, 1))
for did in kiet_deals[:3]:
    dispute(did, random.choice(["NOT_AS_DESCRIBED", "MISSING_PARTS"]), "Đồ không như mô tả, mình muốn hoàn tiền.", "RESOLVED_FOR_SELLER",
            "Người mua đã kiểm tra tại chỗ và xác nhận nhận hàng, có video giao nhận.", "Không có bằng chứng lỗi; người bán có video giao nhận.")
open_kiet = dispute(kiet_deals[4], "MISSING_PARTS", "Thiếu sạc và hộp như mô tả, yêu cầu hoàn tiền toàn bộ.", "OPEN",
                    "Tin đăng ghi rõ không kèm hộp, sạc đã đưa tận tay.", age=max((DEALS[kiet_deals[4]]["completed"] or 0) - 15, 1))
for _ in range(4):
    did = random.choice([k for k, v in DEALS.items() if v["status"] == "COMPLETED" and v["seller"] in GOOD and v["paid"]])
    dispute(did, random.choice(["DAMAGED", "OTHER"]), "Hàng có vết nứt nhỏ không thấy trong ảnh.", random.choice(["RESOLVED_FOR_SELLER", "RESOLVED_FOR_BUYER"]),
            "Vết nứt có sẵn và đã ghi trong mô tả.", "Đã xem ảnh hai bên.")

# ------------------------------------------------------------------ problem reports to staff (support tickets)
ticket_id, smsg_id = 50000, 50000


def ticket(user, did, category, text, status="OPEN", staff_reply=None, age=None):
    global ticket_id
    ticket_id += 1
    created = age if age is not None else max(DEALS[did]["start"] - random.randint(60, DAY), 1)
    emit("INSERT INTO support_tickets (id, user_id, subject, status, opened_by_staff, related_exchange_id, category, "
         "last_message_at, closed_at, created_at) VALUES "
         f"({ticket_id}, {user}, {q('Báo vấn đề giao dịch #' + str(did))}, '{status}', 0, {did}, '{category}', {ago(created - 5)}, "
         f"{ago(created - DAY) if status == 'CLOSED' else 'NULL'}, {ago(created)});")
    emit(f"INSERT INTO support_messages (ticket_id, sender_id, from_staff, content, created_at) VALUES ({ticket_id}, {user}, 0, {q(text)}, {ago(created)});")
    if staff_reply:
        emit(f"INSERT INTO support_messages (ticket_id, sender_id, from_staff, content, created_at) VALUES ({ticket_id}, {ADMIN_ID}, 1, {q(staff_reply)}, {ago(created - 30)});")


ticket(DEALS[bad_deals[5]]["buyer"], bad_deals[5], "NOT_AS_DESCRIBED", "Màn hình laptop có điểm chết, người bán không trả lời tin nhắn.",
       age=max((DEALS[bad_deals[5]]["completed"] or 0) - 10, 1))
for did in REFUND_PENDING_DEALS[:3]:
    d = DEALS[did]
    ticket(d["buyer"], did, "WANT_REFUND", "Người bán hủy sau khi mình đã chuyển tiền, mình cần hoàn tiền.",
           staff_reply="Ban quản trị đã ghi nhận, tiền sẽ được hoàn trong 1-2 ngày làm việc.")
for did in random.sample([k for k, v in DEALS.items() if v["status"] == "ACCEPTED" and v["paid"]], 3):
    d = DEALS[did]
    ticket(d["buyer"], did, random.choice(["NO_SHOW", "NOT_RECEIVED"]), "Đã thanh toán 3 ngày mà người bán chưa giao, nhắn không trả lời.")
ticket(DEALS[kiet_deals[4]]["buyer"], kiet_deals[4], "WANT_REFUND", "Mình muốn hủy và nhận lại tiền vì đồ thiếu phụ kiện.",
       age=max((DEALS[kiet_deals[4]]["completed"] or 0) - 10, 1))
for _ in range(5):
    did = random.choice([k for k, v in DEALS.items() if v["status"] == "COMPLETED"])
    ticket(DEALS[did]["buyer"], did, random.choice(["OTHER", "WRONG_ITEM", "NO_SHOW"]), "Người bán đến trễ nhưng cuối cùng đã giao.", status="CLOSED",
           staff_reply="Cảm ơn bạn đã báo, ban quản trị đã nhắc nhở người bán.")

# ------------------------------------------------------------------ payout accounts (incl. a shared account number)
BANKS = ["Vietcombank", "Techcombank", "MB Bank", "ACB", "VPBank", "TPBank", "BIDV"]
for uid in sorted(PAYOUT_USERS | {1012, 1013, 1014}):
    if uid in (SINHVIEN, SINHVIEN2) or uid not in NAME:
        continue
    if uid not in (1012, 1014, 1018) and random.random() < 0.12:
        continue  # some people have not added an account yet
    number = "1903" + str(uid * 7919)[:8]
    changed_days = random.randint(5, 60)
    if uid in (1012, 1014):
        number = "0071000888999"  # the same account receives money for two "different" sellers
    if uid == 1014:
        changed_days = 2
    if uid == 1018:
        changed_days = 3
    emit(f"INSERT INTO payout_accounts (user_id, bank_name, account_number, account_holder, updated_at) VALUES "
         f"({uid}, {q(random.choice(BANKS))}, {q(number)}, {q(holder(NAME[uid]))}, {ago(changed_days * DAY)});")

# ------------------------------------------------------------------ strikes, reports
for uid, kind, note, days in [
    (1010, "STAFF_CONFIRMED", "Khiếu nại #40001 xác nhận hàng không đúng mô tả", 30),
    (1010, "SELLER_CANCELLED_AFTER_ACCEPT", None, 12),
    (1010, "WARNING", "Cảnh cáo: mô tả sai tình trạng pin nhiều lần", 8),
    (1011, "STAFF_CONFIRMED", "Khiếu nại sai sự thật lần 2", 20),
    (1011, "BUYER_CANCELLED_AFTER_ACCEPT", None, 6),
    (1016, "BUYER_CANCELLED_AFTER_ACCEPT", None, 9),
    (1016, "PAYMENT_OVERDUE", None, 4)]:
    emit(f"INSERT INTO deal_strikes (user_id, kind, counts, note, created_by, created_at) VALUES ({uid}, '{kind}', "
         f"{0 if kind == 'WARNING' else 1}, {q(note)}, {ADMIN_ID if kind in ('STAFF_CONFIRMED', 'WARNING') else 'NULL'}, {ago(days * DAY)});")

report_rows = [
    # reporter, type, item, review, target user, reason, details, minutes ago
    (1001, "REVIEW", None, ext_review, 1015, "REVIEW_EXTORTION", "Người mua đòi 200k để sửa đánh giá 1 sao thành 5 sao.", 6 * DAY - 300),
    (1002, "REVIEW", None, STORY["retaliation"], 1016, "FALSE_REVIEW", "Bạn này đánh giá 1 sao ngay sau khi mình phản ánh việc trễ hẹn.", 9 * DAY - 120),
    (random.choice(NORMAL), "USER", None, None, 1010, "SCAM", "Bán laptop lỗi pin cho nhiều người, mình thấy 3 đánh giá giống nhau.", 3 * DAY),
    (random.choice(NORMAL), "USER", None, None, 1012, "OTHER", "Shop này toàn đánh giá 5 sao từ 1 người, nghi tự mua bán.", 1 * DAY),
    (random.choice(NORMAL), "USER", None, None, 1011, "HARASSMENT", "Bạn này nhắn tin dọa đánh giá xấu nếu không giảm giá.", 2 * DAY),
]
for reporter, ttype, item, rev, target, reason, details, minutes in report_rows:
    emit("INSERT INTO reports (reporter_id, automatic, target_type, target_item_id, target_review_id, target_user_id, reason, "
         f"details, status, created_at) VALUES ({reporter}, 0, '{ttype}', {item or 'NULL'}, {rev or 'NULL'}, {target}, '{reason}', "
         f"{q(details)}, 'OPEN', {ago(minutes)});")
emit("UPDATE reviews SET under_review = 1 WHERE id IN (%d, %d);" % (ext_review, STORY["retaliation"]))
suspicious_item = new_item(1015, title="iPhone 14 Pro Max giá sốc 3 triệu", category=3, price=3000000, age=2 * DAY,
                           desc="Máy zin 99%, giá rẻ vì cần tiền gấp. Chuyển khoản trước qua Zalo để giữ máy, không giao dịch qua app.")
emit("INSERT INTO reports (reporter_id, automatic, target_type, target_item_id, target_user_id, reason, details, status, created_at) "
     f"VALUES ({random.choice(NORMAL)}, 0, 'ITEM', {suspicious_item}, 1015, 'SCAM', 'Giá quá rẻ, yêu cầu chuyển khoản ngoài app.', 'OPEN', {ago(DAY)});")
emit("INSERT INTO reports (reporter_id, automatic, target_type, target_item_id, target_user_id, reason, details, status, created_at) "
     f"VALUES (NULL, 1, 'ITEM', {suspicious_item}, 1015, 'SCAM', 'Từ khóa bị chặn: \"chuyển khoản trước\"', 'OPEN', {ago(2 * DAY)});")

# ------------------------------------------------------------------ chats, favorites, follows, wanted posts
for did in random.sample([k for k, v in DEALS.items() if v["status"] in ("COMPLETED", "ACCEPTED", "PENDING")], 45) + farm[:2]:
    d = DEALS[did]
    conv_id += 1
    lines = [(d["buyer"], "Chào bạn, món này còn không?"), (d["seller"], "Còn bạn ơi, bạn qua lấy lúc nào?"),
             (d["buyer"], "Chiều nay 5h ở cổng chính được không?"), (d["seller"], "Ok bạn, hẹn gặp nhé.")]
    if did in farm:
        lines = [(d["buyer"], "ok"), (d["seller"], "ok")]
    start = d["start"] + 30
    emit("INSERT INTO conversations (id, item_id, buyer_id, seller_id, last_message_at, last_message_preview, created_at) VALUES "
         f"({conv_id}, {d['item']}, {d['buyer']}, {d['seller']}, {ago(start - len(lines) * 3)}, {q(lines[-1][1])}, {ago(start)});")
    for n, (sender, text) in enumerate(lines):
        emit(f"INSERT INTO messages (conversation_id, sender_id, content, created_at) VALUES ({conv_id}, {sender}, {q(text)}, {ago(start - n * 3)});")

available = [i for i, v in ITEMS.items()]
for uid in random.sample(NORMAL, 25):
    for iid in random.sample(available, 4):
        if ITEMS[iid][0] != uid:
            emit(f"INSERT IGNORE INTO item_favorites (user_id, item_id, created_at) VALUES ({uid}, {iid}, {ago(random.randint(1, 30) * DAY)});")
for uid in random.sample(NORMAL, 30):
    for target in random.sample(GOOD, 2):
        if target != uid:
            emit(f"INSERT IGNORE INTO user_follows (follower_id, followed_id, created_at) VALUES ({uid}, {target}, {ago(random.randint(1, 40) * DAY)});")
for uid, title, kw, cat, price in [
    (1019, "Cần tìm giáo trình Xác suất thống kê", "xác suất, thống kê", 1, 80000), (1020, "Tìm mua xe đạp cũ đi học", "xe đạp", 5, 1000000),
    (1021, "Cần laptop cũ để code", "laptop, thinkpad, dell", 3, 6000000), (SINHVIEN2, "Tìm nồi cơm điện nhỏ", "nồi cơm điện", 2, 300000),
    (1022, "Tìm máy tính Casio 580", "casio, 580", 3, 450000), (1023, "Cần bàn học gấp", "bàn học", 2, 250000)]:
    emit("INSERT INTO wanted_posts (user_id, category_id, title, keywords, max_price, same_university_only, status, expires_at, created_at) "
         f"VALUES ({uid}, {cat}, {q(title)}, {q(kw)}, {price}, 0, 'ACTIVE', (NOW() + INTERVAL 20 DAY), {ago(random.randint(1, 9) * DAY)});")

# ------------------------------------------------------------------ reputation (same formula as ReviewService)
emit("""UPDATE users u
LEFT JOIN (
    SELECT r.reviewee_id,
           COUNT(*) AS n,
           SUM(CASE r.deal_kind WHEN 'VIA_CAMPUSFLOW' THEN 1.0 WHEN 'IN_PERSON' THEN 0.5 ELSE 0.25 END
               * CASE WHEN r.weight_reduced THEN 0.25 ELSE 1 END) AS w,
           SUM(r.rating * CASE r.deal_kind WHEN 'VIA_CAMPUSFLOW' THEN 1.0 WHEN 'IN_PERSON' THEN 0.5 ELSE 0.25 END
               * CASE WHEN r.weight_reduced THEN 0.25 ELSE 1 END) AS wr
    FROM reviews r WHERE r.hidden = 0 GROUP BY r.reviewee_id
) s ON s.reviewee_id = u.id
SET u.review_count = COALESCE(s.n, 0),
    u.reputation_score = CASE WHEN s.n IS NULL THEN NULL ELSE ROUND((2 * 4.0 + s.wr) / (2 + s.w), 2) END
WHERE u.id >= 1000 OR u.id IN (89, 92);""")
emit("DELETE FROM ai_insights;")

print("-- Generated by scripts/demo/generate_demo.py; load with scripts/demo/load_demo.sh")
print("SET NAMES utf8mb4;")
print("START TRANSACTION;")
for line in OUT:
    print(line)
print("COMMIT;")
print(f"-- users {len(PEOPLE)}, items {len(ITEMS)}, deals {len(DEALS)}, payments {pay_id - 30000}, reviews {review_id - 60000}, "
      f"disputes {dispute_id - 40000}, problem reports {ticket_id - 50000}, chats {conv_id - 80000}")
