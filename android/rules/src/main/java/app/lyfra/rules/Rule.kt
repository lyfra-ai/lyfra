package app.lyfra.rules

import app.lyfra.core.data.entity.TxnEntity
import app.lyfra.insights.LifeData

/** When a rule is evaluated. Rules run only when one of their triggers fires (spec 6). */
enum class Trigger { HOURLY, SCREEN_ON, TXN }

data class Nudge(val title: String, val body: String, val data: Map<String, String> = emptyMap())

class RuleContext(
    val now: Long,
    val trigger: Trigger,
    val data: LifeData,
    /** User-tunable value for this rule (falls back to the rule's default). */
    val threshold: Double?,
    /** The transaction that triggered a TXN rule. */
    val txn: TxnEntity? = null,
    val officeDays: Set<Int> = emptySet(),
)

interface Rule {
    val id: String
    val name: String
    val description: String
    val triggers: Set<Trigger>
    val cooldownMs: Long
    val defaultEnabled: Boolean get() = true
    /** Runs even during quiet hours (the wind-down nudge exists for late evenings). */
    val quietExempt: Boolean get() = false
    val defaultThreshold: Double? get() = null
    val thresholdLabel: String? get() = null

    suspend fun evaluate(ctx: RuleContext): Nudge?
}
