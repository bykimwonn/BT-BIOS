package com.btsoftware.bios.core.rules

import android.content.Context
import com.btsoftware.bios.core.data.RuleOverrideEntity
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Loads default rules, user rules, and overrides atomically. A validation
 * failure leaves the previous known-good rule set active.
 */
class RuleStore(
    private val context: Context,
    private val sources: NotificationSourceRepository,
) {
    private val json = Json {
        ignoreUnknownKeys = false
        coerceInputValues = false
        encodeDefaults = true
    }
    private val ruleListSerializer = ListSerializer(Rule.serializer())
    private val actionListSerializer = ListSerializer(RuleAction.serializer())

    @Volatile
    private var active: List<Rule> = emptyList()

    fun current(): List<Rule> = active

    fun reload(overrides: List<RuleOverrideEntity> = emptyList()): Result<List<Rule>> = runCatching {
        val config = sources.load()
        val defaults = loadDefaults()
        val userRules = loadUserRules()
        val withOverrides = applyOverrides(defaults + userRules, overrides)
        validate(withOverrides)
        val resolved = withOverrides.map { disableUnresolvedSources(it, config) }
        active = resolved
        resolved
    }

    private fun loadDefaults(): List<Rule> {
        val names = context.assets.list("rules")?.filter { it.endsWith(".json") }?.sorted()
            ?: throw IllegalStateException("Default rule directory is missing")
        require(names.isNotEmpty()) { "No default rules found" }
        return names.map { name ->
            context.assets.open("rules/$name").bufferedReader().use { it.readText() }
                .let { json.decodeFromString(Rule.serializer(), it) }
        }
    }

    private fun loadUserRules(): List<Rule> {
        val dir = File(context.filesDir, "rules/user")
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles { f -> f.extension == "json" }?.sortedBy { it.name }?.map { f ->
            json.decodeFromString(Rule.serializer(), f.readText())
        } ?: emptyList()
    }

    private fun applyOverrides(rules: List<Rule>, overrides: List<RuleOverrideEntity>): List<Rule> {
        if (overrides.isEmpty()) return rules
        val byId = overrides.associateBy { it.ruleId }
        return rules.map { rule ->
            val override = byId[rule.ruleId] ?: return@map rule
            rule.copy(
                enabled = override.enabled,
                priority = override.priority ?: rule.priority,
                actions = override.actionsJson?.let {
                    // A malformed override is a reload failure, not a silent
                    // fallback to different rule behavior.
                    json.decodeFromString(actionListSerializer, it)
                } ?: rule.actions,
            )
        }
    }

    private fun validate(rules: List<Rule>) {
        val ids = mutableSetOf<String>()
        rules.forEach { rule ->
            require(RULE_ID.matches(rule.ruleId)) { "Unsafe rule_id: ${rule.ruleId}" }
            require(ids.add(rule.ruleId)) { "Duplicate rule_id: ${rule.ruleId}" }
            require(rule.ruleset == "default" || rule.ruleset == "user" || rule.ruleset == "experimental" || rule.ruleset.startsWith("bt:")) {
                "Invalid ruleset"
            }
            require(rule.matchLogic in setOf("all", "any")) { "Invalid match_logic" }
            require(rule.sourceRefs.all { it.matches(Regex("^@[a-z0-9_]{1,80}$")) }) {
                "Invalid source reference in ${rule.ruleId}"
            }
            require(rule.actions.isNotEmpty() || rule.deferToAi) {
                "Rule ${rule.ruleId} has no actions; an AI-only rule must declare defer_to_ai"
            }
            require(rule.actions.all { it.type in ALLOWED_ACTIONS }) {
                "Rule ${rule.ruleId} has an unknown or disabled action"
            }
            // Learning and other deterministic actions win. An AI-only rule
            // must therefore have an empty action list; it is resolved by the
            // bounded DeferredToAi branch instead of silently dropping work.
            require(!rule.deferToAi || rule.actions.isEmpty()) {
                "defer_to_ai requires an AI-only rule with no deterministic actions"
            }
            rule.actions.forEach { action ->
                listOfNotNull(action.amountGroup, action.currencyGroup, action.referenceGroup,
                    action.whoGroup, action.whatGroup, action.dueGroup).forEach { group ->
                    require(group >= 0) { "Capture group indexes cannot be negative" }
                }
                require(action.weight == null || action.weight in 1..100) {
                    "Learning weight must be in 1..100"
                }
                if (action.type == "ledger_entry") {
                    require(action.direction in setOf("credit", "debit", "CREDIT", "DEBIT") &&
                        action.amountGroup != null && action.currencyGroup != null) {
                        "Financial rules require CREDIT/DEBIT and amount/currency captures"
                    }
                }
            }
            listOfNotNull(rule.senderMatch, rule.titleMatch, rule.bodyMatch).forEach { matcher ->
                require(matcher.kind in setOf("regex", "exact", "prefix", "suffix", "contains")) {
                    "Invalid matcher kind in ${rule.ruleId}"
                }
            }
            listOfNotNull(rule.senderMatch, rule.titleMatch, rule.bodyMatch).forEach { matcher ->
                if (matcher.kind == "regex") {
                    try {
                        RegexSafety.validate(matcher.value)
                        Regex(matcher.value)
                    } catch (e: Exception) {
                        throw IllegalArgumentException("Unsafe regex in ${rule.ruleId}: ${e.message}", e)
                    }
                } else {
                    require(matcher.value.length <= 2_048) { "Regex is too large" }
                }
            }
        }
    }

    /** A rule with an unresolved source is disabled, never matched to a wrong package. */
    private fun disableUnresolvedSources(rule: Rule, config: NotificationSourceConfig): Rule {
        val verified = sources.resolvedSources(config)
        val unresolvedRefs = rule.sourceRefs.any { ref ->
            val id = ref.removePrefix("@")
            verified.values.none { it == id }
        }
        val unresolvedPackages = rule.sourcePackages.any { it !in verified.keys }
        return if (unresolvedRefs || unresolvedPackages) rule.copy(enabled = false) else rule
    }

    fun saveUserRule(rule: Rule): Result<Unit> = runCatching {
        validate(listOf(rule))
        val dir = File(context.filesDir, "rules/user").apply { mkdirs() }
        val file = File(dir, rule.ruleId + ".json")
        file.writeText(json.encodeToString(Rule.serializer(), rule))
        reload()
    }

    fun exportActive(): String = json.encodeToString(ruleListSerializer, active)

    companion object {
        val ALLOWED_ACTIONS = setOf(
            "ledger_entry", "commitment_create", "habit_signal",
            "notification_hud", "noop_learn",
        )
        private val RULE_ID = Regex("^[A-Za-z0-9_-]{1,128}$")
    }
}
