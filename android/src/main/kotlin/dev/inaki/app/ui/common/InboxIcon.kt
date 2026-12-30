package dev.inaki.app.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Material's outlined "inbox" glyph (Apache 2.0): marks the pinned inbox; the icon set the app ships does not include it. */
internal val InboxIcon: ImageVector by lazy {
    ImageVector.Builder("InboxOutlined", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            addPathNodes(
                "M19,3H5C3.89,3 3,3.9 3,5v14c0,1.1 0.89,2 2,2h14c1.1,0 2,-0.9 2,-2V5C21,3.9 20.1,3 19,3z" +
                    "M19,19H5v-3h3.56c0.69,1.19 1.97,2 3.45,2s2.75,-0.81 3.45,-2H19V19z" +
                    "M19,14h-4.99c0,1.1 -0.9,2 -2,2s-2,-0.9 -2,-2H5V5h14V14z",
            ),
            fill = SolidColor(Color.Black),
        )
        .build()
}
