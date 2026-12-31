package com.joseslavkis.agro.mobile.core.data.livestock

import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleOperationId
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockError
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockHistoryFilter
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
import kotlinx.coroutines.flow.first
import org.robolectric.RuntimeEnvironment
import java.security.MessageDigest
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull

internal const val VERIFIER_TODAY_ISO: String = "2026-12-30"

internal val VERIFIER_TODAY: LocalDate = LocalDate.parse(VERIFIER_TODAY_ISO)

internal fun vsid(raw: String): SectorId = requireNotNull(SectorId.parse(raw))

internal fun vfid(raw: String): FieldId = requireNotNull(FieldId.parse(raw))

internal fun vop(raw: String): CattleOperationId = requireNotNull(CattleOperationId.parse(raw))

internal fun vday(offset: Long): LocalDate = VERIFIER_TODAY.plusDays(offset)

internal fun vquantities(
    cow: Long = 0L,
    heifer: Long = 0L,
): Map<CattleCategory, Long> =
    CattleCategory.entries.associateWith { category ->
        when (category) {
            CattleCategory.COW -> cow
            CattleCategory.HEIFER -> heifer
            else -> 0L
        }
    }

internal fun vcow(cow: Long): Map<CattleCategory, Long> = vquantities(cow = cow)

internal fun vinit(
    id: String,
    on: LocalDate,
    s: String,
    q: Map<CattleCategory, Long>,
    obs: String? = null,
) = LivestockCommand.InitialLoad(vop(id), on, vsid(s), q, obs)

internal fun vadd(
    id: String,
    on: LocalDate,
    s: String,
    q: Map<CattleCategory, Long>,
    obs: String? = null,
) = LivestockCommand.Addition(vop(id), on, vsid(s), q, obs)

internal fun vmove(
    id: String,
    on: LocalDate,
    from: String,
    to: String,
    q: Map<CattleCategory, Long>,
) = LivestockCommand.Transfer(vop(id), on, vsid(from), vsid(to), q)

internal fun vdeath(
    id: String,
    on: LocalDate,
    s: String,
    q: Map<CattleCategory, Long>,
) = LivestockCommand.Mortality(vop(id), on, vsid(s), q)

internal fun vrecount(
    id: String,
    on: LocalDate,
    s: String,
    counted: Map<CattleCategory, Long>,
    corrects: CattleOperationId? = null,
) = LivestockCommand.RecountCorrection(vop(id), on, vsid(s), counted, corrects)

internal fun vcorr(
    id: String,
    on: LocalDate,
    target: String,
) = LivestockCommand.OperationCorrection(vop(id), on, vop(target))

internal fun vsaved(result: LivestockWriteResult): LivestockWriteResult.Saved = assertIs(result)

internal fun vrejectedWith(
    result: LivestockWriteResult,
    error: LivestockError,
) {
    val rejected = assertIs<LivestockWriteResult.Rejected>(result, "Expected $error but got $result")
    assertEquals(error, rejected.reason.error)
}

internal suspend fun seedVerifierSectors(database: AgroDatabase) {
    insertRepoField(database, "f1", livestock = true)
    insertRepoField(database, "f2", livestock = true)
    insertRepoField(database, "f-agri", livestock = false)
    insertRepoSector(database, "s1", "f1", "LIVESTOCK")
    insertRepoSector(database, "s2", "f1", "LIVESTOCK")
    insertRepoSector(database, "s1b", "f1", "LIVESTOCK")
    insertRepoSector(database, "s3", "f2", "LIVESTOCK")
    insertRepoSector(database, "s-agro", "f1", "AGRICULTURAL")
    insertRepoSector(database, "s-nonprod", "f1", "NON_PRODUCTIVE")
    insertRepoSector(database, "s-fagri", "f-agri", "LIVESTOCK")
}

internal suspend fun logicalSnapshot(
    repo: RoomLivestockRepository,
    database: AgroDatabase,
): String {
    val ops =
        repo.history(LivestockHistoryFilter(), limit = 500).first().map { op ->
            val entries = op.entries.joinToString { "${it.sectorId.value}:${it.category.id}:${it.deltaHead}" }
            listOf(op.id.value, op.type.name, op.effectiveOn, op.sequenceOrder, op.recordedAt, op.observation, entries)
        }
    val stock =
        repo
            .sectorStock()
            .first()
            .entries
            .sortedBy { it.key.value }
            .map { "${it.key.value}=${it.value}" }
    val counts =
        countSql(database, "SELECT COUNT(*) FROM livestock_operations") to
            countSql(database, "SELECT COUNT(*) FROM livestock_entries")
    return "$ops|$stock|$counts"
}

internal fun countSql(
    database: AgroDatabase,
    sql: String,
): Int =
    database.openHelper.readableDatabase.query(sql).use { cursor ->
        check(cursor.moveToFirst())
        cursor.getInt(0)
    }

internal fun sumSql(
    database: AgroDatabase,
    sql: String,
    vararg args: String,
): Long =
    database.openHelper.readableDatabase.query(sql, args).use { cursor ->
        check(cursor.moveToFirst())
        cursor.getLong(0)
    }

internal fun assertDbIntegrityClean(database: AgroDatabase) {
    database.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { cursor ->
        assertFalse(cursor.moveToFirst(), "foreign_key_check found violations")
    }
    database.openHelper.readableDatabase.query("PRAGMA integrity_check").use { cursor ->
        assertNotNull(cursor)
        check(cursor.moveToFirst())
        assertEquals("ok", cursor.getString(0))
    }
}

internal fun databaseFilesHash(name: String): String {
    val context = RuntimeEnvironment.getApplication()
    val base = context.getDatabasePath(name)
    val candidates =
        listOf(
            base,
            java.io.File("${base.path}-wal"),
            java.io.File("${base.path}-shm"),
            java.io.File("${base.path}-journal"),
        ).filter { it.isFile }.sortedBy { it.name }
    val digest = MessageDigest.getInstance("SHA-256")
    candidates.forEach { file ->
        digest.update(file.name.toByteArray())
        digest.update(file.readBytes())
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
