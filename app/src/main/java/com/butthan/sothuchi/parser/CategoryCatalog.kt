package com.butthan.sothuchi.parser

import java.text.Normalizer

object CategoryCatalog {

    val expenseCategories = listOf(
        "Ăn uống",
        "cà phê",
        "Giao thông",
        "Mua sắm",
        "Quần áo",
        "Sức khỏe",
        "gas",
        "Nhà ở",
        "Hóa đơn",
        "Giải trí",
        "Giáo dục",
        "Gia đình",
        "Du lịch",
        "Quà tặng",
        "Làm đẹp",
        "Thú cưng",
        "cổ phiếu",
        "Khác"
    )

    val incomeCategories = listOf(
        "Lương",
        "Thưởng",
        "Đầu tư",
        "Bán hàng",
        "Tiền lãi",
        "Quà tặng",
        "Hoàn tiền",
        "Khác"
    )

    data class KeywordRule(val category: String, val keywords: List<String>)

    val expenseRules = listOf(
        KeywordRule("cà phê", listOf("ca phe", "cafe", "coffee", "tra sua", "tra da", "sinh to", "nuoc ep", "matcha", "bac xiu", "den da")),
        KeywordRule("Ăn uống", listOf("an", "pho", "bun", "com", "mi", "banh mi", "xoi", "chao", "lau", "nuong", "nhau", "bia", "ruou", "dua hau", "trai cay", "do an", "an sang", "an trua", "an toi", "an vat", "sieu thi", "di cho", "thit", "ca", "rau", "sua")),
        KeywordRule("Giao thông", listOf("xang", "do xang", "gui xe", "giu xe", "grab", "be", "xanh sm", "taxi", "xe om", "xe buyt", "ve xe", "cau duong", "sua xe", "thay nhot", "rua xe", "ve may bay", "ve tau")),
        KeywordRule("gas", listOf("gas", "binh ga", "doi ga")),
        KeywordRule("Hóa đơn", listOf("tien dien", "dien", "tien nuoc", "nuoc", "internet", "wifi", "mang", "dien thoai", "nap the", "cuoc", "4g", "5g", "rac", "phi dich vu")),
        KeywordRule("Nhà ở", listOf("tien nha", "thue nha", "phong tro", "chung cu", "noi that", "sua nha")),
        KeywordRule("Sức khỏe", listOf("thuoc", "kham", "benh vien", "nha khoa", "bac si", "vitamin", "y te", "bao hiem y te")),
        KeywordRule("Quần áo", listOf("quan", "ao", "giay", "dep", "vay", "dam", "tui xach", "mu", "non", "tat", "vo", "do lot")),
        KeywordRule("Mua sắm", listOf("mua", "shopee", "lazada", "tiki", "tiktok shop", "do gia dung", "my pham", "dau goi", "sua tam", "giay ve sinh")),
        KeywordRule("Giải trí", listOf("xem phim", "rap", "cgv", "game", "nap game", "karaoke", "bida", "netflix", "spotify")),
        KeywordRule("Giáo dục", listOf("sach", "vo", "but", "hoc phi", "khoa hoc", "tai lieu", "in an")),
        KeywordRule("Gia đình", listOf("bo me", "ba me", "con", "sua cho con", "bim", "ta", "bieu", "gui ve que")),
        KeywordRule("Du lịch", listOf("du lich", "khach san", "resort", "homestay", "ve tham quan")),
        KeywordRule("Quà tặng", listOf("qua", "mung cuoi", "dam cuoi", "sinh nhat", "tham hoi", "li xi")),
        KeywordRule("Làm đẹp", listOf("cat toc", "goi dau", "lam mong", "nail", "spa", "skincare", "son")),
        KeywordRule("Thú cưng", listOf("cho", "meo", "thu cung", "hat cho", "cat ve sinh")),
        KeywordRule("cổ phiếu", listOf("co phieu", "chung khoan"))
    )

    val incomeRules = listOf(
        KeywordRule("Lương", listOf("luong", "tam ung", "thanh toan luong")),
        KeywordRule("Thưởng", listOf("thuong", "bonus", "hoa hong")),
        KeywordRule("Đầu tư", listOf("co tuc", "lai chung khoan", "ban co phieu", "crypto", "dau tu")),
        KeywordRule("Bán hàng", listOf("ban hang", "khach chuyen", "thu tien hang", "chot don")),
        KeywordRule("Tiền lãi", listOf("tien lai", "lai ngan hang", "tiet kiem")),
        KeywordRule("Hoàn tiền", listOf("hoan tien", "cashback", "tra no", "nguoi ta tra")),
        KeywordRule("Quà tặng", listOf("duoc cho", "duoc tang", "mung tuoi", "li xi"))
    )

    fun normalize(input: String): String {
        val nfd = Normalizer.normalize(input.lowercase(), Normalizer.Form.NFD)
        return nfd.replace("\\p{InCombiningDiacriticalMarks}+".toRegex(), "")
            .replace('đ', 'd')
            .replace("\\s+".toRegex(), " ")
            .trim()
    }
}
