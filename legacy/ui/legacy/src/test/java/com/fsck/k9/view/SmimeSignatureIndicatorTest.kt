package com.fsck.k9.view

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEqualTo
import assertk.assertions.isNull
import com.ciphermail.smime.api.SmimeSignatureResult
import kotlin.test.Test

class SmimeSignatureIndicatorTest {
    private fun indicator(result: Int) =
        SmimeSignatureIndicator.fromSignatureResult(SmimeSignatureResult(result, null, null))

    private fun look(result: Int) = indicator(result)!!.let { it.iconRes to it.colorAttr }

    @Test
    fun `no signature has no indicator`() {
        assertThat(SmimeSignatureIndicator.fromSignatureResult(null)).isNull()
        assertThat(indicator(SmimeSignatureResult.RESULT_NO_SIGNATURE)).isNull()
    }

    @Test
    fun `every result has its own indicator`() {
        assertThat(indicator(SmimeSignatureResult.RESULT_VALID_TRUSTED))
            .isEqualTo(SmimeSignatureIndicator.TRUSTED)
        assertThat(indicator(SmimeSignatureResult.RESULT_VALID_UNTRUSTED))
            .isEqualTo(SmimeSignatureIndicator.UNTRUSTED)
        assertThat(indicator(SmimeSignatureResult.RESULT_CERT_MISSING))
            .isEqualTo(SmimeSignatureIndicator.CERTIFICATE_MISSING)
        assertThat(indicator(SmimeSignatureResult.RESULT_CERT_EXPIRED))
            .isEqualTo(SmimeSignatureIndicator.CERTIFICATE_EXPIRED)
        assertThat(indicator(SmimeSignatureResult.RESULT_CERT_REVOKED))
            .isEqualTo(SmimeSignatureIndicator.CERTIFICATE_REVOKED)
        assertThat(indicator(SmimeSignatureResult.RESULT_VALID_SENDER_MISMATCH))
            .isEqualTo(SmimeSignatureIndicator.SENDER_MISMATCH)
        assertThat(indicator(SmimeSignatureResult.RESULT_INVALID_SIGNATURE))
            .isEqualTo(SmimeSignatureIndicator.INVALID)
    }

    @Test
    fun `unknown result is shown as invalid`() {
        assertThat(indicator(Int.MAX_VALUE)).isEqualTo(SmimeSignatureIndicator.INVALID)
    }

    @Test
    fun `untrusted certificate does not look like missing certificate`() {
        assertThat(look(SmimeSignatureResult.RESULT_VALID_UNTRUSTED))
            .isNotEqualTo(look(SmimeSignatureResult.RESULT_CERT_MISSING))
    }

    @Test
    fun `signature by someone else does not look like an expired or revoked certificate`() {
        val mismatch = look(SmimeSignatureResult.RESULT_VALID_SENDER_MISMATCH)

        assertThat(mismatch).isNotEqualTo(look(SmimeSignatureResult.RESULT_CERT_EXPIRED))
        assertThat(mismatch).isNotEqualTo(look(SmimeSignatureResult.RESULT_CERT_REVOKED))
    }

    @Test
    fun `only a trusted signature looks trusted`() {
        val trusted = look(SmimeSignatureResult.RESULT_VALID_TRUSTED)

        SmimeSignatureIndicator.entries.filter { it != SmimeSignatureIndicator.TRUSTED }.forEach {
            assertThat(it.iconRes to it.colorAttr).isNotEqualTo(trusted)
        }
    }

    @Test
    fun `every indicator has its own description`() {
        val descriptions = SmimeSignatureIndicator.entries.map { it.descriptionRes }

        assertThat(descriptions.toSet().size).isEqualTo(descriptions.size)
    }
}
