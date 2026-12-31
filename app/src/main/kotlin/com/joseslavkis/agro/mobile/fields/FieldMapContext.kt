package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector

/** Read-only field and sector context drawn beneath an editing draft. */
internal data class FieldMapContext(
    val boundary: FieldBoundary,
    val sectors: List<FieldSector>,
)
