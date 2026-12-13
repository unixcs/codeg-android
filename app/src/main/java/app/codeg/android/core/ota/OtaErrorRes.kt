package app.codeg.android.core.ota

import androidx.annotation.StringRes
import app.codeg.android.R

/**
 * 批v209: localized one-liner per failure class. Raw exception strings never
 * reach the user — surfaces map [OtaErrorKind] through these ids and may show
 * the technical detail as secondary text below.
 */
@StringRes
fun OtaErrorKind.messageRes(): Int = when (this) {
    OtaErrorKind.NETWORK -> R.string.ota_err_network
    OtaErrorKind.TIMEOUT -> R.string.ota_err_timeout
    OtaErrorKind.HTTP -> R.string.ota_err_http
    OtaErrorKind.PARSE -> R.string.ota_err_parse
    OtaErrorKind.NO_SHA -> R.string.ota_err_no_sha
    OtaErrorKind.MISMATCH -> R.string.ota_err_mismatch
    OtaErrorKind.GRANT -> R.string.ota_err_grant
    OtaErrorKind.INSTALL -> R.string.ota_err_install
    OtaErrorKind.UNKNOWN -> R.string.ota_err_unknown
}
