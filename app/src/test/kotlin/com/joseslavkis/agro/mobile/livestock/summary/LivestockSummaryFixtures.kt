package com.joseslavkis.agro.mobile.livestock.summary

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.SectorLivestockStock
import java.time.Instant

internal val summaryAt: Instant = Instant.parse("2026-12-31T12:00:00Z")

internal fun summaryFieldId(raw: String): FieldId = requireNotNull(FieldId.parse(raw))

internal fun summarySectorId(raw: String): SectorId = requireNotNull(SectorId.parse(raw))

internal fun summaryGeometry(size: Double): SectorGeometry =
    requireNotNull(
        SectorGeometry.create(
            listOf(
                SectorPolygon(
                    listOf(
                        GeoPoint(-34.0, -58.0),
                        GeoPoint(-34.0, -58.0 + size),
                        GeoPoint(-34.0 + size, -58.0 + size),
                        GeoPoint(-34.0 + size, -58.0),
                    ),
                ),
            ),
        ),
    )

internal fun summarySector(
    id: String,
    fieldId: FieldId,
    classification: SectorClassification = SectorClassification.LIVESTOCK,
    name: String? = "Sector $id",
    size: Double = 0.003,
): FieldSector =
    FieldSector(
        id = summarySectorId(id),
        fieldId = fieldId,
        classification = classification,
        name = name?.let(SectorName::parse),
        geometry = summaryGeometry(size),
        createdAt = summaryAt,
        modifiedAt = summaryAt,
    )

internal fun summaryStock(
    sector: FieldSector,
    vararg heads: Pair<CattleCategory, Long>,
    baseline: Boolean = true,
): SectorLivestockStock =
    SectorLivestockStock(
        sectorId = sector.id,
        fieldId = sector.fieldId,
        totals = heads.toMap(),
        knownCategories = heads.map { it.first }.toSet(),
        hasBaseline = baseline,
    )

internal val SectorStockRow.head: Long?
    get() = stock?.takeIf { it.hasHistory }?.totalHead
