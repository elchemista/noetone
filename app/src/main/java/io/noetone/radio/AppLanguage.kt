package io.noetone.radio

import android.content.Context
import androidx.core.content.ContextCompat

internal fun localizedContext(context: Context): Context = ContextCompat.getContextForLanguage(context)
