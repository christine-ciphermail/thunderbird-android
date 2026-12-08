package com.fsck.k9.view

import androidx.annotation.AttrRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.k9mail.core.ui.legacy.designsystem.atom.icon.Icons
import com.ciphermail.smime.api.SmimeSignatureResult
import com.fsck.k9.ui.R

/**
 * The signature icon in the message header of an S/MIME message.
 *
 * Results that mean something different to the user get a different icon or colour, so that the icon alone
 * tells them apart: a certificate that is not trusted from one that is missing, and a signature that must not
 * be relied on (wrong, or made by someone else than the sender) from one whose certificate is no longer valid.
 */
@Suppress("detekt.UnnecessaryAnnotationUseSiteTarget") // https://github.com/detekt/detekt/issues/8212
enum class SmimeSignatureIndicator(
    @param:DrawableRes
    val iconRes: Int,

    @param:AttrRes
    val colorAttr: Int,

    @param:StringRes
    val descriptionRes: Int,
) {
    TRUSTED(
        iconRes = R.drawable.status_signature_dots_3,
        colorAttr = R.attr.openpgp_green,
        descriptionRes = R.string.smime_signature_trusted,
    ),
    UNTRUSTED(
        iconRes = R.drawable.status_signature_dots_3,
        colorAttr = R.attr.openpgp_orange,
        descriptionRes = R.string.smime_signature_untrusted,
    ),
    CERTIFICATE_MISSING(
        iconRes = Icons.Outlined.Help,
        colorAttr = R.attr.openpgp_orange,
        descriptionRes = R.string.smime_signature_certificate_missing,
    ),
    CERTIFICATE_EXPIRED(
        iconRes = Icons.Outlined.Help,
        colorAttr = R.attr.openpgp_grey,
        descriptionRes = R.string.smime_signature_certificate_expired,
    ),
    CERTIFICATE_REVOKED(
        iconRes = Icons.Outlined.Help,
        colorAttr = R.attr.openpgp_grey,
        descriptionRes = R.string.smime_signature_certificate_revoked,
    ),
    SENDER_MISMATCH(
        iconRes = Icons.Outlined.Warning,
        colorAttr = R.attr.openpgp_red,
        descriptionRes = R.string.smime_signature_sender_mismatch,
    ),
    INVALID(
        iconRes = Icons.Outlined.Warning,
        colorAttr = R.attr.openpgp_red,
        descriptionRes = R.string.smime_signature_invalid,
    ),
    ;

    companion object {
        /**
         * The indicator for a signature result, or `null` when the message is not signed. A result code this
         * version does not know is shown as [INVALID] (fail closed).
         */
        @JvmStatic
        fun fromSignatureResult(signatureResult: SmimeSignatureResult?): SmimeSignatureIndicator? {
            if (signatureResult == null) return null

            return when (signatureResult.result) {
                SmimeSignatureResult.RESULT_NO_SIGNATURE -> null
                SmimeSignatureResult.RESULT_VALID_TRUSTED -> TRUSTED
                SmimeSignatureResult.RESULT_VALID_UNTRUSTED -> UNTRUSTED
                SmimeSignatureResult.RESULT_CERT_MISSING -> CERTIFICATE_MISSING
                SmimeSignatureResult.RESULT_CERT_EXPIRED -> CERTIFICATE_EXPIRED
                SmimeSignatureResult.RESULT_CERT_REVOKED -> CERTIFICATE_REVOKED
                SmimeSignatureResult.RESULT_VALID_SENDER_MISMATCH -> SENDER_MISMATCH
                else -> INVALID
            }
        }
    }
}
