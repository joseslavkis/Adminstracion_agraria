package com.joseslavkis.agro.mobile.core.data.updates

import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidApkInspectorTest {
    @Test
    fun signerFingerprintIsTheDigestOfTheEncodedCertificate() {
        assertEquals(
            "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD",
            signerSha256("abc".encodeToByteArray()),
        )
    }
}
