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
import androidx.compose.ui.graphics.luminance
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

internal data class CareColors(val ink: Color, val fill: Color)

@Composable internal fun Kind.colors(): CareColors {
    val dark = MaterialTheme.colorScheme.background.luminance() < .2f
    return when (this) {
        Kind.MEAL -> if (dark) CareColors(Color(0xFFACD9BB), Color(0xFF254B39))
            else CareColors(Color(0xFF2F6651), Color(0xFFE1EBDF))
        Kind.SLEEP -> if (dark) CareColors(Color(0xFFBCCAFF), Color(0xFF303E63))
            else CareColors(Color(0xFF5265A5), Color(0xFFE7ECFA))
        Kind.DIAPER -> if (dark) CareColors(Color(0xFFF0C493), Color(0xFF593F25))
            else CareColors(Color(0xFF94571C), Color(0xFFF8EAD7))
        Kind.PUMP -> if (dark) CareColors(Color(0xFFF3B7CA), Color(0xFF583344))
            else CareColors(Color(0xFFA34363), Color(0xFFF8E5EB))
    }
}

@Composable internal fun KindBadge(kind: Kind) {
    val colors = kind.colors()
    Surface(shape = controlShape, color = colors.fill, contentColor = colors.ink) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { LineIcon(kind.iconRes) }
    }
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
