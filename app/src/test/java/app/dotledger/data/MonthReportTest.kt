package app.dotledger.data

import app.dotledger.model.Account
import app.dotledger.model.Categories
import app.dotledger.model.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

class MonthReportTest {

    private val zone = ZoneOffset.ofHours(6)
    private var next = 0L

    private fun txn(
        day: String,
        taka: Long,
        out: Boolean = true,
        category: String = "Food",
        account: Account = Account.BKASH,
        feeTaka: Long = 0,
    ) = TxnEntity(
        id = ++next,
        account = account.name,
        direction = if (out) Direction.OUT.name else Direction.IN.name,
        amount = taka * 100,
        fee = feeTaka * 100,
        category = category,
        timestamp = LocalDateTime.parse("${day}T12:00").toInstant(zone).toEpochMilli(),
        source = TxnSource.SMS,
        dedupeKey = "k$next",
    )

    private val nov = YearMonth.of(2026, 11)

    @Test fun spendingByCategoryLargestFirstWithFees() {
        val r = MonthReports.build(
            listOf(
                txn("2026-11-02", 300, category = "Food"),
                txn("2026-11-05", 1000, category = "Shopping", feeTaka = 18),
                txn("2026-11-20", 200, category = "Food"),
                txn("2026-11-25", 50000, out = false, category = "Salary"),
            ),
            nov, zone,
        )
        assertEquals(1518_00L, r.spent)
        assertEquals(50000_00L, r.income)
        assertEquals(18_00L, r.fees)
        assertEquals(listOf("Shopping", "Food"), r.slices.map { it.category })
        assertEquals(Slice("Food", 500_00, 2), r.slices[1])
        assertEquals(1018_00L, r.biggest!!.amount + r.biggest!!.fee)
        assertEquals(4, r.entries)
        assertEquals(300_00L, r.daily[1])
        assertEquals(30, r.daily.size)
    }

    @Test fun transfersLoansDpsAndPhoneAreNotSpending() {
        val r = MonthReports.build(
            listOf(
                txn("2026-11-03", 5000, category = Categories.SELF_TRANSFER),
                txn("2026-11-04", 5000, out = false, category = Categories.SELF_TRANSFER, account = Account.EBL),
                txn("2026-11-06", 1000, category = Categories.DPS),
                txn("2026-11-07", 2000, category = Categories.LOAN_REPAY),
                txn("2026-11-08", 30, category = "Call", account = Account.PHONE),
                txn("2026-11-09", 150, category = "Transport"),
            ),
            nov, zone,
        )
        assertEquals(150_00L, r.spent)
        assertEquals(0L, r.income)
        assertEquals(1000_00L, r.dps)
        assertEquals(2000_00L, r.loanRepaid)
        assertEquals(listOf("Transport"), r.slices.map { it.category })
        assertEquals(1, r.entries)
    }

    @Test fun changeComparesWithPreviousMonthOnly() {
        val all = listOf(
            txn("2026-09-15", 9999),
            txn("2026-10-10", 1000),
            txn("2026-11-10", 1500),
            txn("2026-12-01", 7777),
        )
        val r = MonthReports.build(all, nov, zone)
        assertEquals(1500_00L, r.spent)
        assertEquals(1000_00L, r.previousSpent)
        assertEquals(50L, r.change)
        assertEquals(50_00L, r.dailyAverage)
    }

    @Test fun emptyMonth() {
        val r = MonthReports.build(emptyList(), nov, zone)
        assertEquals(0L, r.spent)
        assertNull(r.change)
        assertNull(r.biggest)
        assertEquals(0, r.slices.size)
    }

    @Test fun monthBoundaryUsesLocalTime() {
        // 23:30 on 30 Nov in Dhaka is still November even though it is 17:30 UTC.
        val late = txn("2026-11-30", 400).copy(
            timestamp = LocalDateTime.parse("2026-11-30T23:30").toInstant(zone).toEpochMilli(),
        )
        val early = txn("2026-12-01", 600).copy(
            timestamp = LocalDateTime.parse("2026-12-01T00:10").toInstant(zone).toEpochMilli(),
        )
        assertEquals(400_00L, MonthReports.build(listOf(late, early), nov, zone).spent)
    }
}
