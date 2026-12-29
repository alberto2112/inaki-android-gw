package dev.inaki.app.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** An eye mask, the mark of ephemeral sessions: drawn wide so it still reads at badge size. */
internal val MaskIcon: ImageVector by lazy {
    ImageVector.Builder("Mask", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            addPathNodes(
                "M2,7.5C5,6 8.5,6.6 12,8.2C15.5,6.6 19,6 22,7.5C23,13 20.5,17.5 16.5,17.5" +
                    "C14.2,17.5 13.2,15.2 12,15.2C10.8,15.2 9.8,17.5 7.5,17.5C3.5,17.5 1,13 2,7.5Z" +
                    "M5,11.6C6.5,10.2 9,10.4 10,12.3C8.5,13.7 6,13.6 5,11.6Z" +
                    "M19,11.6C17.5,10.2 15,10.4 14,12.3C15.5,13.7 18,13.6 19,11.6Z",
            ),
            // The eyes are holes in the mask.
            pathFillType = PathFillType.EvenOdd,
            fill = SolidColor(Color.Black),
        )
        .build()
}
