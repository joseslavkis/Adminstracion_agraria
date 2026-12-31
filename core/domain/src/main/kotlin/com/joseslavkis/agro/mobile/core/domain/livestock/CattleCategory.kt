package com.joseslavkis.agro.mobile.core.domain.livestock

import java.util.UUID

enum class CattleCategory(
    val id: String,
) {
    COW("vacas"),
    HEIFER("vaquillonas"),
    STEER("novillos"),
    YOUNG_STEER("novillitos"),
    MALE_CALF("terneros"),
    FEMALE_CALF("terneras"),
    BULL("toros"),
    ;

    companion object {
        val ALL: Set<CattleCategory> = entries.toSet()

        fun fromId(raw: String): CattleCategory? = entries.firstOrNull { it.id == raw }
    }
}

@JvmInline
value class CattleOperationId private constructor(
    val value: String,
) {
    companion object {
        private const val MAX_LENGTH = 120

        fun parse(raw: String): CattleOperationId? =
            raw.trim().takeIf { it.isNotEmpty() && it.length <= MAX_LENGTH }?.let(::CattleOperationId)

        fun generate(): CattleOperationId = CattleOperationId(UUID.randomUUID().toString())
    }
}

enum class LivestockMovementType(
    val storageKey: String,
) {
    INITIAL_LOAD("initial_load"),
    ADDITION("addition"),
    TRANSFER("transfer"),
    RECLASSIFICATION("reclassification"),
    MORTALITY("mortality"),
    ADJUSTMENT("adjustment"),
    ;

    companion object {
        fun fromStorageKey(raw: String): LivestockMovementType? = entries.firstOrNull { it.storageKey == raw }
    }
}

fun parseCattleCount(raw: String): Long? {
    val digits = raw.trim()
    if (digits.isEmpty() || !digits.all { it in '0'..'9' }) return null
    return digits.toLongOrNull()?.takeIf { it >= 0L }
}
