package com.xiaoya.journal

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@get:DrawableRes
internal val Kind.iconRes: Int get() = when (this) {
    Kind.MEAL -> R.drawable.ic_bottle
    Kind.SLEEP -> R.drawable.ic_sleep
    Kind.DIAPER -> R.drawable.ic_diaper
    Kind.PUMP -> R.drawable.ic_drop
}

@Composable internal fun LineIcon(@DrawableRes icon: Int, description: String? = null,
    size: Dp = 20.dp, tint: Color = LocalContentColor.current) {
    Icon(painterResource(icon), description, Modifier.size(size), tint = tint)
}

@Composable internal fun IconBadge(@DrawableRes icon: Int, warm: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = controlShape,
        color = if (warm) colors.tertiaryContainer else colors.primaryContainer,
        contentColor = if (warm) colors.onTertiaryContainer else colors.primary) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { LineIcon(icon) }
    }
}
