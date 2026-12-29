package app.dotledger.widget

import app.dotledger.data.DueEntity
import app.dotledger.model.Account
import app.dotledger.ui.AccBal
import app.dotledger.ui.Summary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class WidgetFacesTest {
    private val c = WidgetColors.DARK
    private val today = LocalDate.of(2026, 12, 30).toEpochDay()
    private val sizes = listOf(110f to 110f, 160f to 190f, 180f to 420f, 250f to 110f, 340f to 170f, 340f to 400f, 420f to 640f)

    private fun due(kind: String, title: String, inDays: Int, amount: Long, paid: Long, principal: Long? = null, every: Int = 0) =
        DueEntity(kind = kind, title = title, amount = amount, firstDue = 0, nextDue = today + inDays, principal = principal, paid = paid, everyDays = every, createdAt = 0, dedupeKey = title + inDays)

    private val dues = listOf(
        due("DPS", "Weekly DPS", 5, 100_000, 600_000, every = 7),
        due("LOAN", "Bank loan", 2, 200_000, 0, 600_000),
        due("LOAN", "Second loan", 17, 103_540, 104_200, 300_000),
        due("DPS", "Long DPS", 20, 100_000, 26_000_000, every = 7),
    )

    private fun accounts(bkash: Long?, ebl: Long?, dbbl: Long?) =
        mapOf(Account.BKASH to AccBal(bkash, 0), Account.EBL to AccBal(ebl, 0), Account.DBBL to AccBal(dbbl, 0), Account.PHONE to AccBal(3_000, 0))

    private fun inside(f: WidgetFace, w: Float, h: Float) {
        val out = f.dots.firstOrNull { it.x - it.r < 0 || it.y - it.r < 0 || it.x + it.r > w || it.y + it.r > h }
        assertTrue("${f.description} at $w x $h: dot ${out?.x},${out?.y}", out == null)
        for (l in f.labels) assertTrue("${l.text} at $w x $h", l.maxWidth > 0 && l.y - l.size >= 0 && l.y <= h && l.x in 0f..w)
    }

    @Test fun `every widget stays inside every size`() {
        val daily = LongArray(31) { it * 10_000L }
        for ((w, h) in sizes) {
            inside(balanceWidget(w, h, accounts(12_345_678_900, 9_900, null), emptyMap(), c), w, h)
            for (n in 0..4) inside(duesWidget(w, h, dues.take(n), today, c), w, h)
            if (w >= 180 && h >= 180) inside(monthWidget(w, h, YearMonth.of(2026, 12), daily, Summary(12_345_678_900, 9_876_543_200), 29, c), w, h)
        }
    }

    @Test fun `balance rim is shared by account and names low accounts`() {
        val f = balanceWidget(170f, 170f, accounts(50_000, 150_000, 0), mapOf(Account.BKASH to 60_000L, Account.PHONE to 2_000L), c)
        assertEquals(12, f.dots.take(48).count { it.color == c.red })
        assertEquals(36, f.dots.take(48).count { it.color == c.text })
        assertTrue(f.labels.any { it.text == "1 low" && it.color == c.red })
        assertEquals("Balance unavailable", balanceWidget(170f, 170f, accounts(null, null, null), emptyMap(), c).description)
    }

    @Test fun `dues are soonest first and as many as fit`() {
        fun titles(w: Float, h: Float) = duesWidget(w, h, dues, today, c).labels.map { it.text }
        assertTrue("Bank loan" in titles(250f, 110f) && "Weekly DPS" !in titles(250f, 110f))
        val wide = titles(340f, 170f)
        assertTrue(wide.indexOf("Bank loan") < wide.indexOf("Weekly DPS"))
        assertTrue("0 of 3 paid" in wide && "6 weeks paid · week 7 next" in wide && "In 2 days" in wide)
        assertFalse("0 of 3 paid" in titles(160f, 190f))
    }

    @Test fun `a long plan keeps its next payment in view`() {
        val f = duesWidget(340f, 110f, listOf(dues[3]), today, c)
        assertEquals(1, f.dots.count { it.ring })
    }

    @Test fun `month marks today and hides days to come`() {
        val f = monthWidget(340f, 400f, YearMonth.of(2026, 12), LongArray(31) { if (it < 20) 10_000 else 0 }, Summary(500_000, 200_000), 19, c)
        assertEquals(c.red, f.dots[19].color)
        assertEquals(c.off, f.dots[20].color)
        assertEquals("December. Spent ৳2,000.00, money in ৳5,000.00", f.description)
    }
}
