package com.avoenix.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** The Material "code" icon with a slash between the brackets: </> */
val DevCodeIcon: ImageVector by lazy {
    ImageVector.Builder("DevCode", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            // left bracket
            moveTo(9.4f, 16.6f); lineTo(4.8f, 12f); lineTo(9.4f, 7.4f); lineTo(8f, 6f); lineTo(2f, 12f); lineTo(8f, 18f); close()
            // right bracket
            moveTo(14.6f, 16.6f); lineTo(19.2f, 12f); lineTo(14.6f, 7.4f); lineTo(16f, 6f); lineTo(22f, 12f); lineTo(16f, 18f); close()
            // slash
            moveTo(12.9f, 4.5f); lineTo(14.5f, 4.9f); lineTo(11.1f, 19.5f); lineTo(9.5f, 19.1f); close()
        }
    }.build()
}
