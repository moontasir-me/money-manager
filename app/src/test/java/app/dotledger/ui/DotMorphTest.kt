package app.dotledger.ui

import androidx.compose.ui.graphics.Color
import app.dotledger.data.Accounting
import app.dotledger.data.BalanceEntity
import app.dotledger.data.DueEntity
import app.dotledger.data.TxnEntity
import app.dotledger.model.Account
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth

class DotMorphTest {
    private fun same(a: Dot, b: Dot) = a.x == b.x && a.y == b.y

    @Test fun `digits that do not change stay where they are`() {
        val before = digits("1,450", 4f, 0f, 0f, Color.Red)
        val after = digits("1,458", 4f, 0f, 0f, Color.Red)
        assertEquals(before.size, after.size)
        assertTrue(before.zip(after).take(80).all { (a, b) -> same(a, b) })
        assertFalse(before.zip(after).drop(80).all { (a, b) -> same(a, b) })
    }

    @Test fun `every glyph dot is drawn`() {
        for (ch in "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ%-.,") {
            val lit = DotFont.glyph(ch).sumOf { row -> row.count { it == '#' } }
            assertEquals("$ch", lit, digits(ch.toString(), 4f, 0f, 0f, Color.Red).distinctBy { it.x to it.y }.size)
        }
    }

    @Test fun `dot unit always fits the balance`() {
        for (total in listOf(0L, 9L, 1_660L, 14_410L, 28_660L, 999_999L, 12_345_678L)) {
            val unit = dotUnit(total, 144)
            assertTrue("$total/$unit", total <= unit * 144)
            assertTrue(unit.toString().trimEnd('0') in setOf("1", "2", "5"))
        }
        assertEquals(10L, dotUnit(1_440, 144)); assertEquals(20L, dotUnit(1_660, 144)); assertEquals(200L, dotUnit(28_660, 144))
    }

    @Test fun `power on ends with every dot lit`() = (0..100).forEach { assertTrue(powered(it / 101f, 1f)); assertFalse(powered(it / 101f, 0f)) }

    @Test fun `every calendar day can be tapped`() {
        for (month in listOf(YearMonth.of(2026, 12), YearMonth.of(2027, 2), YearMonth.of(2027, 5), YearMonth.of(2027, 8))) {
            val face = daysFace(month, LongArray(month.lengthOfMonth()), 0, null)
            repeat(month.lengthOfMonth()) { assertEquals("$month", it, dayAt(month, face.dots[it].x, face.dots[it].y)) }
            assertTrue("calendar stays above the amount", face.dots.take(month.lengthOfMonth()).maxOf { it.y } + 16 < 262)
        }
        assertNull(dayAt(YearMonth.of(2026, 12), -1f, -1f))
    }

    @Test fun `faces cope with missing and extreme figures`() {
        val none = AccBal(null, null)
        val huge = AccBal(99_999_999_999L, 0)
        for (b in listOf(none, huge, AccBal(-393_660, 0), AccBal(0, 0))) {
            val faces = listOf(
                balanceFace(mapOf(Account.BKASH to b, Account.EBL to b, Account.DBBL to b, Account.PHONE to b), null),
                phoneFace(b, 2000, null), monthFace(YearMonth.of(2026, 12), Summary(0, 0)),
                monthFace(YearMonth.of(2026, 12), Summary(99_999_999_999L, 99_999_999_999L)), dueFace(emptyList(), 0),
            )
            for (f in faces) assertTrue(f.title, f.dots.size <= HERO_DOTS && f.dots.all { it.x in 0f..358f && it.y in 0f..338f })
        }
    }

    @Test fun `due card counts down and blinks only when close`() {
        fun due(next: Long) = DueEntity(kind = "DPS", title = "DPS", amount = 100_000, firstDue = 0, nextDue = next, everyDays = 7, createdAt = 0, dedupeKey = "d$next")
        assertEquals("days left", dueFace(listOf(due(105)), 100).right)
        assertFalse(dueFace(listOf(due(105)), 100).dots.any { it.blink })
        assertTrue(dueFace(listOf(due(102)), 100).dots.any { it.blink })
        assertEquals("due today", dueFace(listOf(due(100)), 100).right)
        assertEquals("days late", dueFace(listOf(due(97)), 100).right)
        assertEquals("the next two weeks show both weekly payments", 2, dueFace(listOf(due(105)), 100).dots.count { it.r == 5.5f })
    }

    @Test fun `payment dots are explained in words`() {
        fun due(kind: String, amount: Long, paid: Long, principal: Long? = null, every: Int = 0) =
            DueEntity(kind = kind, title = "t", amount = amount, firstDue = 0, nextDue = 0, principal = principal, paid = paid, everyDays = every, createdAt = 0, dedupeKey = "k")
        assertEquals("6 weeks paid · week 7 next", due("DPS", 100_000, 600_000, every = 7).progress())
        assertEquals("1 week paid · week 2 next", due("DPS", 100_000, 100_000, every = 7).progress())
        assertEquals("0 months paid · month 1 next", due("DPS", 100_000, 0).progress())
        assertEquals("0 of 3 paid", due("LOAN", 207_350, 0, 600_000).progress())
        assertEquals("0 of 3 paid", due("LOAN", 68_711, 0, 200_000).progress())
        assertEquals("1 of 3 paid", due("LOAN", 103_540, 104_200, 300_000).progress())
    }

    @Test fun `calendar dots have one normal size and one for high days`() {
        val daily = LongArray(31) { if (it >= 20) 0 else if (it == 5) 900_000 else 10_000L + it * 3_000 }
        val dots = daysFace(YearMonth.of(2026, 12), daily, 19, null).dots.take(31)
        assertEquals(3, dots.map { it.r }.distinct().size)
        assertEquals(listOf(5), dots.indices.filter { dots[it].r == dots.maxOf { d -> d.r } })
        assertTrue("a high day is no more than one and a half times normal", dots[5].r <= dots[4].r * 1.5f + .001f)
        assertFalse(isHigh(0, listOf(0, 0)))
    }

    @Test fun `slices follow the shares`() {
        val v = listOf(50L, 30L, 20L)
        assertEquals(listOf(0, 0, 1, 2, 2), listOf(0f, .49f, .51f, .81f, .999f).map { sliceAt(v, it) })
    }

    @Test fun `keypad builds valid amounts`() {
        fun type(keys: String) = keys.fold("", ::typeAmount)
        assertEquals("25.50", type("25.509")); assertEquals("0.5", type(".5")); assertEquals("7", type("007")); assertEquals("1", type("12<"))
        assertEquals("1.2", type("1.2.")); assertEquals("123456789", type("1234567891")); assertEquals("", type("<"))
        assertEquals("1,234.5", groupAmount("1234.5")); assertEquals("0", groupAmount(""))
        assertNull(Fmt.parseInput("0")); assertEquals(2550L, Fmt.parseInput("25.50"))
    }

    @Test fun `history ends at the balance shown on the tile`() {
        val snaps = listOf(BalanceEntity(id = 1, account = "BKASH", amount = 50_000, timestamp = 10, dedupeKey = "a"), BalanceEntity(id = 2, account = "EBL", amount = 1, timestamp = 10, dedupeKey = "b"))
        val txns = listOf(TxnEntity(id = 1, account = "BKASH", direction = "OUT", amount = 20_000, category = "Food", timestamp = 25, source = "SMS", dedupeKey = "t"))
        assertEquals(listOf(null, 50_000L, 30_000L), Accounting.history(Account.BKASH, txns, snaps, listOf(5, 20, 30)))
        assertEquals(Accounting.balance(Account.BKASH, txns, snaps).amount, Accounting.history(Account.BKASH, txns, snaps, listOf(30)).last())
    }
}
