package io.github.santikami.manga

/** ตัวกรองโฆษณาตามรายการแบบ EasyList (ฝั่งคอมใช้ adblock-rust ของ Brave) ไม่แตะ Android จึงเทสต์เทียบกันบนคอมได้ */
class AdFilter(lists: List<String>) {
    private class Rule(
        val parts: List<String>, val regex: Regex?, val host: Boolean, val start: Boolean, val end: Boolean, val exact: Boolean,
        val types: Int, val party: Int, val on: Set<String>, val off: Set<String>, val important: Boolean
    )
    private class Index { val by = HashMap<String, MutableList<Rule>>(); val rest = mutableListOf<Rule>() }

    private val block = Index(); private val allow = Index()
    private val simple = HashMap<String, MutableList<String>>()  // ".ad" -> ตัวเลือกที่ขึ้นต้นด้วยคลาสนั้น
    private val generic = mutableListOf<String>()
    private val siteHide = HashMap<String, MutableList<String>>(); private val siteShow = HashMap<String, MutableList<String>>()
    private val notOn = HashMap<String, MutableSet<String>>()  // ตัวเลือกทั่วไป -> เว็บที่ยกเว้น
    var size = 0; private set

    init { for (list in lists) for (line in list.lineSequence()) parse(line.trim()) }

    private fun parse(line: String) {
        if (line.isEmpty() || line[0] == '!' || line[0] == '[') return
        val m = if (line.contains('#')) COSMETIC.find(line) else null
        if (m != null) { cosmetic(line.substring(0, m.range.first), m.value, line.substring(m.range.last + 1).trim()); return }
        val good = line.startsWith("@@"); var text = if (good) line.substring(2) else line
        var types = 0; var not = 0; var party = 0; var exact = false; var important = false
        val on = HashSet<String>(); val off = HashSet<String>()
        val at = text.lastIndexOf('$')
        if (at >= 0 && OPTIONS.matches(text.substring(at + 1))) {
            for (o in text.substring(at + 1).split(',')) {
                val no = o.startsWith("~"); val name = o.removePrefix("~").substringBefore('=')
                val t = TYPES[name]
                when {
                    t != null -> if (no) not = not or t else types = types or t
                    name == "third-party" || name == "3p" -> party = if (no) 1 else 3
                    name == "first-party" || name == "1p" -> party = if (no) 3 else 1
                    name == "domain" || name == "from" -> o.substringAfter('=').split('|').forEach { if (it.startsWith("~")) off += it.substring(1) else on += it }
                    name == "match-case" -> exact = true
                    name == "important" -> important = true
                    else -> return  // ความสามารถที่ WebView ทำไม่ได้ เช่น แก้เนื้อไฟล์
                }
            }
            text = text.substring(0, at)
        }
        // ไม่ระบุชนิด = ทุกอย่างยกเว้นตัวหน้าเว็บเอง ป๊อปอัป และกฎที่ใช้ซ่อนกรอบ
        val mask = if (types != 0) types and not.inv() else ALL and not.inv()
        if (mask == 0) return
        size++
        val index = if (good) allow else block
        if (text.length > 1 && text.startsWith("/") && text.endsWith("/")) {
            val r = runCatching { Regex(text.substring(1, text.length - 1), if (exact) emptySet() else setOf(RegexOption.IGNORE_CASE)) }.getOrNull() ?: return
            index.rest += Rule(emptyList(), r, false, false, false, exact, mask, party, on, off, important); return
        }
        val host = text.startsWith("||"); val start = !host && text.startsWith("|"); val end = text.length > 2 && text.endsWith("|")
        text = text.removePrefix("|").removePrefix("|"); if (end) text = text.dropLast(1)
        val p = if (exact) text else text.lowercase()
        val rule = Rule(p.split('*'), null, host, start, end, exact, mask, party, on, off, important)
        // จัดเก็บตามคำในกฎที่ซ้ำกับกฎอื่นน้อยที่สุด ตอนตรวจจะดูเฉพาะกฎที่มีคำร่วมกับ URL
        val low = p.lowercase()
        var word: String? = null; var few = Int.MAX_VALUE
        words(low) { a, b ->
            if ((if (a > 0) low[a - 1] != '*' else (host || start)) && (if (b < low.length) low[b] != '*' else end)) {
                val w = low.substring(a, b); val n = index.by[w]?.size ?: 0
                if (n < few || n == few && w.length > word!!.length) { word = w; few = n }
            }
        }
        if (word == null) index.rest += rule else index.by.getOrPut(word!!) { ArrayList(1) } += rule
    }

    private fun cosmetic(where: String, kind: String, sel: String) {
        if (kind != "##" && kind != "#@#" || sel.isEmpty() || sel.startsWith("+js") || sel.startsWith("^") || ":-abp-" in sel || ":has-text(" in sel) return
        size++
        val sites = where.split(',').filter { it.isNotEmpty() }; val yes = sites.filter { !it.startsWith("~") }
        if (kind == "#@#") { for (s in yes) siteShow.getOrPut(s) { ArrayList(1) } += sel; return }
        for (s in sites - yes.toSet()) notOn.getOrPut(sel) { HashSet() } += s.substring(1)
        if (yes.isNotEmpty()) { for (s in yes) siteHide.getOrPut(s) { ArrayList(1) } += sel; return }
        val key = SIMPLE.find(sel)?.value
        if (key == null) { if (sel[0] != '.' && sel[0] != '#') generic += sel } else simple.getOrPut(key) { ArrayList(1) } += sel
    }

    /** kinds: ชนิดที่เป็นไปได้ของคำขอ (WebView ไม่บอกชนิดตรงๆ) */
    fun blocks(url: String, page: String, kinds: Int): Boolean {
        val low = url.lowercase(); val host = host(low); val from = host(page.lowercase())
        val words = words(low)
        val third = site(host) != site(from)
        val hit = find(block, words, url, low, host, from, third, kinds) ?: return false
        return hit.important || find(allow, words, url, low, host, from, third, kinds) == null
    }

    private fun find(i: Index, words: Set<String>, url: String, low: String, host: String, from: String, third: Boolean, kinds: Int): Rule? {
        var found: Rule? = null
        fun scan(list: List<Rule>) {
            for (r in list) if ((found == null || r.important) && r.types and kinds != 0 && (r.party == 0 || r.party == (if (third) 3 else 1)) &&
                (r.on.isEmpty() || within(from, r.on)) && (r.off.isEmpty() || !within(from, r.off)) && matches(r, if (r.exact) url else low, host)) { found = r; if (r.important) return }
        }
        for (w in words) i.by[w]?.let(::scan)
        scan(i.rest)
        return found
    }

    private fun matches(r: Rule, url: String, host: String): Boolean {
        r.regex?.let { return it.containsMatchIn(url) }
        if (r.start) return follow(r, url, 0, true)
        if (!r.host) return follow(r, url, 0, false)
        val h = url.indexOf(host, url.indexOf("://") + 1); if (h < 0) return false
        var p = h
        while (p <= h + host.length) {
            if (follow(r, url, p, true)) return true
            val dot = url.indexOf('.', p); if (dot < 0 || dot >= h + host.length) return false
            p = dot + 1
        }
        return false
    }

    private fun follow(r: Rule, url: String, from: Int, fixed: Boolean): Boolean {
        var at = from
        for ((k, part) in r.parts.withIndex()) {
            val last = k == r.parts.size - 1
            if (part.isEmpty()) { if (last && r.end && r.parts.size == 1) return at == url.length; continue }
            if (k == 0 && fixed) {
                at = here(part, url, at); if (at < 0 || last && r.end && at != url.length) return false
            } else {
                var p = at; var e = -1
                while (p <= url.length) { e = here(part, url, p); if (e >= 0 && !(last && r.end && e != url.length)) break; e = -1; p++ }
                if (e < 0) return false
                at = e
            }
        }
        return true
    }

    /** ตำแหน่งหลังส่วนที่ตรง หรือ -1; ^ = ตัวคั่นหรือจบ URL */
    private fun here(part: String, url: String, from: Int): Int {
        var u = from
        for ((k, c) in part.withIndex()) {
            if (u >= url.length) return if (c == '^' && k == part.length - 1) u else -1
            val x = url[u]
            if (if (c == '^') x.isLetterOrDigit() || x == '_' || x == '-' || x == '.' || x == '%' else x != c) return -1
            u++
        }
        return u
    }

    private fun off(page: String, kind: Int): Boolean {
        val low = page.lowercase(); val h = host(low)
        return find(allow, words(low), page, low, h, h, false, kind) != null
    }

    /** ตัวเลือก CSS ที่ควรซ่อน; ไม่ส่งคลาสและไอดีมา = ชุดเริ่มต้นของเว็บนั้น */
    fun hide(page: String, classes: List<String>, ids: List<String>): List<String> {
        if (off(page, ELEMHIDE)) return emptyList()
        val from = host(page.lowercase()); val show = HashSet<String>(); val out = ArrayList<String>()
        for (s in names(from)) siteShow[s]?.let(show::addAll)
        val first = classes.isEmpty() && ids.isEmpty()
        if (first) for (s in names(from)) siteHide[s]?.let(out::addAll)
        if (!off(page, GENERICHIDE)) {
            if (first) out += generic
            for (c in classes) simple[".$c"]?.let(out::addAll)
            for (i in ids) simple["#$i"]?.let(out::addAll)
        }
        return out.filter { s -> s !in show && notOn[s]?.let { within(from, it) } != true }
    }

    companion object {
        const val SCRIPT = 1; const val IMAGE = 2; const val STYLE = 4; const val XHR = 8; const val FRAME = 16; const val FONT = 32
        const val MEDIA = 64; const val OBJECT = 128; const val PING = 256; const val SOCKET = 512; const val OTHER = 1024
        const val DOCUMENT = 2048; const val POPUP = 4096; const val GENERICHIDE = 8192; const val ELEMHIDE = 16384
        private const val ALL = 2047
        private val TYPES = mapOf("script" to SCRIPT, "image" to IMAGE, "stylesheet" to STYLE, "css" to STYLE, "xmlhttprequest" to XHR, "xhr" to XHR,
            "subdocument" to FRAME, "frame" to FRAME, "font" to FONT, "media" to MEDIA, "object" to OBJECT, "ping" to PING, "beacon" to PING, "websocket" to SOCKET,
            "other" to OTHER, "document" to DOCUMENT, "doc" to DOCUMENT, "popup" to POPUP, "generichide" to GENERICHIDE, "ghide" to GENERICHIDE, "elemhide" to ELEMHIDE, "ehide" to ELEMHIDE)
        private val COSMETIC = Regex("#[@?$%^]*#(?=\\S)")
        private val OPTIONS = Regex("~?[a-z0-9_-]+(=[^,]*)?(,~?[a-z0-9_-]+(=[^,]*)?)*")
        private val SIMPLE = Regex("^[.#][\\w-]+")
        private val SECOND = setOf("co", "com", "net", "org", "gov", "ac", "edu", "go", "or", "ne", "in", "gob", "mi")

        /** ช่วงของคำ [a-z0-9%] ยาวตั้งแต่สองตัว */
        private inline fun words(s: String, each: (Int, Int) -> Unit) {
            var a = 0
            for (i in 0..s.length) if (i == s.length || !(s[i] in 'a'..'z' || s[i] in '0'..'9' || s[i] == '%')) { if (i - a >= 2) each(a, i); a = i + 1 }
        }
        private fun words(s: String): Set<String> = HashSet<String>().also { out -> words(s) { a, b -> out += s.substring(a, b) } }

        fun host(url: String): String {
            val a = url.indexOf("://"); if (a < 0) return ""
            var b = a + 3; while (b < url.length && url[b] != '/' && url[b] != '?' && url[b] != '#') b++
            return url.substring(a + 3, b).substringAfterLast('@').substringBefore(':')
        }
        /** ชื่อเว็บหลัก เช่น img.example.co.th -> example.co.th */
        fun site(host: String): String {
            val p = host.split('.'); if (p.size <= 2 || p.last().toIntOrNull() != null) return host
            return p.takeLast(if (p.last().length == 2 && p[p.size - 2] in SECOND) 3 else 2).joinToString(".")
        }
        /** a.b.com -> a.b.com, b.com, com และ a.b.*, b.* */
        private fun names(host: String): Sequence<String> = sequence {
            var h = host
            while (true) { yield(h); if ('.' in h) yield(h.substringBeforeLast('.') + ".*"); val d = h.indexOf('.'); if (d < 0) break; h = h.substring(d + 1) }
        }
        private fun within(host: String, sites: Set<String>) = names(host).any { it in sites }
    }
}
