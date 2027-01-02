package com.joseslavkis.agro.mobile.core.domain.livestock

import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification

/** Active destinations, or a whole field that requires confirmation before it can become a destination. */
data class TransferFieldOption(
    val field: Field,
    val sectors: List<FieldSector>,
) {
    init {
        require(field.activities.livestock) { "Transfer destinations require a livestock field" }
        require(sectors.isNotEmpty() || field.canUseWholeFieldForLivestock(hasActiveSectors = false)) {
            "Transfer destinations require active livestock sectors or a livestock-only perimeter"
        }
        require(
            sectors.all { sector ->
                sector.fieldId == field.id &&
                    sector.classification == SectorClassification.LIVESTOCK &&
                    !sector.archived
            },
        ) {
            "Transfer sectors must be active livestock sectors of their option field"
        }
    }

    val requiresWholeFieldConfirmation: Boolean get() = sectors.isEmpty()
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
 * Active livestock sectors of [field] eligible as destinations, preserving input order.
 *
 * Archived sectors are historical records and are never offered as destinations. Returns an empty list when the
 * field does not allow livestock activity.
 */
fun eligibleLivestockSectors(
    field: Field,
    sectors: List<FieldSector>,
): List<FieldSector> =
    if (field.activities.livestock) {
        sectors.filter { sector ->
            sector.fieldId == field.id &&
                sector.classification == SectorClassification.LIVESTOCK &&
                !sector.archived
        }
    } else {
        emptyList()
    }

/**
 * Computes bovine transfer destinations for [originSector].
 *
 * A livestock-only field with a perimeter and no active sectors is offered for explicit confirmation.
 * Otherwise only active `LIVESTOCK` sectors are eligible; [originSector] is always excluded from
 * `sameFieldSectors` and an archived origin cannot transfer, so it receives no destination. If the origin field is
 * missing from [fields] or does not allow livestock activity, no destination is offered. Input order of [fields] and
 * [allSectors] is preserved, keeping UI ordering aligned with existing field and sector queries.
 */
fun transferDestinationOptions(
    originSector: FieldSector,
    fields: List<Field>,
    allSectors: List<FieldSector>,
): TransferDestinationOptions {
    val originField = fields.firstOrNull { it.id == originSector.fieldId }
    if (originField == null || !originField.activities.livestock || originSector.archived) {
        return TransferDestinationOptions(emptyList(), emptyList())
    }
    val sameFieldSectors =
        eligibleLivestockSectors(originField, allSectors).filter { it.id != originSector.id }
    val otherFieldOptions =
        fields
            .filter { it.id != originField.id && it.activities.livestock }
            .mapNotNull { field ->
                val eligible = eligibleLivestockSectors(field, allSectors)
                if (eligible.isNotEmpty() || field.canUseWholeFieldForLivestock(allSectors)) {
                    TransferFieldOption(field, eligible)
                } else {
                    null
                }
            }
    return TransferDestinationOptions(sameFieldSectors, otherFieldOptions)
}
