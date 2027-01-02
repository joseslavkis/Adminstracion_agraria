package com.joseslavkis.agro.mobile.core.data.livestock

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.FieldEntity
import com.joseslavkis.agro.mobile.core.data.fields.FieldSectorEntity
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.DailyLivestockDelta
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import java.security.MessageDigest
import java.time.LocalDate
import kotlin.random.Random
import kotlin.test.assertTrue

internal val PERF_TODAY: LocalDate = LocalDate.of(2026, 12, 30)
internal val PERF_START_DAY: LocalDate = PERF_TODAY.minusDays(1459)
internal const val PERF_DAYS: Int = 1460
internal const val PERF_SEED: Int = 20260101
internal const val PERF_OPERATIONS_PER_DAY: Int = 3
internal const val PERF_INTERNAL_TRANSFER_DAY: Int = 60
internal const val PERF_DRAIN_DAY: Int = 500
internal const val PERF_INTERNAL_TRANSFER_ID: String = "perf-op-internal-f1"
internal const val PERF_DRAINED_OPERATION_ID: String = "perf-op-drain-drained"

internal val PERF_FIELDS: List<String> = listOf("perf-f1", "perf-f2", "perf-f3", "perf-f4", "perf-f5")
internal val PERF_MAIN_SECTORS: List<String> =
    PERF_FIELDS.flatMap { fieldId -> (1..7).map { index -> "$fieldId-s$index" } }
internal const val PERF_ZERO_SECTOR: String = "perf-f1-s-zero"
internal const val PERF_EMPTY_SECTOR: String = "perf-f1-s-empty"
internal const val PERF_DRAINED_SECTOR: String = "perf-f2-s-drained"
internal const val PERF_EMPTY_FIELD: String = "perf-f-empty"
internal const val PERF_AGRI_FIELD: String = "perf-f-agri"
internal const val PERF_REPO_INIT_SECTOR: String = "perf-f1-s-repo-init"
internal const val PERF_REPO_TARGET_SECTOR: String = "perf-f1-s-repo-target"
internal const val PERF_INTERNAL_TRANSFER_FROM: String = "perf-f1-s1"
internal const val PERF_INTERNAL_TRANSFER_TO: String = "perf-f1-s2"

private const val PERF_SECTOR_GEOMETRY_GEOJSON =
    """{"type":"MultiPolygon","coordinates":[""" +
        """[[[-58.28,-37.82],[-58.27,-37.82],[-58.27,-37.81],[-58.28,-37.82]]]]}"""

internal fun perfFieldEntity(
    id: String,
    livestock: Boolean = true,
): FieldEntity =
    FieldEntity(
        id = id,
        name = "Perf field $id",
        areaSquareMeters = 900_000L,
        agriculture = true,
        livestock = livestock,
        createdAtSeconds = 1_700_000_000L,
        createdAtNanos = 123,
        modifiedAtSeconds = 1_700_000_000L,
        modifiedAtNanos = 123,
        boundaryGeoJson = null,
    )

internal fun perfSectorEntity(
    id: String,
    fieldId: String,
    classification: String = "LIVESTOCK",
): FieldSectorEntity =
    FieldSectorEntity(
        id = id,
        fieldId = fieldId,
        classification = classification,
        name = null,
        geometryGeoJson = PERF_SECTOR_GEOMETRY_GEOJSON,
        createdAtSeconds = 1_700_000_000L,
        createdAtNanos = 123,
        modifiedAtSeconds = 1_700_000_000L,
        modifiedAtNanos = 123,
    )

internal suspend fun seedPerfBase(database: AgroDatabase) {
    val fields =
        PERF_FIELDS.map { perfFieldEntity(it) } +
            perfFieldEntity(PERF_EMPTY_FIELD) +
            perfFieldEntity(PERF_AGRI_FIELD, livestock = false)
    val sectors =
        buildList {
            PERF_MAIN_SECTORS.forEach { add(perfSectorEntity(it, sectorFieldId(it))) }
            add(perfSectorEntity(PERF_ZERO_SECTOR, "perf-f1"))
            add(perfSectorEntity(PERF_EMPTY_SECTOR, "perf-f1"))
            add(perfSectorEntity(PERF_DRAINED_SECTOR, "perf-f2"))
            add(perfSectorEntity("$PERF_EMPTY_FIELD-s1", PERF_EMPTY_FIELD))
            add(perfSectorEntity("$PERF_AGRI_FIELD-s1", PERF_AGRI_FIELD, classification = "AGRICULTURAL"))
            add(perfSectorEntity("$PERF_AGRI_FIELD-s2", PERF_AGRI_FIELD, classification = "NON_PRODUCTIVE"))
            add(perfSectorEntity(PERF_REPO_INIT_SECTOR, "perf-f1"))
            add(perfSectorEntity(PERF_REPO_TARGET_SECTOR, "perf-f1"))
        }
    database.withTransaction {
        val fieldDao = database.fieldDao()
        fields.forEach { fieldDao.insert(it) }
        val sectorDao = database.fieldSectorDao()
        sectors.forEach { sectorDao.insert(it) }
    }
}

internal fun sectorFieldId(sectorId: String): String =
    PERF_FIELDS.firstOrNull { sectorId.startsWith("$it-") } ?: error("Unknown perf sector $sectorId")

internal data class PerfEntryDraft(
    val sectorId: String,
    val category: CattleCategory,
    val deltaHead: Long,
)

internal data class PerfOperation(
    val operation: LivestockOperationEntity,
    val entries: List<LivestockEntryEntity>,
)

internal data class PerfDataset(
    val operations: List<PerfOperation>,
    val internalTransferId: String,
    val internalTransferDay: LocalDate,
    val internalTransferFrom: String,
    val internalTransferTo: String,
    val drainedSectorId: String,
    val zeroSectorId: String,
    val entryCount: Int,
) {
    val operationCount: Int get() = operations.size
}

private class PerfLedgerWriter(
    private val fieldBySector: Map<String, String>,
    private val startDay: LocalDate,
) {
    val operations = mutableListOf<PerfOperation>()
    val stock = mutableMapOf<Pair<String, String>, Long>()
    var sequence = 0L
        private set

    private val recordedBaseSeconds = 1_800_000_000L

    fun append(
        kind: LivestockMovementType,
        on: LocalDate,
        drafts: List<PerfEntryDraft>,
        observation: String? = null,
        fixedId: String? = null,
    ): PerfOperation {
        require(drafts.isNotEmpty()) { "Perf operation must have entries" }
        sequence += 1
        val id = fixedId ?: "perf-op-${sequence.toString().padStart(5, '0')}"
        val operation =
            LivestockOperationEntity(
                id = id,
                kind = kind.storageKey,
                effectiveOn = on.toEpochDay(),
                sequenceOrder = sequence,
                recordedAtSeconds = recordedBaseSeconds + sequence,
                recordedAtNanos = 123_456_789,
                observation = observation,
                correctsOperationId = null,
                payloadDigest = MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8)),
            )
        val entries =
            drafts.mapIndexed { index, draft ->
                val fieldId = requireNotNull(fieldBySector[draft.sectorId])
                val key = draft.sectorId to draft.category.id
                val next = Math.addExact(stock[key] ?: 0L, draft.deltaHead)
                require(next >= 0L) { "Perf ledger would go negative for $key on $on" }
                stock[key] = next
                LivestockEntryEntity(
                    id = "$id:$index",
                    operationId = id,
                    sectorId = draft.sectorId,
                    fieldId = fieldId,
                    categoryId = draft.category.id,
                    deltaHead = draft.deltaHead,
                )
            }
        val saved = PerfOperation(operation, entries)
        operations += saved
        return saved
    }

    fun currentStock(
        sectorId: String,
        category: CattleCategory,
    ): Long = stock[sectorId to category.id] ?: 0L

    fun positiveCategories(sectorId: String): List<CattleCategory> {
        val categories = CattleCategory.entries
        return categories.filter { currentStock(sectorId, it) > 0L }
    }

    fun dateOf(dayOffset: Int): LocalDate = startDay.plusDays(dayOffset.toLong())
}

private fun generateInitialQuantities(
    random: Random,
    category: CattleCategory,
    positiveAll: Boolean,
): Long {
    val base =
        when (category) {
            CattleCategory.COW -> random.nextLong(8, 41)
            CattleCategory.HEIFER -> random.nextLong(3, 21)
            CattleCategory.STEER -> random.nextLong(0, 11)
            CattleCategory.YOUNG_STEER -> random.nextLong(0, 9)
            CattleCategory.MALE_CALF -> random.nextLong(0, 7)
            CattleCategory.FEMALE_CALF -> random.nextLong(0, 7)
            CattleCategory.BULL -> random.nextLong(0, 4)
        }
    return if (positiveAll) maxOf(base, 1L) else base
}

private fun perfFieldBySector(): Map<String, String> =
    buildMap {
        PERF_FIELDS.forEach { fieldId ->
            PERF_MAIN_SECTORS.filter { it.startsWith("$fieldId-") }.forEach { put(it, fieldId) }
        }
        put(PERF_ZERO_SECTOR, "perf-f1")
        put(PERF_EMPTY_SECTOR, "perf-f1")
        put(PERF_DRAINED_SECTOR, "perf-f2")
        put(PERF_REPO_INIT_SECTOR, "perf-f1")
        put(PERF_REPO_TARGET_SECTOR, "perf-f1")
    }

private class PerfDatasetGenerator(
    private val random: Random,
    private val days: Int,
    private val operationsPerDay: Int,
) {
    private val writer = PerfLedgerWriter(perfFieldBySector(), PERF_START_DAY)
    private val initialized = mutableSetOf<String>()
    private val internalDayOffset = minOf(PERF_INTERNAL_TRANSFER_DAY, days - 1)
    private val drainDayOffset = minOf(PERF_DRAIN_DAY, days - 1)

    fun generate(): PerfDataset {
        val initialSectors = PERF_MAIN_SECTORS + listOf(PERF_ZERO_SECTOR, PERF_DRAINED_SECTOR)
        for (dayOffset in 0 until days) {
            val on = writer.dateOf(dayOffset)
            if (dayOffset < initialSectors.size) initialLoad(on, initialSectors[dayOffset])
            if (dayOffset == internalDayOffset) internalTransfer(on)
            if (dayOffset == drainDayOffset) drain(on)
            repeat(operationsPerDay) { randomOperation(on) }
        }
        return PerfDataset(
            operations = writer.operations,
            internalTransferId = PERF_INTERNAL_TRANSFER_ID,
            internalTransferDay = writer.dateOf(internalDayOffset),
            internalTransferFrom = PERF_INTERNAL_TRANSFER_FROM,
            internalTransferTo = PERF_INTERNAL_TRANSFER_TO,
            drainedSectorId = PERF_DRAINED_SECTOR,
            zeroSectorId = PERF_ZERO_SECTOR,
            entryCount = writer.operations.sumOf { it.entries.size },
        )
    }

    private fun initialLoad(
        on: LocalDate,
        sector: String,
    ) {
        val drafts =
            if (sector == PERF_ZERO_SECTOR) {
                CattleCategory.entries.map { PerfEntryDraft(sector, it, 0L) }
            } else {
                val positiveAll = sector == PERF_DRAINED_SECTOR
                CattleCategory.entries.map { category ->
                    PerfEntryDraft(sector, category, generateInitialQuantities(random, category, positiveAll))
                }
            }
        writer.append(LivestockMovementType.INITIAL_LOAD, on, drafts, observation = "Initial perf load")
        if (sector in PERF_MAIN_SECTORS) initialized += sector
    }

    private fun internalTransfer(on: LocalDate) {
        val positives = writer.positiveCategories(PERF_INTERNAL_TRANSFER_FROM)
        require(positives.isNotEmpty()) { "No stock available for explicit internal transfer" }
        val drafts =
            positives.shuffled(random).take(minOf(2, positives.size)).flatMap { category ->
                val available = writer.currentStock(PERF_INTERNAL_TRANSFER_FROM, category)
                val head = minOf(available, 2L)
                listOf(
                    PerfEntryDraft(PERF_INTERNAL_TRANSFER_FROM, category, -head),
                    PerfEntryDraft(PERF_INTERNAL_TRANSFER_TO, category, head),
                )
            }
        writer.append(
            LivestockMovementType.TRANSFER,
            on,
            drafts,
            observation = "Explicit internal perf transfer",
            fixedId = PERF_INTERNAL_TRANSFER_ID,
        )
    }

    private fun drain(on: LocalDate) {
        val drafts =
            writer.positiveCategories(PERF_DRAINED_SECTOR).map { category ->
                PerfEntryDraft(
                    PERF_DRAINED_SECTOR,
                    category,
                    -writer.currentStock(PERF_DRAINED_SECTOR, category),
                )
            }
        writer.append(
            LivestockMovementType.MORTALITY,
            on,
            drafts,
            observation = "Drain perf sector",
            fixedId = PERF_DRAINED_OPERATION_ID,
        )
    }

    private fun randomOperation(on: LocalDate) {
        when (random.nextInt(100)) {
            in 0 until 40 -> randomTransfer(on)
            in 40 until 65 -> randomAddition(on)
            in 65 until 80 -> randomMortality(on)
            in 80 until 95 -> randomReclassification(on)
            else -> randomAdjustment(on)
        }
    }

    private fun eligibleSectors(): List<String> = PERF_MAIN_SECTORS.filter { it in initialized }

    private fun randomAddition(on: LocalDate) {
        val eligible = eligibleSectors()
        val sector = eligible[random.nextInt(eligible.size)]
        val categories = CattleCategory.entries.shuffled(random).take(random.nextInt(3, 6))
        val drafts = categories.map { PerfEntryDraft(sector, it, random.nextLong(1L, 9L)) }
        writer.append(LivestockMovementType.ADDITION, on, drafts)
    }

    private fun chooseDestination(from: String): String? {
        val fromField = sectorFieldId(from)
        val sameField =
            PERF_MAIN_SECTORS.filter { it != from && it in initialized && sectorFieldId(it) == fromField }
        val crossField = eligibleSectors().filter { it != from && sectorFieldId(it) != fromField }
        val useSameField = sameField.isNotEmpty() && (crossField.isEmpty() || random.nextInt(100) < 60)
        val destinations = if (useSameField) sameField else crossField
        return if (destinations.isEmpty()) null else destinations[random.nextInt(destinations.size)]
    }

    private fun randomTransfer(on: LocalDate) {
        val from = eligibleSectors()[random.nextInt(eligibleSectors().size)]
        val to = chooseDestination(from)
        val positives = writer.positiveCategories(from)
        if (to == null || positives.isEmpty()) {
            randomAddition(on)
            return
        }
        val chosen = positives.shuffled(random).take(minOf(random.nextInt(2, 5), positives.size))
        val drafts =
            chosen.flatMap { category ->
                val available = writer.currentStock(from, category)
                val head = random.nextLong(1L, minOf(available, 4L) + 1L)
                listOf(PerfEntryDraft(from, category, -head), PerfEntryDraft(to, category, head))
            }
        writer.append(LivestockMovementType.TRANSFER, on, drafts)
    }

    private fun randomMortality(on: LocalDate) {
        val choices = eligibleSectors().filter { writer.positiveCategories(it).isNotEmpty() }
        if (choices.isEmpty()) {
            randomAddition(on)
            return
        }
        val sector = choices[random.nextInt(choices.size)]
        val positives = writer.positiveCategories(sector).shuffled(random)
        val drafts =
            positives.take(minOf(random.nextInt(1, 3), positives.size)).map { category ->
                val available = writer.currentStock(sector, category)
                PerfEntryDraft(sector, category, -random.nextLong(1L, minOf(available, 3L) + 1L))
            }
        writer.append(LivestockMovementType.MORTALITY, on, drafts)
    }

    private fun randomReclassification(on: LocalDate) {
        val choices = eligibleSectors().filter { writer.positiveCategories(it).isNotEmpty() }
        if (choices.isEmpty()) {
            randomAddition(on)
            return
        }
        val sector = choices[random.nextInt(choices.size)]
        val fromCategory = writer.positiveCategories(sector).shuffled(random).first()
        val toCategory =
            CattleCategory.entries
                .filter { it != fromCategory }
                .shuffled(random)
                .first()
        val available = writer.currentStock(sector, fromCategory)
        val head = random.nextLong(1L, minOf(available, 3L) + 1L)
        val drafts =
            listOf(
                PerfEntryDraft(sector, fromCategory, -head),
                PerfEntryDraft(sector, toCategory, head),
            )
        writer.append(LivestockMovementType.RECLASSIFICATION, on, drafts)
    }

    private fun randomAdjustment(on: LocalDate) {
        val eligible = eligibleSectors()
        val sector = eligible[random.nextInt(eligible.size)]
        val categories = CattleCategory.entries.shuffled(random).take(random.nextInt(2, 5))
        val drafts =
            categories.map { category ->
                val available = writer.currentStock(sector, category)
                val takeNegative = available > 0L && random.nextInt(100) < 40
                if (takeNegative) {
                    val head = random.nextLong(1L, minOf(available, 2L) + 1L)
                    PerfEntryDraft(sector, category, -head)
                } else {
                    PerfEntryDraft(sector, category, random.nextLong(1L, 4L))
                }
            }
        writer.append(LivestockMovementType.ADJUSTMENT, on, drafts)
    }
}

internal fun generatePerfDataset(
    seed: Int = PERF_SEED,
    days: Int = PERF_DAYS,
    operationsPerDay: Int = PERF_OPERATIONS_PER_DAY,
): PerfDataset = PerfDatasetGenerator(Random(seed), days, operationsPerDay).generate()

internal suspend fun insertPerfDataset(
    database: AgroDatabase,
    dataset: PerfDataset,
    chunkSize: Int = 200,
) {
    val dao = database.livestockDao()
    dataset.operations.chunked(chunkSize).forEach { chunk ->
        database.withTransaction {
            chunk.forEach { dao.insertOperation(it.operation) }
            val entries = chunk.flatMap { it.entries }
            if (entries.isNotEmpty()) dao.insertEntries(entries)
        }
    }
}

internal class PerfDatabaseHarness(
    private val context: Context,
) : AutoCloseable {
    private val open = mutableListOf<AgroDatabase>()
    private val fileNames = mutableSetOf<String>()

    fun file(name: String): AgroDatabase {
        fileNames += name
        return Room
            .databaseBuilder(context, AgroDatabase::class.java, name)
            .addMigrations(
                AgroDatabase.MIGRATION_1_2,
                AgroDatabase.MIGRATION_2_3,
                AgroDatabase.MIGRATION_3_4,
                AgroDatabase.MIGRATION_4_5,
                AgroDatabase.MIGRATION_5_6,
                AgroDatabase.MIGRATION_6_7,
            ).build()
            .also(open::add)
    }

    fun close(database: AgroDatabase) {
        open.remove(database)
        database.close()
    }

    override fun close() {
        open.forEach(AgroDatabase::close)
        open.clear()
        fileNames.forEach(context::deleteDatabase)
        fileNames.clear()
    }
}

internal data class SqlPlan(
    val label: String,
    val details: List<String>,
) {
    val summary: String get() = details.joinToString(" | ")
}

internal fun captureQueryPlan(
    sqlite: SupportSQLiteDatabase,
    label: String,
    sql: String,
    bindArgs: Array<Any?> = emptyArray(),
): SqlPlan {
    val details = mutableListOf<String>()
    sqlite.query("EXPLAIN QUERY PLAN $sql", bindArgs).use { cursor ->
        val detailIndex = cursor.getColumnIndexOrThrow("detail")
        while (cursor.moveToNext()) {
            details += cursor.getString(detailIndex)
        }
    }
    println("PERF_EQP[$label] ${details.joinToString(" | ")}")
    return SqlPlan(label, details)
}

private val DEFAULT_LEDGER_RELATIONS = setOf("livestock_entries", "livestock_operations", "e", "o")

internal fun unindexedScanRelation(detail: String): String? {
    val normalized = detail.trim()
    val isPlainScan = normalized.startsWith("SCAN ") && " USING " !in normalized
    val target =
        normalized
            .removePrefix("SCAN ")
            .trim()
            .removePrefix("TABLE ")
            .trim()
    return if (isPlainScan && !isBoundedScanTarget(target)) target.substringBefore(' ').trim() else null
}

private fun isBoundedScanTarget(target: String): Boolean =
    target.isEmpty() || listOf("(", "CONSTANT", "SUBQUERY").any { target.startsWith(it) }

internal fun ledgerFullScanViolations(
    details: List<String>,
    restrictedRelations: Set<String> = DEFAULT_LEDGER_RELATIONS,
): List<String> =
    details.filter { detail ->
        val relation = unindexedScanRelation(detail)
        relation != null && relation in restrictedRelations
    }

internal fun requireIndexedPlan(
    plan: SqlPlan,
    restrictedRelations: Set<String> = DEFAULT_LEDGER_RELATIONS,
) {
    assertTrue(plan.details.isNotEmpty(), "Empty query plan for ${plan.label}")
    val violations = ledgerFullScanViolations(plan.details, restrictedRelations)
    assertTrue(violations.isEmpty(), "Unindexed ledger scan in ${plan.label}: ${plan.summary}")
    assertTrue(plan.details.any { "INDEX" in it }, "Expected index usage in ${plan.label}: ${plan.summary}")
}

internal fun entryAccessRows(plan: SqlPlan): List<String> =
    plan.details.filter { detail ->
        (detail.startsWith("SEARCH ") || detail.startsWith("SCAN ")) && "livestock_entries" in detail
    }

internal fun requireIndexedEntrySearch(plan: SqlPlan) {
    val rows = entryAccessRows(plan)
    assertTrue(rows.isNotEmpty(), "No livestock_entries access found in ${plan.label}: ${plan.summary}")
    rows.forEach { row ->
        assertTrue(
            row.startsWith("SEARCH ") && " USING " in row && "INDEX" in row,
            "Expected indexed SEARCH for entries in ${plan.label}, got: $row",
        )
    }
}

internal suspend fun <T> measurePerf(
    label: String,
    block: suspend () -> T,
): Pair<T, Long> {
    val startedAt = System.nanoTime()
    val result = block()
    val millis = (System.nanoTime() - startedAt) / 1_000_000L
    println("PERF_TIMING $label=${millis}ms")
    return result to millis
}

internal fun reconciliationMismatches(
    actual: List<DailyLivestockDelta>,
    expected: List<DailyLivestockDelta>,
): List<String> {
    val mismatches = mutableListOf<String>()
    if (actual.size != expected.size) {
        mismatches += "size mismatch: actual=${actual.size} expected=${expected.size}"
    }
    val common = minOf(actual.size, expected.size)
    for (index in 0 until common) {
        if (actual[index] != expected[index]) {
            mismatches += "row $index mismatch: actual=${actual[index]} expected=${expected[index]}"
        }
    }
    return mismatches
}

internal data class PerfHistorySpec(
    val sectorId: String? = null,
    val fieldId: String? = null,
    val categoryId: String? = null,
    val fromEpoch: Long? = null,
    val toEpoch: Long? = null,
    val limit: Int = 50,
)

internal data class PerfDeltaSpec(
    val sectorId: String? = null,
    val fieldId: String? = null,
    val categoryId: String? = null,
)

internal fun perfSqlSectorCategorySums(sqlite: SupportSQLiteDatabase): Map<Pair<String, String>, Long> {
    val sums = mutableMapOf<Pair<String, String>, Long>()
    sqlite
        .query(
            "SELECT sectorId, categoryId, SUM(deltaHead) FROM livestock_entries " +
                "GROUP BY sectorId, categoryId",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                sums[cursor.getString(0) to cursor.getString(1)] = cursor.getLong(2)
            }
        }
    return sums
}

internal fun perfSqlSectorFields(sqlite: SupportSQLiteDatabase): Map<String, String> {
    val fields = mutableMapOf<String, String>()
    sqlite.query("SELECT id, fieldId FROM field_sectors").use { cursor ->
        while (cursor.moveToNext()) {
            fields[cursor.getString(0)] = cursor.getString(1)
        }
    }
    return fields
}

internal fun perfSqlBaselineSectorIds(sqlite: SupportSQLiteDatabase): Set<String> {
    val ids = mutableSetOf<String>()
    sqlite
        .query(
            "SELECT DISTINCT e.sectorId FROM livestock_entries e " +
                "INNER JOIN livestock_operations o ON o.id = e.operationId WHERE o.kind = 'initial_load'",
        ).use { cursor ->
            while (cursor.moveToNext()) ids += cursor.getString(0)
        }
    return ids
}

internal fun perfSqlTotalHead(sqlite: SupportSQLiteDatabase): Long =
    sqlite.query("SELECT SUM(deltaHead) FROM livestock_entries").use { cursor ->
        assertTrue(cursor.moveToFirst())
        cursor.getLong(0)
    }

internal fun perfSqlCategoryTotals(sqlite: SupportSQLiteDatabase): Map<CattleCategory, Long> {
    val totals = mutableMapOf<CattleCategory, Long>()
    sqlite.query("SELECT categoryId, SUM(deltaHead) FROM livestock_entries GROUP BY categoryId").use { cursor ->
        while (cursor.moveToNext()) {
            totals[requireNotNull(CattleCategory.fromId(cursor.getString(0)))] = cursor.getLong(1)
        }
    }
    return totals
}

internal fun perfSqlEntryCounts(sqlite: SupportSQLiteDatabase): Map<String, Int> {
    val counts = mutableMapOf<String, Int>()
    sqlite.query("SELECT operationId, COUNT(*) FROM livestock_entries GROUP BY operationId").use { cursor ->
        while (cursor.moveToNext()) {
            counts[cursor.getString(0)] = cursor.getInt(1)
        }
    }
    return counts
}

internal fun perfSqlHistoryIds(
    sqlite: SupportSQLiteDatabase,
    spec: PerfHistorySpec,
): List<String> {
    val clauses = mutableListOf<String>()
    val args = mutableListOf<Any?>()
    if (spec.sectorId != null) {
        clauses += "EXISTS (SELECT 1 FROM livestock_entries e WHERE e.operationId = o.id AND e.sectorId = ?)"
        args += spec.sectorId
    }
    if (spec.fieldId != null) {
        clauses += "EXISTS (SELECT 1 FROM livestock_entries e WHERE e.operationId = o.id AND e.fieldId = ?)"
        args += spec.fieldId
    }
    if (spec.categoryId != null) {
        clauses += "EXISTS (SELECT 1 FROM livestock_entries e WHERE e.operationId = o.id AND e.categoryId = ?)"
        args += spec.categoryId
    }
    if (spec.fromEpoch != null) {
        clauses += "o.effectiveOn >= ?"
        args += spec.fromEpoch
    }
    if (spec.toEpoch != null) {
        clauses += "o.effectiveOn <= ?"
        args += spec.toEpoch
    }
    val where = if (clauses.isEmpty()) "" else "WHERE ${clauses.joinToString(" AND ")}"
    val sql =
        "SELECT o.id FROM livestock_operations o $where " +
            "ORDER BY o.effectiveOn DESC, o.sequenceOrder DESC LIMIT ?"
    args += spec.limit
    return sqlite.query(sql, args.toTypedArray()).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }
}

internal fun perfSqlHistoryCount(
    sqlite: SupportSQLiteDatabase,
    sectorId: String,
): Int =
    sqlite
        .query(
            "SELECT COUNT(*) FROM livestock_operations o WHERE EXISTS (" +
                "SELECT 1 FROM livestock_entries e WHERE e.operationId = o.id AND e.sectorId = ?)",
            arrayOf<Any?>(sectorId),
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            cursor.getInt(0)
        }

internal fun perfSqlDailyDeltas(
    sqlite: SupportSQLiteDatabase,
    spec: PerfDeltaSpec,
    toInclusive: LocalDate,
): List<DailyLivestockDelta> {
    val clauses = mutableListOf("o.effectiveOn <= ?")
    val args = mutableListOf<Any?>(toInclusive.toEpochDay())
    if (spec.sectorId != null) {
        clauses += "e.sectorId = ?"
        args += spec.sectorId
    }
    if (spec.fieldId != null) {
        clauses += "e.fieldId = ?"
        args += spec.fieldId
    }
    if (spec.categoryId != null) {
        clauses += "e.categoryId = ?"
        args += spec.categoryId
    }
    val sql =
        "SELECT o.effectiveOn, SUM(e.deltaHead) FROM livestock_entries e " +
            "INNER JOIN livestock_operations o ON o.id = e.operationId " +
            "WHERE ${clauses.joinToString(" AND ")} GROUP BY o.effectiveOn ORDER BY o.effectiveOn ASC"
    return sqlite.query(sql, args.toTypedArray()).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                add(DailyLivestockDelta(LocalDate.ofEpochDay(cursor.getLong(0)), cursor.getLong(1)))
            }
        }
    }
}
