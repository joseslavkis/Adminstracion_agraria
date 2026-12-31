package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FieldNoticePreferencesTest {
    @Test
    fun dismissalIsPerFieldAndSurvivesNewInstances() =
        runTest {
            val app = RuntimeEnvironment.getApplication()
            val field = requireNotNull(FieldId.parse("field-1"))
            val other = requireNotNull(FieldId.parse("field-2"))
            val preferences = FieldNoticePreferences(app)
            assertFalse(preferences.isDismissed(field))
            assertTrue(preferences.dismiss(field))
            assertTrue(FieldNoticePreferences(app).isDismissed(field))
            assertFalse(FieldNoticePreferences(app).isDismissed(other))
        }
}
