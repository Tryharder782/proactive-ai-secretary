package ai.lifemanager.escalator.finance

import ai.lifemanager.escalator.net.dto.FinanceOverviewResponse
import ai.lifemanager.escalator.net.dto.FinanceTransactionItem
import androidx.compose.ui.graphics.Color
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

object FinanceFormatter {
    data class CategorySpec(
        val code: String,
        val labelRu: String,
        val color: Color,
        val isCredit: Boolean = false
    )

    val DEBIT_CATEGORIES: List<CategorySpec> = listOf(
        CategorySpec("food", "Еда и кофе", Color(0xFFF59E0B)),
        CategorySpec("transport", "Транспорт", Color(0xFF38BDF8)),
        CategorySpec("housing", "Жильё и счета", Color(0xFF818CF8)),
        CategorySpec("study_work", "Учёба и работа", Color(0xFFA78BFA)),
        CategorySpec("health_sport", "Здоровье и спорт", Color(0xFF10B981)),
        CategorySpec("fun_social", "Досуг и друзья", Color(0xFFFB7185)),
        CategorySpec("shopping", "Покупки", Color(0xFFFB923C)),
        CategorySpec("travel", "Поездки и планы", Color(0xFF2DD4BF)),
        CategorySpec("other", "Другое", Color(0xFF64748B))
    )

    val CREDIT_CATEGORIES: List<CategorySpec> = listOf(
        CategorySpec("work_freelance", "Фриланс и работа", Color(0xFF10B981), isCredit = true),
        CategorySpec("salary_stipend", "Зарплата и стипендия", Color(0xFF34D399), isCredit = true),
        CategorySpec("transfer_gift", "Перевод и подарок", Color(0xFF38BDF8), isCredit = true),
        CategorySpec("refund_other", "Возврат и прочее", Color(0xFF6EE7B7), isCredit = true)
    )

    val POPULAR_CURRENCIES: List<String> = listOf("JPY", "USD", "EUR", "KGS", "KZT", "RUB", "KRW", "GBP", "CNY")

    private val CATEGORY_MAP: Map<String, CategorySpec> =
        (DEBIT_CATEGORIES + CREDIT_CATEGORIES).associateBy { it.code }

    private val ZERO_DECIMAL_CURRENCIES = setOf("JPY", "KRW")

    private val RUSSIAN_MONTHS_SHORT = mapOf(
        1 to "янв",
        2 to "фев",
        3 to "мар",
        4 to "апр",
        5 to "мая",
        6 to "июн",
        7 to "июл",
        8 to "авг",
        9 to "сен",
        10 to "окт",
        11 to "ноя",
        12 to "дек"
    )

    private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")

    fun categoryLabel(code: String): String = CATEGORY_MAP[code]?.labelRu ?: "Другое"

    fun categoryColor(code: String): Color = CATEGORY_MAP[code]?.color ?: Color(0xFF64748B)

    fun formatMoney(amount: Double, currency: String, signed: Boolean = false): String {
        val cleanCurrency = currency.trim().uppercase().ifEmpty { "JPY" }
        val absVal = abs(amount)
        val noDecimals = cleanCurrency in ZERO_DECIMAL_CURRENCIES || abs(absVal - absVal.roundToLong()) < 0.005
        val pattern = if (noDecimals) "#,##0" else "#,##0.00"
        val symbols = DecimalFormatSymbols(Locale.US).apply {
            groupingSeparator = ' '
            decimalSeparator = '.'
        }
        val formatted = DecimalFormat(pattern, symbols).format(
            if (noDecimals) absVal.roundToLong() else absVal
        )
        val prefix = when {
            amount < -0.004 -> "−"
            signed && amount > 0.004 -> "+"
            else -> ""
        }
        return when (cleanCurrency) {
            "JPY" -> "${prefix}¥$formatted"
            "USD" -> "${prefix}\$$formatted"
            "EUR" -> "${prefix}€$formatted"
            "RUB" -> "$prefix$formatted ₽"
            "KZT" -> "$prefix$formatted ₸"
            "KGS" -> "$prefix$formatted сом"
            "KRW" -> "${prefix}₩$formatted"
            "GBP" -> "${prefix}£$formatted"
            "CNY" -> "${prefix}¥$formatted"
            else -> "$prefix$formatted $cleanCurrency"
        }
    }

    fun formatDayHeader(localIso: String, todayDate: LocalDate = LocalDate.now()): String {
        val parsed = runCatching { OffsetDateTime.parse(localIso).toLocalDate() }.getOrNull()
            ?: return localIso.take(10)
        return when (parsed) {
            todayDate -> "Сегодня"
            todayDate.minusDays(1) -> "Вчера"
            else -> "${parsed.dayOfMonth} ${RUSSIAN_MONTHS_SHORT[parsed.monthValue].orEmpty()}".trim()
        }
    }

    fun formatTime(localIso: String): String =
        runCatching { OffsetDateTime.parse(localIso).toLocalTime().format(TIME_FMT) }.getOrDefault("")

    fun heroTitle(overview: FinanceOverviewResponse): String = when {
        overview.heroMode == "budget_limit" && overview.heroAmountBase >= 0.0 -> "ОСТАТОК ЛИМИТА"
        overview.heroMode == "budget_limit" -> "ПЕРЕРАСХОД ЛИМИТА"
        overview.range == "week" -> "БАЛАНС ЗА НЕДЕЛЮ"
        else -> "БАЛАНС ЗА МЕСЯЦ"
    }

    fun heroSubtitle(overview: FinanceOverviewResponse): String = when {
        overview.heroMode == "budget_limit" && overview.heroAmountBase >= 0.0 -> {
            val pace = overview.dailySafePaceBase?.takeIf { it > 0.0 }
            if (pace != null) {
                "В плюсе · можно тратить ~${formatMoney(pace, overview.baseCurrency)} в день"
            } else {
                "В рамках заданного лимита"
            }
        }
        overview.heroMode == "budget_limit" -> {
            "Лимит ${formatMoney(overview.effectiveLimitBase ?: 0.0, overview.baseCurrency)} превышен"
        }
        overview.transactions.isEmpty() -> {
            "Пока пусто · запишите трату голосом или по фото чека"
        }
        overview.heroAmountBase >= 0.0 -> {
            "Доходы выше расходов · лимит можно задать в ⚙"
        }
        else -> {
            "Расходы превысили доходы · лимит можно задать в ⚙"
        }
    }

    fun sourceBadge(source: String): String? = when (source) {
        "receipt_photo" -> "по фото чека"
        else -> null
    }

    fun groupTransactionsByDay(
        transactions: List<FinanceTransactionItem>,
        todayDate: LocalDate = LocalDate.now()
    ): List<Pair<String, List<FinanceTransactionItem>>> {
        val grouped = LinkedHashMap<String, MutableList<FinanceTransactionItem>>()
        for (item in transactions) {
            val header = formatDayHeader(item.occurredAtLocalIso, todayDate)
            grouped.getOrPut(header) { mutableListOf() }.add(item)
        }
        return grouped.entries.map { it.key to it.value }
    }
}
