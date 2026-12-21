"""Demo listing catalogue built around the 112 sample photos (sources: uploads/items/campusflow-kaggle/SOURCES.md
on branch codex/campusflow-sample-uploads).

Each entry is (title, lowest price, highest price in thousand VND, photo). The title describes what the photo shows,
so a demo listing and its picture always match. Photos are not committed: prepare_photos.py extracts them from the
branch into uploads/ (git-ignored) and gives every listing its own file, because deleting a listing's photo deletes
the file on disk.
"""
import os
import shutil
from pathlib import Path

PHOTO_REF = "origin/codex/campusflow-sample-uploads"
PHOTO_DIR_IN_REF = "uploads/items/campusflow-kaggle"
MASTERS = "items/demo-photos"   # relative to the storage root: resized masters, two variants per photo
PER_ITEM = "items/demo"         # one hard link (or copy) per listing: <item id>.jpg and <item id>-thumb.jpg
FULL_SIZE, THUMB_SIZE = 1600, 400  # same sizes as ItemImageService

FOLDERS = {1: "sach-giao-trinh", 2: "phong-tro", 3: "thiet-bi-dien-tu", 4: "thoi-trang", 5: "phuong-tien-di-chuyen", 6: "khac"}

CATALOG = {
    1: [("Giáo trình Chủ nghĩa xã hội khoa học", 25, 50, "chu-nghia-xa-hoi-khoa-hoc"),
        ("Sách Dẫn luận về Tâm lý học", 40, 80, "dan-luan-tam-ly-hoc"),
        ("Sách Phương pháp đầu tư tài chính cá nhân", 60, 110, "dau-tu-tai-chinh"),
        ("Sách Google Sheets ứng dụng văn phòng", 60, 110, "google-sheets"),
        ("Hackers IELTS Reading", 90, 160, "hackers-ielts-reading"),
        ("Hackers IELTS Speaking", 90, 160, "hackers-ielts-speaking"),
        ("Hackers TOEIC Start Listening", 80, 150, "hackers-toeic-listening"),
        ("Hackers TOEIC Vocabulary", 80, 150, "hackers-toeic-vocabulary"),
        ("Giáo trình Hán ngữ tập 1", 50, 100, "han-ngu-1"),
        ("Giáo trình Hán ngữ tập 2", 50, 100, "han-ngu-2"),
        ("Sách Hành trình gọi vốn", 60, 120, "hanh-trinh-goi-von"),
        ("Sách Phân tích tâm lý hành vi khách hàng", 50, 100, "hanh-vi-khach-hang"),
        ("Giáo trình Kinh tế chính trị Mác - Lênin", 25, 50, "kinh-te-chinh-tri"),
        ("Giáo trình Kỹ thuật lập trình C căn bản và nâng cao", 50, 100, "ky-thuat-lap-trinh-c-co-ban"),
        ("Giáo trình Kỹ thuật lập trình C (bản mới)", 50, 100, "ky-thuat-lap-trinh-c"),
        ("Giáo trình C++ và lập trình hướng đối tượng", 50, 100, "lap-trinh-huong-doi-tuong-cpp"),
        ("Giáo trình Lịch sử Đảng Cộng sản Việt Nam", 25, 50, "lich-su-dang"),
        ("Sách Marketing B2B sáng tạo", 70, 130, "marketing-b2b"),
        ("Sách Marketing Plan - 9 bước xây dựng chiến lược", 60, 120, "marketing-plan"),
        ("Sách Những nguyên tắc sống còn trong lập trình", 80, 150, "nguyen-tac-lap-trinh"),
        ("Sách PowerPoint ứng dụng văn phòng", 60, 110, "powerpoint"),
        ("Sách Quản trị công ty thực chiến", 70, 130, "quan-tri-cong-ty"),
        ("Sách Phương pháp quản trị mục tiêu", 60, 120, "quan-tri-muc-tieu"),
        ("Sách Quản trị nhân sự đúng ngay từ đầu", 60, 120, "quan-tri-nhan-su"),
        ("Sách Nghệ thuật quản lý tài chính cá nhân", 50, 100, "tai-chinh-ca-nhan"),
        ("Sách Tâm lý học về tiền", 70, 130, "tam-ly-hoc-ve-tien"),
        ("Sách Tiếp thị 5.0 - Philip Kotler", 80, 150, "tiep-thi-5-0"),
        ("Giáo trình Triết học Mác - Lênin", 25, 50, "triet-hoc-mac-lenin"),
        ("Sách Tư duy rành mạch", 60, 110, "tu-duy-ranh-mach"),
        ("Sách Tư duy như một nhà khoa học tên lửa", 80, 140, "tu-duy-ten-lua"),
        ("Sách Tư duy làm việc của Toyota", 50, 100, "tu-duy-toyota"),
        ("Sách Tự học tiếng Đức qua hình", 60, 120, "tu-hoc-tieng-duc"),
        ("Giáo trình Tư tưởng Hồ Chí Minh", 25, 50, "tu-tuong-ho-chi-minh"),
        ("Sách 2000 từ vựng tiếng Hàn thiết yếu", 50, 100, "tu-vung-tieng-han"),
        ("Sách 5.500 từ vựng tiếng Nhật thông dụng", 60, 120, "tu-vung-tieng-nhat"),
        ("Sách Viết luận văn khoa học bằng tiếng Anh", 60, 120, "viet-luan-van-khoa-hoc")],
    2: [("Ấm siêu tốc thủy tinh 1.7L có đèn LED", 120, 250, "am-sieu-toc"),
        ("Bàn học chân sắt mặt gỗ 1m2", 200, 450, "ban-hoc-chan-sat"),
        ("Bàn học gỗ có hộc kéo", 600, 1200, "ban-hoc-ngan-keo"),
        ("Đèn bàn chụp vải trang trí", 120, 250, "den-ban"),
        ("Ghế gaming ngả lưng có gối tựa", 900, 1800, "ghe-gaming"),
        ("Ghế xoay lưng lưới văn phòng", 450, 900, "ghe-luoi-den"),
        ("Ghế xoay bọc nỉ màu xám", 500, 1000, "ghe-xoay-xam"),
        ("Giá treo quần áo inox có bánh xe", 150, 350, "gia-treo-quan-ao"),
        ("Kệ sách gỗ 5 tầng dựa tường", 250, 500, "ke-sach"),
        ("Nồi cơm điện tử đa năng 1.8L", 450, 900, "noi-com-dien-tu"),
        ("Nồi cơm điện 1L cho phòng trọ", 150, 300, "noi-com-dien"),
        ("Quạt bàn 3 tốc độ màu trắng", 100, 220, "quat-ban"),
        ("Tủ quần áo gỗ 2 cánh có ngăn kéo", 900, 1800, "tu-hai-canh"),
        ("Tủ lạnh mini 50L cho phòng trọ", 1200, 2200, "tu-lanh-mini"),
        ("Tủ gỗ 4 ngăn để đồ", 400, 800, "tu-ngan-keo"),
        ("Tủ vải khung sắt đựng quần áo", 120, 250, "tu-vai")],
    3: [("Bàn phím USB có dây, gõ êm", 80, 150, "ban-phim-usb"),
        ("Bút cảm ứng 2 đầu cho máy tính bảng", 40, 90, "but-cam-ung"),
        ("Chuột không dây công thái học màu đen", 120, 220, "chuot-khong-day-den"),
        ("Chuột không dây màu đỏ", 80, 150, "chuot-khong-day-do"),
        ("Giá đỡ laptop lưới thép tản nhiệt", 90, 180, "gia-do-laptop"),
        ("Hub chia 4 cổng USB", 60, 120, "hub-usb"),
        ("Laptop gaming 15.6 inch màu đen", 9000, 14000, "laptop-den"),
        ("Laptop văn phòng 14 inch mỏng nhẹ", 4500, 8000, "laptop-man-hinh-sang"),
        ("Loa Bluetooth mini cầm tay", 150, 300, "loa-bluetooth-mini"),
        ("Cặp loa vi tính để bàn", 120, 250, "loa-may-tinh"),
        ("Máy tính khoa học bỏ túi", 150, 300, "may-tinh-khoa-hoc"),
        ("Sạc dự phòng 10000mAh màu đen", 150, 280, "pin-du-phong-den"),
        ("Sạc dự phòng mini 5000mAh màu đỏ", 100, 180, "pin-du-phong-do"),
        ("Tai nghe không dây kèm hộp sạc", 200, 450, "tai-nghe-bluetooth"),
        ("Tai nghe chụp tai chống ồn", 400, 900, "tai-nghe-chup-tai"),
        ("Tai nghe chụp tai có dây", 150, 300, "tai-nghe-co-day")],
    4: [("Balo đen đi học nhiều ngăn", 150, 300, "balo-den"),
        ("Balo vải canvas màu kem", 100, 200, "balo-kem"),
        ("Balo xanh rêu đi học", 150, 280, "balo-xanh-reu"),
        ("Balo xanh dương có ngăn laptop", 150, 280, "balo-xanh"),
        ("Cặp laptop 15 inch có quai đeo", 150, 300, "cap-laptop"),
        ("Đồng hồ Casio dây kim loại", 450, 800, "dong-ho-bac"),
        ("Đồng hồ Casio dây da đen", 400, 700, "dong-ho-den"),
        ("Giày chạy bộ Nike size 42", 400, 800, "giay-chay-bo"),
        ("Giày Puma đen trắng size 41", 350, 700, "giay-den"),
        ("Giày thể thao Nike trắng size 40", 350, 700, "giay-trang"),
        ("Mũ lưỡi trai vải denim", 50, 120, "mu-luoi-trai"),
        ("Túi chống sốc laptop 14 inch", 60, 150, "tui-chong-soc"),
        ("Túi đeo chéo vải canvas", 150, 300, "tui-deo-cheo"),
        ("Cặp da đựng laptop đi thực tập", 250, 500, "tui-laptop"),
        ("Túi trống thể thao đi gym", 120, 250, "tui-the-thao"),
        ("Ví da nam màu nâu", 80, 180, "vi-nau")],
    5: [("Xe đạp cổ điển yên da nâu", 1200, 2200, "xe-dap-co-dien-yen-nau"),
        ("Xe đạp tay lái cong màu đen", 800, 1500, "xe-dap-den-tay-lai-cong"),
        ("Xe đạp địa hình phuộc nhún", 2500, 4500, "xe-dap-dia-hinh-ghi"),
        ("Xe đạp điện gấp bánh béo", 6000, 9500, "xe-dap-dien-xanh-banh-beo"),
        ("Xe đạp đua khung nhôm màu xám", 3000, 5500, "xe-dap-duong-truong-xam"),
        ("Xe đạp đua màu xanh ngọc", 3500, 6500, "xe-dap-duong-truong-xanh-ngoc"),
        ("Xe đạp mini có giỏ trước", 900, 1600, "xe-dap-gio-truoc-xanh-reu"),
        ("Xe đạp fixed gear khung trắng", 1500, 2800, "xe-dap-khung-trang"),
        ("Xe đạp nữ màu kem có giỏ mây", 1000, 1800, "xe-dap-mau-kem-gio-may"),
        ("Xe đạp phố dáng cổ điển", 1100, 2000, "xe-dap-pho-co-dien"),
        ("Xe điện mini bánh nhỏ", 4000, 7000, "xe-dien-banh-nho"),
        ("Xe scooter điện màu đen", 5000, 8500, "xe-scooter-dien-den")],
    6: [("Bàn gấp kê laptop trên giường", 80, 160, "ban-laptop-gap"),
        ("Bình giữ nhiệt 750ml", 80, 160, "binh-giu-nhiet"),
        ("Bộ 3 kéo văn phòng", 40, 80, "bo-keo"),
        ("Bóng chuyền kèm bơm tay", 120, 220, "bong-chuyen-kem-bom"),
        ("Bóng rổ size 7", 150, 280, "bong-ro"),
        ("Bộ bút chì bấm 0.5mm", 30, 60, "but-chi-bam"),
        ("Hộp bút chì gỗ HB", 60, 120, "but-chi-hb"),
        ("Bộ bút gel mực đen 12 cây", 40, 80, "but-gel"),
        ("Bộ bút dạ quang nhiều màu", 50, 100, "but-highlight"),
        ("Dập ghim văn phòng loại lớn", 40, 90, "dap-ghim"),
        ("Hộp chì màu 24 màu hộp thiếc", 80, 150, "hop-but-chi-mau"),
        ("Hộp cơm có ngăn chia", 50, 100, "hop-com"),
        ("Combo 5 sổ tay A5 gáy lò xo", 60, 120, "so-tay-a5"),
        ("Thảm yoga họa tiết hoa", 100, 200, "tham-yoga-hoa-tiet"),
        ("Thảm tập yoga xanh dày 6mm", 120, 220, "tham-yoga-xanh"),
        ("Combo vở lò xo 70 trang", 50, 100, "vo-lo-xo")],
}

PHOTO_CATEGORY = {photo: cat for cat, entries in CATALOG.items() for *_, photo in entries}


def variant_for(use_count):
    """First listing with a photo shows it as is, the second a tighter crop (bicycles also mirrored)."""
    return "a" if use_count % 2 == 0 else "b"


def item_urls(item_id, prefix="/uploads"):
    return f"{prefix}/{PER_ITEM}/{item_id}.jpg", f"{prefix}/{PER_ITEM}/{item_id}-thumb.jpg"


def master_path(root, photo, variant, thumb):
    return Path(root) / MASTERS / f"{photo}-{variant}{'-thumb' if thumb else ''}.jpg"


def link_item(root, item_id, photo, variant):
    """Gives a listing its own photo files: a hard link to the master when the disk allows it, else a copy."""
    target_dir = Path(root) / PER_ITEM
    target_dir.mkdir(parents=True, exist_ok=True)
    for thumb in (False, True):
        src = master_path(root, photo, variant, thumb)
        dst = target_dir / f"{item_id}{'-thumb' if thumb else ''}.jpg"
        if dst.exists():
            dst.unlink()
        try:
            os.link(src, dst)
        except OSError:
            shutil.copyfile(src, dst)
