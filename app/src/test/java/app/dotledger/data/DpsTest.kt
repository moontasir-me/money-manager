package app.dotledger.data

import app.dotledger.sms.DpsSms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** IDLC weekly DPS, formats from the user's phone (account number masked). */
class DpsTest {

    @Test fun idlcInstallment() {
        val e = DpsSms.parse(
            "BDT 1,000 has been successfully deposited as installment in your IDLC Weekly DPS A/C 0152000000003272. Current Balance is BDT 23,000.",
        ) as DpsSms.Event.Installment
        assertEquals("IDLC", e.provider)
        assertEquals(100_000L, e.amount)
        assertEquals(2_300_000L, e.balance)
        assertEquals(true, e.weekly)
        assertEquals("3272", e.accountTail)
    }

    @Test fun idlcMaturity() {
        val e = DpsSms.parse("Dear Client, maturity amount of BDT 26,505.75 against your IDLC Weekly DPS A/C 0152000000003272 has been transferred.")
            as DpsSms.Event.Matured
        assertEquals("IDLC", e.provider)
        assertEquals(2_650_575L, e.amount)
    }

    @Test fun unrelatedTextIsIgnored() {
        assertNull(DpsSms.parse("Congratulations! DPS Payment of Tk 1,000.00 to IDLC Finance PLC is successful."))
        assertEquals("IDLC", DpsSms.providerOf("IDLC Finance PLC"))
    }

    private fun at(y: Int, m: Int, d: Int, h: Int = 12) =
        LocalDate.of(y, m, d).atTime(h, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun weeklyPlanMergesBkashAndProviderSmsThenMatures() {
        val p = mutableListOf<DpsPayment>()
        // bKash payment + IDLC confirmation for each week; the pair is one installment.
        listOf(at(2026, 10, 14), at(2026, 10, 21), at(2026, 10, 28), at(2026, 11, 4)).forEachIndexed { i, t ->
            p += DpsPayment("IDLC", t, 100_000)
            p += DpsPayment("IDLC", t + 3_600_000, 100_000, balance = (23_000L + i * 1_000) * 100, weekly = true, accountTail = "3272")
        }
        // matured on 11 Nov; a new plan starts with the 23 Nov bKash payment (no IDLC SMS yet).
        p += DpsPayment("IDLC", at(2026, 11, 23), 100_000)
        val plans = DpsPlanner.plan(p, listOf(DpsMaturity("IDLC", at(2026, 11, 11), 2_650_575)))

        assertEquals(2, plans.size)
        val first = plans[0]
        assertTrue(first.matured)
        assertEquals(4, first.installments)
        assertEquals(DpsPlanner.WEEKLY, first.everyDays)
        assertEquals(2_600_000L, first.saved)
        assertEquals("3272", first.accountTail)

        val second = plans[1]
        assertFalse(second.matured)
        assertEquals(1, second.installments)
        assertEquals("weekly is inherited from the previous plan", DpsPlanner.WEEKLY, second.everyDays)
        assertEquals(2, second.seq)
    }

    @Test fun monthlyInferredFromGaps() {
        val p = listOf(at(2026, 8, 5), at(2026, 9, 5), at(2026, 10, 5)).map { DpsPayment("IDLC", it, 500_000) }
        assertEquals(0, DpsPlanner.plan(p, emptyList()).single().everyDays)
    }
}
