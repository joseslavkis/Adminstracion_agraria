package com.joseslavkis.agro.mobile

import com.joseslavkis.agro.mobile.core.domain.fields.Hectares

fun Hectares.displayText(): String = toString().replace('.', ',')
