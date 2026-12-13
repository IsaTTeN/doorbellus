package io.github.isatten.doorbellus.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R

/** The installed version, read from the package so it always matches the APK, and the licence. */
@Composable
internal fun About() {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val info = remember { context.packageManager.getPackageInfo(context.packageName, 0) }
    Section(stringResource(R.string.section_about))
    Text(stringResource(R.string.about_version, info.versionName.orEmpty(), info.longVersionCode))
    Help(stringResource(R.string.about_license))
    // The links together, without the settings' gap between them.
    Column(Modifier.offset(x = (-12).dp)) {
        TextButton(onClick = {
            uri.openUri(SOURCE_URL)
        }) { Text(stringResource(R.string.about_source)) }
        // Google Play asks for the privacy policy inside the app too, not only on the listing.
        TextButton(onClick = {
            uri.openUri(PRIVACY_URL)
        }) { Text(stringResource(R.string.about_privacy)) }
        TextButton(onClick = { uri.openUri("mailto:$CONTACT_EMAIL") }) {
            Text(stringResource(R.string.about_contact, CONTACT_EMAIL))
        }
    }
}

private const val SOURCE_URL = "https://github.com/IsaTTeN/doorbellus"
private const val PRIVACY_URL = "https://github.com/IsaTTeN/doorbellus/blob/main/PRIVACY.md"
private const val CONTACT_EMAIL = "info@wadomo.com"
