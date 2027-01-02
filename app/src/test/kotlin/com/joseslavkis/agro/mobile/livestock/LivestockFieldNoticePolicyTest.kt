package com.joseslavkis.agro.mobile.livestock

import android.annotation.SuppressLint
import android.content.Context
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LivestockFieldNoticePolicyTest {
    private val at = Instant.parse("2026-12-30T12:00:00Z")
    private val ring =
        listOf(
            GeoPoint(-37.82, -58.28),
            GeoPoint(-37.82, -58.27),
            GeoPoint(-37.81, -58.27),
            GeoPoint(-37.81, -58.28),
        )
    private val geometry = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(ring))))

    @BeforeTest
    @SuppressLint("ApplySharedPref")
    fun clearDiscoveryPreferences() {
        RuntimeEnvironment
            .getApplication()
            .getSharedPreferences("feature_discovery", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun offersNoticeForLivestockAndMixedFieldsOnly() {
        val livestock = field("livestock", agriculture = false, livestock = true)
        val mixed = field("mixed", agriculture = true, livestock = true)
        val agricultural = field("agricultural", agriculture = true, livestock = false)
        assertNull(resolveLivestockFieldNotice(null, emptyList(), false, false, false, false))
        assertEquals(
            LivestockFieldNotice(hasEligibleLivestockSectors = false),
            resolveLivestockFieldNotice(livestock, emptyList(), false, false, false, false),
        )
        assertEquals(
            LivestockFieldNotice(hasEligibleLivestockSectors = false),
            resolveLivestockFieldNotice(mixed, emptyList(), false, false, false, false),
        )
        assertNull(resolveLivestockFieldNotice(agricultural, emptyList(), false, false, false, false))
    }

    @Test
    fun identifiesWholeFieldEligibilityOnlyWithPerimeterAndNoActiveSectors() {
        val boundary = requireNotNull(FieldBoundary.create(ring))
        val livestock = field("livestock", agriculture = false, livestock = true, boundary = boundary)
        val mixed = field("mixed", agriculture = true, livestock = true, boundary = boundary)
        val withoutBoundary = field("no-boundary", agriculture = false, livestock = true)
        assertEquals(
            LivestockFieldNotice(hasEligibleLivestockSectors = false, canUseWholeField = true),
            resolveLivestockFieldNotice(livestock, emptyList(), false, false, false, false),
        )
        assertEquals(
            LivestockFieldNotice(hasEligibleLivestockSectors = false),
            resolveLivestockFieldNotice(mixed, emptyList(), false, false, false, false),
        )
        assertEquals(
            LivestockFieldNotice(hasEligibleLivestockSectors = false),
            resolveLivestockFieldNotice(withoutBoundary, emptyList(), false, false, false, false),
        )
        val active = sector("s1", livestock.id, SectorClassification.LIVESTOCK)
        assertEquals(
            LivestockFieldNotice(hasEligibleLivestockSectors = true),
            resolveLivestockFieldNotice(livestock, listOf(active), false, false, false, false),
        )
    }

    @Test
    fun hidesNoticeWhileHistoryLoadsOrWhenHistoryExists() {
        val field = field("livestock", agriculture = false, livestock = true)
        assertNull(resolveLivestockFieldNotice(field, emptyList(), hasLivestockHistory = null, false, false, false))
        assertNull(resolveLivestockFieldNotice(field, emptyList(), hasLivestockHistory = true, false, false, false))
        assertEquals(
            LivestockFieldNotice(hasEligibleLivestockSectors = false),
            resolveLivestockFieldNotice(field, emptyList(), hasLivestockHistory = false, false, false, false),
        )
    }

    @Test
    fun neverStacksWithHigherPriorityFieldNotice() {
        val field = field("livestock", agriculture = false, livestock = true)
        assertNull(
            resolveLivestockFieldNotice(
                field,
                emptyList(),
                false,
                higherPriorityFieldNoticeVisible = true,
                false,
                false,
            ),
        )
    }

    @Test
    fun hidesNoticeWhenPostponedOrDismissedOrUnknown() {
        val field = field("livestock", agriculture = false, livestock = true)
        assertNull(
            resolveLivestockFieldNotice(
                field,
                emptyList(),
                false,
                false,
                postponed = true,
                dismissed = false,
            ),
        )
        assertNull(
            resolveLivestockFieldNotice(
                field,
                emptyList(),
                false,
                false,
                postponed = false,
                dismissed = true,
            ),
        )
        assertNull(
            resolveLivestockFieldNotice(
                field,
                emptyList(),
                false,
                false,
                postponed = false,
                dismissed = null,
            ),
        )
    }

    @Test
    fun reportsEligibleLivestockSectorsOnlyFromThisField() {
        val field = field("livestock", agriculture = false, livestock = true)
        val other = field("other", agriculture = false, livestock = true)
        assertEquals(
            LivestockFieldNotice(hasEligibleLivestockSectors = true),
            resolveLivestockFieldNotice(
                field,
                listOf(sector("s1", field.id, SectorClassification.LIVESTOCK)),
                false,
                false,
                false,
                false,
            ),
        )
        assertEquals(
            LivestockFieldNotice(hasEligibleLivestockSectors = false),
            resolveLivestockFieldNotice(
                field,
                listOf(sector("s2", other.id, SectorClassification.LIVESTOCK)),
                false,
                false,
                false,
                false,
            ),
        )
        assertEquals(
            LivestockFieldNotice(hasEligibleLivestockSectors = false),
            resolveLivestockFieldNotice(
                field,
                listOf(
                    sector("s3", field.id, SectorClassification.AGRICULTURAL),
                    sector("s4", field.id, SectorClassification.NON_PRODUCTIVE),
                ),
                false,
                false,
                false,
                false,
            ),
        )
    }

    @Test
    @SuppressLint("ApplySharedPref")
    fun dismissalIsPerFieldAndPreservesSectorNoticePreferences() =
        runTest {
            val app: Context = RuntimeEnvironment.getApplication()
            val preferences = app.getSharedPreferences("feature_discovery", Context.MODE_PRIVATE)
            preferences
                .edit()
                .putStringSet("sector_notice_dismissed_fields", setOf("sector-field"))
                .putInt("unrelated_key", 7)
                .commit()
            val field = requireNotNull(FieldId.parse("field-1"))
            val other = requireNotNull(FieldId.parse("field-2"))
            val store = SharedPreferencesLivestockNoticeStore(app)
            assertFalse(store.isDismissed(field))
            assertTrue(store.dismiss(field))
            assertTrue(SharedPreferencesLivestockNoticeStore(app).isDismissed(field))
            assertFalse(SharedPreferencesLivestockNoticeStore(app).isDismissed(other))
            assertEquals(
                setOf("sector-field"),
                preferences.getStringSet("sector_notice_dismissed_fields", emptySet()),
            )
            assertEquals(
                setOf(field.value),
                preferences.getStringSet("livestock_notice_dismissed_fields", emptySet()),
            )
            assertEquals(7, preferences.getInt("unrelated_key", 0))
        }

    @Test
    fun noticeStringsMatchProductCopy() {
        val app: Context = RuntimeEnvironment.getApplication()
        assertEquals("Registrá el ganado de tu campo", app.getString(R.string.livestock_notice_title))
        assertEquals("Registrar ganado", app.getString(R.string.livestock_notice_primary))
        assertEquals("Más tarde", app.getString(R.string.livestock_notice_secondary))
        assertEquals("No mostrar más", app.getString(R.string.livestock_notice_dismiss))
        assertEquals(
            "No pudimos guardar tu elección. Volvé a intentar.",
            app.getString(R.string.livestock_notice_dismiss_error),
        )
    }

    private fun field(
        id: String,
        agriculture: Boolean,
        livestock: Boolean,
        boundary: FieldBoundary? = null,
    ): Field =
        Field.create(
            id = requireNotNull(FieldId.parse(id)),
            values =
                FieldValues(
                    name = requireNotNull(FieldName.parse("La Esperanza")),
                    area = requireNotNull(Hectares.parse("90")),
                    activities = requireNotNull(FieldActivities.of(agriculture, livestock)),
                ),
            at = at,
            boundary = boundary,
        )

    private fun sector(
        id: String,
        fieldId: FieldId,
        classification: SectorClassification,
    ): FieldSector =
        FieldSector(
            id = requireNotNull(SectorId.parse(id)),
            fieldId = fieldId,
            classification = classification,
            name = null,
            geometry = geometry,
            createdAt = at,
            modifiedAt = at,
        )
}
