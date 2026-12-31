@file:Suppress("TooManyFunctions") // Small formatting helpers stay together with the history card model.

package com.joseslavkis.agro.mobile.livestock.history

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockEntry
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

internal const val NO_SECTOR = "Sector sin nombre"
private val historyDateFormat = DateTimeFormatter.ofPattern("d/M/yyyy", Locale.forLanguageTag("es-AR"))
private val OPERATION_TITLES =
    mapOf(
        LivestockMovementType.INITIAL_LOAD to "Carga inicial",
        LivestockMovementType.ADDITION to "Incorporación",
        LivestockMovementType.TRANSFER to "Traslado",
        LivestockMovementType.RECLASSIFICATION to "Reclasificación",
        LivestockMovementType.MORTALITY to "Mortandad",
        LivestockMovementType.ADJUSTMENT to "Ajuste de recuento",
    )

fun historyDateLabel(date: LocalDate): String = date.format(historyDateFormat)

@Suppress("LongMethod", "CyclomaticComplexMethod", "ReturnCount")
internal fun describeOperation(
    operation: LivestockOperation,
    scope: LivestockHistoryScope,
    names: HistoryNames,
): HistoryOperationCard {
    val entries = operation.entries
    val noun = { category: CattleCategory, head: Long ->
        if (head == 1L) category.id.dropLast(1) else category.id
    }
    val place = { fieldId: FieldId, sectorId: SectorId ->
        "${names.fieldNames[fieldId] ?: "Campo sin nombre"} · ${names.sectorNames[sectorId] ?: NO_SECTOR}"
    }
    val locations = entries.map { place(it.fieldId, it.sectorId) }.distinct()
    val title =
        if (operation.type == LivestockMovementType.ADJUSTMENT && operation.correctsOperationId != null) {
            "Corrección"
        } else {
            OPERATION_TITLES.getValue(operation.type)
        }
    val base =
        HistoryOperationCard(
            operation.id,
            historyDateLabel(operation.effectiveOn),
            title,
            if (locations.isEmpty()) null else locations.joinToString(" y "),
            correctsOperationId = operation.correctsOperationId,
            canCorrect = entries.isNotEmpty(),
        )
    val moved =
        CattleCategory.entries.mapNotNull { category ->
            val rows = entries.filter { it.category == category }
            val positive = rows.filter { it.deltaHead > 0L }.sumOf { it.deltaHead }
            val negative = -rows.filter { it.deltaHead < 0L }.sumOf { it.deltaHead }
            (if (positive > 0L) positive else negative).takeIf { it > 0L }?.let { category to it }
        }
    val movedText = { head: Long -> "$head ${if (head == 1L) "cabeza" else "cabezas"}" }
    if (operation.type == LivestockMovementType.TRANSFER) {
        val origin = entries.firstOrNull { it.deltaHead < 0L }?.let { it.fieldId to it.sectorId }
        val destination = entries.firstOrNull { it.deltaHead > 0L }?.let { it.fieldId to it.sectorId }
        val heads = movedText(moved.sumOf { it.second })
        val sector = scope as? LivestockHistoryScope.SectorScope
        val field = scope as? LivestockHistoryScope.FieldScope
        val direction =
            when {
                sector != null && origin?.second == sector.sectorId -> "Salen $heads"
                sector != null && destination?.second == sector.sectorId -> "Entran $heads"
                field == null -> null
                origin?.first == field.fieldId && destination?.first == field.fieldId -> "Sin cambios en el campo"
                origin?.first == field.fieldId -> "Salen $heads del campo"
                destination?.first == field.fieldId -> "Entran $heads al campo"
                else -> null
            }
        val legs = listOfNotNull(origin, destination).map { place(it.first, it.second) }
        return base.copy(
            location = legs.joinToString(" → ").ifEmpty { null },
            direction = direction,
            quantities = moved.map { (category, head) -> "$head ${noun(category, head)}" },
        )
    }
    if (operation.type == LivestockMovementType.RECLASSIFICATION) {
        val from = entries.firstOrNull { it.deltaHead < 0L }
        val to = entries.firstOrNull { it.deltaHead > 0L }
        if (from == null || to == null) return base
        val head = abs(from.deltaHead)
        return base.copy(quantities = listOf("$head ${noun(from.category, head)} → ${noun(to.category, head)}"))
    }
    val deltas =
        CattleCategory.entries.mapNotNull { category ->
            val sum = entries.filter { it.category == category }.sumOf { it.deltaHead }
            sum.takeIf { it != 0L }?.let { category to it }
        }
    val across = entries.map { it.sectorId }.distinct().size > 1
    val adjustment = operation.type == LivestockMovementType.ADJUSTMENT
    val quantities =
        if (adjustment && across) {
            moved.map { (category, head) -> "$head ${noun(category, head)}" }
        } else {
            deltas.map { (category, delta) ->
                val amount = abs(delta)
                val sign = if (adjustment) (if (delta > 0L) "+" else "-") else ""
                "$sign$amount ${noun(category, amount)}"
            }
        }
    val total = if (adjustment && across) moved.sumOf { it.second } else deltas.sumOf { abs(it.second) }
    val summary =
        when {
            total != 0L -> "Total: ${movedText(total)}"
            operation.type == LivestockMovementType.INITIAL_LOAD -> "Sin existencias cargadas."
            else -> "Sin cambios de existencias."
        }
    return base.copy(summary = summary, quantities = quantities)
}
