package app.dotledger.data

import app.dotledger.sms.DpsSms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** IDLC weekly DPS. Account numbers and amounts are invented. */
class DpsTest {

    @Test fun idlcInstallment() {
        val e = DpsSms.parse(
            "BDT 1,000 has been successfully deposited as installment in your IDLC Weekly DPS A/C 0000000000001234. Current Balance is BDT 23,000.",
        ) as DpsSms.Event.Installment
        assertEquals("IDLC", e.provider)
        assertEquals(100_000L, e.amount)
        assertEquals(2_300_000L, e.balance)
        assertEquals(true, e.weekly)
        assertEquals("1234", e.accountTail)
    }

    @Test fun idlcMaturity() {
        val e = DpsSms.parse("Dear Client, maturity amount of BDT 26,400.50 against your IDLC Weekly DPS A/C 0000000000001234 has been transferred.")
            as DpsSms.Event.Matured
        assertEquals("IDLC", e.provider)
        assertEquals(2_640_050L, e.amount)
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
            p += DpsPayment("IDLC", t + 3_600_000, 100_000, balance = (23_000L + i * 1_000) * 100, weekly = true, accountTail = "1234")
        }
        // matured on 11 Nov; a new plan starts with the 23 Nov bKash payment (no IDLC SMS yet).
        p += DpsPayment("IDLC", at(2026, 11, 23), 100_000)
        val plans = DpsPlanner.plan(p, listOf(DpsMaturity("IDLC", at(2026, 11, 11), 2_640_050)))

        assertEquals(2, plans.size)
        val first = plans[0]
        assertTrue(first.matured)
        assertEquals(4, first.installments)
        assertEquals(DpsPlanner.WEEKLY, first.everyDays)
        assertEquals(2_600_000L, first.saved)
        assertEquals("1234", first.accountTail)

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

    private fun confirmed(t: Long, tail: String, balance: Long) =
        DpsPayment("IDLC", t, 100_000, balance = balance * 100, weekly = true, accountTail = tail)

    /** An old account that matured, then a new account confirmed on 7 and 14 December. */
    private fun twoAccounts() = listOf(
        confirmed(at(2026, 10, 28), "1234", 25_000), confirmed(at(2026, 11, 4), "1234", 26_000),
        confirmed(at(2026, 12, 7), "4455", 1_000), confirmed(at(2026, 12, 14), "4455", 2_000),
    )

    @Test fun bkashPaymentCountsBeforeTheProviderConfirmsIt() {
        val paid = at(2026, 12, 21, 13)
        for (tail in listOf("1234", null)) {
            val plans = DpsPlanner.plan(
                twoAccounts() + DpsPayment("IDLC", paid, 100_000),
                listOf(DpsMaturity("IDLC", at(2026, 11, 11), 2_640_050, tail)),
            )
            assertEquals("maturity tail $tail", listOf("1234", "4455"), plans.map { it.accountTail })
            assertTrue(plans[0].matured)
            assertFalse(plans[1].matured)
            assertEquals(paid, plans[1].lastPaid)
            assertEquals(300_000L, plans[1].saved)
        }
    }

    @Test fun firstPaymentOfANewAccountIsNotLeftUnassigned() {
        val plans = DpsPlanner.plan(
            twoAccounts() + DpsPayment("IDLC", at(2026, 11, 30), 100_000),
            listOf(DpsMaturity("IDLC", at(2026, 11, 11), 2_640_050, "1234")),
        )
        assertEquals(listOf("1234", "4455"), plans.map { it.accountTail })
        assertEquals(at(2026, 11, 30), plans[1].firstPaid)
    }

    @Test fun paymentGoesToTheRunningAccountThatIsDue() {
        // Two weekly plans of the same amount: "1111" is due on the 21st, "2222" on the 24th.
        val p = listOf(confirmed(at(2026, 12, 14), "1111", 5_000), confirmed(at(2026, 12, 17), "2222", 5_000))
        val plans = DpsPlanner.plan(p + DpsPayment("IDLC", at(2026, 12, 21), 100_000), emptyList()).associateBy { it.accountTail }
        assertEquals(setOf("1111", "2222"), plans.keys)
        assertEquals(at(2026, 12, 21), plans.getValue("1111").lastPaid)
        assertEquals(at(2026, 12, 17), plans.getValue("2222").lastPaid)
        // Both due the same day and both paid: each gets one.
        val same = listOf(confirmed(at(2026, 12, 14), "1111", 5_000), confirmed(at(2026, 12, 14, 13), "2222", 5_000))
        val both = DpsPlanner.plan(same + DpsPayment("IDLC", at(2026, 12, 21), 100_000) + DpsPayment("IDLC", at(2026, 12, 21, 13), 100_000), emptyList())
        assertEquals(listOf(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 21)), both.map { Util.dateOf(it.lastPaid) })
    }

    private fun entry(id: Long, time: Long, name: String?, body: String, source: String) = TxnEntity(
        id = id, account = "BKASH", direction = "OUT", amount = 100_000, category = "DPS", counterparty = name,
        body = body, timestamp = time, source = source, dedupeKey = "k$id",
    )

    @Test fun statementAndSmsPaymentsAreOneWeeklyPlan() {
        val sms = "Congratulations! DPS Payment of Tk 1,000.00 to IDLC Finance PLC is successful."
        val txns = listOf(
            entry(1, at(2026, 11, 23), "IDLC Finance PLC", sms, TxnSource.SMS),
            entry(2, at(2026, 11, 30), "DPS Payment · IDLC Finance PLC", "DPS Payment · IDLC Finance PLC", TxnSource.STATEMENT),
            entry(3, at(2026, 12, 7), "DPS Payment IDLC Finance PLC", "DPS Payment IDLC Finance PLC /", TxnSource.STATEMENT),
            entry(4, at(2026, 12, 14), "DPS Payment", "DPS Payment\nIDLC Finance PLC", TxnSource.STATEMENT),
            entry(5, at(2026, 12, 21), "IDLC Finance PLC", sms, TxnSource.SMS),
        )
        val plan = DpsPlanner.plan(DpsPlanner.walletPayments(txns), emptyList()).single()
        assertEquals("IDLC", plan.provider)
        assertEquals(5, plan.installments)
        assertEquals(DpsPlanner.WEEKLY, plan.everyDays)
        assertEquals(LocalDate.of(2026, 12, 28), DpsPlanner.nextDue(Util.dateOf(plan.firstPaid), Util.dateOf(plan.lastPaid), plan.everyDays))
    }

    @Test fun plansAreWeeklyUnlessThePaymentsAreMonthly() {
        fun every(vararg t: Long) = DpsPlanner.plan(t.map { DpsPayment("IDLC", it, 100_000) }, emptyList()).single().everyDays
        assertEquals("a single payment", DpsPlanner.WEEKLY, every(at(2026, 12, 21)))
        assertEquals("a missed week", DpsPlanner.WEEKLY, every(at(2026, 12, 7), at(2026, 12, 21)))
        assertEquals("monthly dates", 0, every(at(2026, 10, 5), at(2026, 11, 5), at(2026, 12, 5)))
        // The provider's own word wins over a gap in the recorded history.
        val stated = DpsPlanner.plan(listOf(confirmed(at(2026, 11, 21), "4455", 1_000), DpsPayment("IDLC", at(2026, 12, 21), 100_000)), emptyList())
        assertEquals(DpsPlanner.WEEKLY, stated.single().everyDays)
    }

    /** A plan opened 23 Nov, 30 Nov and 21 Dec never confirmed by IDLC, 28 Dec paid a day late. */
    @Test fun weeklyPlanKeepsItsWeekday() {
        val opened = DpsSms.parse(
            "Dear Client, your Weekly DPS A/C 000000000000005678 with IDLC has been opened on 23 Nov 2026 with installment of BDT 1,000. For enquires: 16409",
        ) as DpsSms.Event.Installment
        assertEquals("IDLC", opened.provider)
        assertEquals("5678", opened.accountTail)
        assertEquals(true, opened.weekly)
        assertEquals(100_000L, opened.amount)

        val bkash = listOf(at(2026, 11, 23, 20), at(2026, 11, 30), at(2026, 12, 7), at(2026, 12, 14), at(2026, 12, 21), at(2026, 12, 29, 9))
            .map { DpsPayment("IDLC", it, 100_000) }
        val plan = DpsPlanner.plan(
            bkash + DpsPayment("IDLC", at(2026, 11, 23, 20) + 60_000, opened.amount, null, true, "5678") +
                confirmed(at(2026, 12, 7, 18), "5678", 3_000) + confirmed(at(2026, 12, 14, 17), "5678", 4_000) +
                confirmed(at(2026, 12, 29, 14), "5678", 6_000),
            emptyList(),
        ).single()
        assertEquals(6, plan.installments)
        assertEquals(600_000L, plan.saved)
        val next = { last: LocalDate -> DpsPlanner.nextDue(LocalDate.of(2026, 11, 23), last, 7) }
        assertEquals("a day late", LocalDate.of(2027, 1, 4), next(Util.dateOf(plan.lastPaid)))
        assertEquals("two days early", LocalDate.of(2027, 1, 4), next(LocalDate.of(2026, 12, 26)))
        assertEquals(LocalDate.of(2027, 1, 31), DpsPlanner.nextDue(LocalDate.of(2026, 10, 31), LocalDate.of(2027, 1, 1), 0))
    }
}
