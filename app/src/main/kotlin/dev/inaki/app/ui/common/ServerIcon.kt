package dev.inaki.app.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Material's "dns" glyph (Apache 2.0): two stacked server units; the icon set the app ships does not include it. */
internal val ServerIcon: ImageVector by lazy {
    ImageVector.Builder("Dns", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            addPathNodes(
                "M20,13H4c-0.55,0 -1,0.45 -1,1v6c0,0.55 0.45,1 1,1h16c0.55,0 1,-0.45 1,-1v-6C21,13.45 20.55,13 20,13z" +
                    "M7,19c-1.1,0 -2,-0.9 -2,-2c0,-1.1 0.9,-2 2,-2s2,0.9 2,2C9,18.1 8.1,19 7,19z" +
                    "M20,3H4C3.45,3 3,3.45 3,4v6c0,0.55 0.45,1 1,1h16c0.55,0 1,-0.45 1,-1V4C21,3.45 20.55,3 20,3z" +
                    "M7,9C5.9,9 5,8.1 5,7c0,-1.1 0.9,-2 2,-2s2,0.9 2,2C9,8.1 8.1,9 7,9z",
            ),
            fill = SolidColor(Color.Black),
        )
        .build()
}
