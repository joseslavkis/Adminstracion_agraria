package com.joseslavkis.agro.mobile.core.domain.livestock

import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName

/** Confirmed perimeter; an intervening perimeter edit requires a new confirmation. */
data class WholeFieldLivestockLocation(
    val fieldId: FieldId,
    val perimeter: FieldBoundary,
    val name: SectorName,
)

fun Field.canUseWholeFieldForLivestock(hasActiveSectors: Boolean): Boolean =
    activities.classification == FieldClassification.LIVESTOCK && boundary != null && !hasActiveSectors

fun Field.canUseWholeFieldForLivestock(sectors: List<FieldSector>): Boolean =
    canUseWholeFieldForLivestock(sectors.any { it.fieldId == id && !it.archived })

interface WholeFieldLivestockRepository : LivestockRepository {
    /** Creates or transfers into an explicitly confirmed location only if the ledger command succeeds. */
    suspend fun recordWithWholeField(
        command: LivestockCommand,
        location: WholeFieldLivestockLocation,
    ): LivestockWriteResult
}
