package io.github.isatten.doorbellus.ui

import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes

/** Shows [text] in a long toast: how the app tells the user that something is done or failed. */
internal fun Context.toast(@StringRes text: Int) =
    Toast.makeText(this, text, Toast.LENGTH_LONG).show()
