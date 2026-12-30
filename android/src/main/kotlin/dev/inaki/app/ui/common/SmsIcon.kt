package dev.inaki.app.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** A speech bubble with three dots: a session that listens to SMS (listen-sms S8). */
internal val SmsIcon: ImageVector by lazy {
    ImageVector.Builder("Sms", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            addPathNodes(
                "M4,3H20A2,2 0 0 1 22,5V15A2,2 0 0 1 20,17H7L2,22V5A2,2 0 0 1 4,3Z" +
                    "M6.5,8.75H9V11.25H6.5Z M10.75,8.75H13.25V11.25H10.75Z M15,8.75H17.5V11.25H15Z",
            ),
            // The dots are holes in the bubble.
            pathFillType = PathFillType.EvenOdd,
            fill = SolidColor(Color.Black),
        )
        .build()
}
