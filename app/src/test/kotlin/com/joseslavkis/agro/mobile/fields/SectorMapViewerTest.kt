package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.AgroDestination
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SectorMapViewerTest {
    @Test
    fun layerControlCyclesThroughSatelliteOsmAndNeutralBackground() {
        assertEquals(BoundaryBaseLayer.OPEN_STREET_MAP, nextSectorMapLayer(BoundaryBaseLayer.SATELLITE_HYBRID))
        assertEquals(BoundaryBaseLayer.NONE, nextSectorMapLayer(BoundaryBaseLayer.OPEN_STREET_MAP))
        assertEquals(BoundaryBaseLayer.SATELLITE_HYBRID, nextSectorMapLayer(BoundaryBaseLayer.NONE))
    }

    @Test
    fun viewerRouteCarriesEncodedFieldId() {
        val id = requireNotNull(FieldId.parse("field-1"))
        assertEquals("campos/field-1/mapa", AgroDestination.FieldMap.withFieldId(id))
        assertEquals("campos/{fieldId}/mapa", AgroDestination.FieldMap.route)
        assertEquals("campos/field-1/sectores/nuevo", AgroDestination.NewFieldSector.withFieldId(id))
        assertEquals("campos/{fieldId}/sectores/nuevo", AgroDestination.NewFieldSector.route)
    }
}
