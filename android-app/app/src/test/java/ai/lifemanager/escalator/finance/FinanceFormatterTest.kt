package ai.lifemanager.escalator.finance

import ai.lifemanager.escalator.net.dto.FinanceOverviewResponse
import ai.lifemanager.escalator.net.dto.FinanceSettingsResponse
import ai.lifemanager.escalator.net.dto.FinanceTransactionItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FinanceFormatterTest {

    private fun sampleTx(kind: String = "debit") = FinanceTransactionItem(
        id = "00000000-0000-0000-0000-000000000001",
        kind = kind,
        category = if (kind == "credit") "work_freelance" else "food",
        categoryLabelRu = if (kind == "credit") "Фриланс и работа" else "Еда и кофе",
        title = if (kind == "credit") "Фриланс" else "Рамен",
        amount = 1200.0,
        currency = "JPY",
        baseAmount = 1200.0,
        baseCurrency = "JPY",
        fxRate = 1.0,
        fxSource = "identity",
        occurredAtLocalIso = "2026-12-02T14:20+09:00"
    )

    @Test
    fun formatMoney_formatsMultipleCurrenciesAndSignsCleanly() {
        assertEquals("¥12 400", FinanceFormatter.formatMoney(12400.0, "JPY"))
        assertEquals("+¥12 400", FinanceFormatter.formatMoney(12400.0, "JPY", signed = true))
        assertEquals("−¥480", FinanceFormatter.formatMoney(-480.0, "JPY", signed = true))
        assertEquals("$45.50", FinanceFormatter.formatMoney(45.5, "USD"))
        assertEquals("1 200 сом", FinanceFormatter.formatMoney(1200.0, "KGS"))
        assertEquals("5 400 ₸", FinanceFormatter.formatMoney(5400.0, "KZT"))
        assertEquals("1 800 ₽", FinanceFormatter.formatMoney(1800.0, "RUB"))
    }

    @Test
    fun formatDayHeader_groupsTodayYesterdayAndOlderDates() {
        val today = LocalDate.of(2026, 12, 2)
        assertEquals("Сегодня", FinanceFormatter.formatDayHeader("2026-12-02T14:20+09:00", today))
        assertEquals("Вчера", FinanceFormatter.formatDayHeader("2026-12-01T09:15+09:00", today))
        assertEquals("28 ноя", FinanceFormatter.formatDayHeader("2026-11-28T20:00+09:00", today))
    }

    @Test
    fun heroSubtitle_reflectsSurplusOverspendAndNetBalanceModes() {
        val surplus = FinanceOverviewResponse(
            timezone = "Asia/Tokyo",
            range = "month",
            periodLabelRu = "Декабрь 2026",
            generatedAtLocalIso = "2026-12-02T14:20+09:00",
            baseCurrency = "JPY",
            heroMode = "budget_limit",
            heroAmountBase = 30000.0,
            effectiveLimitBase = 50000.0,
            dailySafePaceBase = 1500.0,
            settings = FinanceSettingsResponse("JPY", 50000.0, false),
            transactions = listOf(sampleTx())
        )
        assertTrue(FinanceFormatter.heroSubtitle(surplus).contains("¥1 500 в день"))

        val overspend = surplus.copy(heroAmountBase = -3500.0, dailySafePaceBase = 0.0)
        assertTrue(FinanceFormatter.heroSubtitle(overspend).contains("превышен"))

        val netBalance = surplus.copy(
            heroMode = "net_balance",
            heroAmountBase = 18000.0,
            effectiveLimitBase = null,
            dailySafePaceBase = null
        )
        assertTrue(FinanceFormatter.heroSubtitle(netBalance).contains("Доходы выше расходов"))
    }
}
