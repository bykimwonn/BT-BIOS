package com.btsoftware.bios.core.rules

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** A single matcher. */
@Serializable
data class Matcher(
    val kind: String, // regex | exact | prefix | suffix | contains
    val value: String,
    @SerialName("case_sensitive") val caseSensitive: Boolean = false,
)

/** A rule action. Unknown actions are rejected by RuleStore. */
@Serializable
data class RuleAction(
    val type: String,
    val provider: String? = null,
    val direction: String? = null,
    @SerialName("amount_group") val amountGroup: Int? = null,
    @SerialName("currency_group") val currencyGroup: Int? = null,
    @SerialName("reference_group") val referenceGroup: Int? = null,
    @SerialName("who_group") val whoGroup: Int? = null,
    @SerialName("what_group") val whatGroup: Int? = null,
    @SerialName("due_group") val dueGroup: Int? = null,
    val status: String? = null,
    val category: String? = null,
    val weight: Int? = null,
    @SerialName("template_id") val templateId: String? = null,
    val args: Map<String, String> = emptyMap(),
    val intent: String? = null,
    @SerialName("target_app") val targetApp: String? = null,
    val params: Map<String, JsonElement> = emptyMap(),
    val title: String? = null,
    val body: String? = null,
    val actions: List<String> = emptyList(),
    val source: String? = null,
    @SerialName("requires_confirmation") val requiresConfirmation: Boolean? = null,
    @SerialName("auto_confirm") val autoConfirm: Boolean? = null,
)

/** A rule document, matching docs/v3.0/schemas/rule.schema.json. */
@Serializable
data class Rule(
    @SerialName("rule_id") val ruleId: String,
    @SerialName("schema_version") val schemaVersion: Int,
    val ruleset: String,
    val priority: Int,
    val enabled: Boolean = true,
    @SerialName("source_refs") val sourceRefs: List<String> = emptyList(),
    @SerialName("source_packages") val sourcePackages: List<String> = emptyList(),
    @SerialName("event_types") val eventTypes: List<String> = emptyList(),
    @SerialName("sender_match") val senderMatch: Matcher? = null,
    @SerialName("title_match") val titleMatch: Matcher? = null,
    @SerialName("body_match") val bodyMatch: Matcher? = null,
    @SerialName("match_logic") val matchLogic: String = "all",
    val direction: String? = null,
    @SerialName("currency_hints") val currencyHints: List<String> = emptyList(),
    @SerialName("amount_class") val amountClass: String? = null,
    @SerialName("amount_value") val amountValue: Long? = null,
    @SerialName("amount_min") val amountMin: Long? = null,
    @SerialName("amount_max") val amountMax: Long? = null,
    val actions: List<RuleAction>,
    @SerialName("stop_on_match") val stopOnMatch: Boolean = true,
    @SerialName("requires_confirmation") val requiresConfirmation: Boolean = true,
    @SerialName("min_android_api") val minAndroidApi: Int? = null,
    @SerialName("required_permission") val requiredPermission: String? = null,
    @SerialName("defer_to_ai") val deferToAi: Boolean = false,
    val version: Int,
    val description: String,
)

/** Bounded task handed to the AI worker. */
data class AiTask(
    val kind: String,
    val promptContext: String,
    val maxInputTokens: Int = 1024,
    val maxOutputTokens: Int = 512,
)

/** Deterministic decision produced by the rule engine. */
sealed interface RuleDecision {
    data class Resolved(
        val rule: Rule,
        val additionalRules: List<Rule> = emptyList(),
        val deferredTask: AiTask? = null,
    ) : RuleDecision {
        val actions: List<RuleAction> get() = rule.actions
    }
    data object NoMatch : RuleDecision
    data class NeedsReview(val reason: String) : RuleDecision
    data class DeferredToAi(val task: AiTask) : RuleDecision
}

/** Everything evaluation needs, read once per event. No I/O occurs inside evaluation. */
data class EvaluationContext(
    val nowUtcMillis: Long,
    val androidApi: Int,
    val grantedPermissions: Set<String>,
    val resolvedSources: Map<String, String>, // verified package -> source id
    val featureFlags: Map<String, Boolean> = emptyMap(),
)
