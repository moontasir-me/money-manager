package app.dotledger.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class SmsTimeTest {

    @Test fun bkash() = assertEquals(
        LocalDateTime.of(2026, 11, 23, 20, 11),
        SmsTime.parse("DPS Payment of Tk 1,000.00 to IDLC Finance PLC is successful. Balance Tk 4,260.14. TrxID DKN0UE9GSS at 23/11/2026 20:11"),
    )

    @Test fun ebl() = assertEquals(
        LocalDateTime.of(2026, 11, 7, 22, 45, 16),
        SmsTime.parse("AC 006***148 is debited with BDT 15000 as EBL Account Transfer on 07-NOV-26 10:45:16 PM Balance is BDT 102.57"),
    )

    @Test fun dbbl() = assertEquals(
        LocalDateTime.of(2026, 10, 9, 15, 16, 9),
        SmsTime.parse("your A/C ***7507 debited (Add Money) by Tk1,490.00 on 09-10-2026 03:16:09 PM C/B Tk500.90."),
    )

    @Test fun twelveAm() = assertEquals(LocalDateTime.of(2026, 10, 9, 0, 5), SmsTime.parse("on 09-10-2026 12:05 AM"))

    @Test fun noTimeWritten() = assertNull(SmsTime.parse("Recharge of Tk 50.00 is successful. Your current balance is Tk 72.35."))

    @Test fun writtenTimeIsUsedOnlyWhenPlausible() {
        val utc = ZoneOffset.UTC
        val body = "Cash Out Tk 1,000.00 successful. Balance Tk 100.00. TrxID X at 23/11/2026 20:11"
        val written = LocalDateTime.of(2026, 11, 23, 20, 11).toInstant(utc).toEpochMilli()
        // arrived 40 minutes late → the written time wins
        assertEquals(written, SmsTime.eventTime(body, written + 40 * 60_000, utc))
        // written time is a week off the receive time (bad clock / typo) → keep the receive time
        val received = written + 7 * 86_400_000L
        assertEquals(received, SmsTime.eventTime(body, received, utc))
    }
}
