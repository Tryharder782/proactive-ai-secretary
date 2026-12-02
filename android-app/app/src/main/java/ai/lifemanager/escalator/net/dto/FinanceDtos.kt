package ai.lifemanager.escalator.net.dto

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Immutable
@Serializable
data class FinanceSettingsResponse(
    @SerialName("base_currency") val baseCurrency: String,
    @SerialName("monthly_spending_limit") val monthlySpendingLimit: Double? = null,
    @SerialName("nightly_advice_enabled") val nightlyAdviceEnabled: Boolean = false
)

@Immutable
@Serializable
data class FinanceSettingsUpdateRequest(
    @SerialName("base_currency") val baseCurrency: String? = null,
    @SerialName("monthly_spending_limit") val monthlySpendingLimit: Double? = null,
    @SerialName("clear_monthly_limit") val clearMonthlyLimit: Boolean = false,
    @SerialName("nightly_advice_enabled") val nightlyAdviceEnabled: Boolean? = null
)

@Immutable
@Serializable
data class FinanceTransactionCreateRequest(
    val kind: String = "debit",
    val category: String? = null,
    val title: String,
    val amount: Double,
    val currency: String? = null,
    val note: String? = null,
    @SerialName("occurred_at_iso") val occurredAtIso: String? = null
)

@Immutable
@Serializable
data class FinanceTransactionUpdateRequest(
    val kind: String? = null,
    val category: String? = null,
    val title: String? = null,
    val amount: Double? = null,
    val currency: String? = null,
    val note: String? = null,
    @SerialName("occurred_at_iso") val occurredAtIso: String? = null
)

@Immutable
@Serializable
data class FinanceCategoryBreakdownItem(
    val category: String,
    @SerialName("label_ru") val labelRu: String,
    @SerialName("amount_base") val amountBase: Double,
    @SerialName("tx_count") val txCount: Int,
    @SerialName("share_pct") val sharePct: Double
)

@Immutable
@Serializable
data class FinanceTransactionItem(
    val id: String,
    val kind: String,
    val category: String,
    @SerialName("category_label_ru") val categoryLabelRu: String,
    val title: String,
    val amount: Double,
    val currency: String,
    @SerialName("base_amount") val baseAmount: Double,
    @SerialName("base_currency") val baseCurrency: String,
    @SerialName("fx_rate") val fxRate: Double,
    @SerialName("fx_source") val fxSource: String,
    val note: String = "",
    val source: String = "assistant",
    @SerialName("occurred_at_local_iso") val occurredAtLocalIso: String
)

@Immutable
@Serializable
data class FinanceOverviewResponse(
    val timezone: String,
    val range: String,
    @SerialName("period_label_ru") val periodLabelRu: String,
    @SerialName("generated_at_local_iso") val generatedAtLocalIso: String,
    @SerialName("base_currency") val baseCurrency: String,
    @SerialName("hero_mode") val heroMode: String,
    @SerialName("hero_amount_base") val heroAmountBase: Double,
    @SerialName("effective_limit_base") val effectiveLimitBase: Double? = null,
    @SerialName("reserved_plans_base") val reservedPlansBase: Double = 0.0,
    @SerialName("total_income_base") val totalIncomeBase: Double = 0.0,
    @SerialName("total_expense_base") val totalExpenseBase: Double = 0.0,
    @SerialName("net_balance_base") val netBalanceBase: Double = 0.0,
    @SerialName("spent_fraction") val spentFraction: Double? = null,
    @SerialName("elapsed_fraction") val elapsedFraction: Double = 0.0,
    @SerialName("days_left") val daysLeft: Int = 1,
    @SerialName("daily_safe_pace_base") val dailySafePaceBase: Double? = null,
    val settings: FinanceSettingsResponse,
    @SerialName("expense_categories") val expenseCategories: List<FinanceCategoryBreakdownItem> = emptyList(),
    @SerialName("income_categories") val incomeCategories: List<FinanceCategoryBreakdownItem> = emptyList(),
    val transactions: List<FinanceTransactionItem> = emptyList()
)

@Immutable
@Serializable
data class FinanceDeleteResponse(
    val id: String,
    val deleted: Boolean = true
)
