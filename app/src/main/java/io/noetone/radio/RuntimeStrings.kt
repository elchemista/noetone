package io.noetone.radio

import android.content.Context
import androidx.annotation.StringRes

internal fun Context.runtimeString(@StringRes resId: Int, vararg args: Any): String =
    localizedContext(this).getString(resId, *args)
