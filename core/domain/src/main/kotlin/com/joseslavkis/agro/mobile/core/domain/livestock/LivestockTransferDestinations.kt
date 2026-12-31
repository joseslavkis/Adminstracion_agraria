package com.joseslavkis.agro.mobile.core.domain.livestock

import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification

/**
 * A field paired with its livestock sectors that are valid bovine transfer destinations.
 *
 * The current [FieldSector] model has no archived flag, so no archived-sector filter applies.
 */
data class TransferFieldOption(
    val field: Field,
    val sectors: List<FieldSector>,
) {
    init {
        require(field.activities.livestock) { "Transfer destinations require a livestock field" }
        require(sectors.isNotEmpty()) { "Transfer destinations require at least one livestock sector" }
        require(
            sectors.all { sector ->
                sector.fieldId == field.id && sector.classification == SectorClassification.LIVESTOCK
            },
        ) {
            "Transfer sectors must be livestock sectors of their option field"
        }
    }
}

/** Bovine transfer destinations grouped by same-field sectors and eligible other fields. */
data class TransferDestinationOptions(
    val sameFieldSectors: List<FieldSector>,
    val otherFieldOptions: List<TransferFieldOption>,
) {
    val canTransferWithinField: Boolean
        get() = sameFieldSectors.isNotEmpty()

    val canTransferToOtherField: Boolean
        get() = otherFieldOptions.isNotEmpty()

    val hasAnyDestination: Boolean
        get() = canTransferWithinField || canTransferToOtherField
}

/**
 * Livestock sectors of [field] eligible as destinations, preserving input order.
 *
 * Returns an empty list when the field does not allow livestock activity.
 */
fun eligibleLivestockSectors(
    field: Field,
    sectors: List<FieldSector>,
): List<FieldSector> =
    if (field.activities.livestock) {
        sectors.filter { sector ->
            sector.fieldId == field.id && sector.classification == SectorClassification.LIVESTOCK
        }
    } else {
        emptyList()
    }

/**
 * Computes bovine transfer destinations for [originSector].
 *
 * Only livestock-capable fields and `LIVESTOCK` sectors are eligible; [originSector] is always
 * excluded from `sameFieldSectors`. If the origin field is missing from [fields] or does not allow
 * livestock activity, no destination is offered. Archived sectors do not exist in the current
 * `FieldSector` model, so none are filtered. Input order of [fields] and [allSectors] is preserved,
 * keeping UI ordering aligned with existing field and sector queries.
 */
fun transferDestinationOptions(
    originSector: FieldSector,
    fields: List<Field>,
    allSectors: List<FieldSector>,
): TransferDestinationOptions {
    val originField = fields.firstOrNull { it.id == originSector.fieldId }
    if (originField == null || !originField.activities.livestock) {
        return TransferDestinationOptions(emptyList(), emptyList())
    }
    val sameFieldSectors =
        eligibleLivestockSectors(originField, allSectors).filter { it.id != originSector.id }
    val otherFieldOptions =
        fields
            .filter { it.id != originField.id && it.activities.livestock }
            .mapNotNull { field ->
                eligibleLivestockSectors(field, allSectors)
                    .takeIf { it.isNotEmpty() }
                    ?.let { TransferFieldOption(field, it) }
            }
    return TransferDestinationOptions(sameFieldSectors, otherFieldOptions)
}
