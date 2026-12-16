package dev.inaki.app.ui.library

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private fun glyph(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.Black))
        .build()

/** Material's "photo_library" glyph (Apache 2.0); the icon set the app ships does not include it. */
internal val LibraryIcon: ImageVector by lazy {
    glyph(
        "PhotoLibrary",
        "M22,16V4c0,-1.1 -0.9,-2 -2,-2H8c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2z" +
            "M11,12l2.03,2.71L16,11l4,5H8l3,-4z" +
            "M2,6v14c0,1.1 0.9,2 2,2h14v-2H4V6H2z",
    )
}

/** Material's "image" glyph (Apache 2.0): the stand-in of a photo with no thumbnail. */
internal val PhotoIcon: ImageVector by lazy {
    glyph(
        "Image",
        "M21,19V5c0,-1.1 -0.9,-2 -2,-2H5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2z" +
            "M8.5,13.5l2.5,3.01L14.5,12l4.5,6H5l3.5,-4.5z",
    )
}

/** Material's "play_circle" glyph (Apache 2.0): a video, which has no thumbnail. */
internal val VideoIcon: ImageVector by lazy {
    glyph(
        "PlayCircle",
        "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2z" +
            "M10,16.5v-9l6,4.5 -6,4.5z",
    )
}

/** Material's "music_note" glyph (Apache 2.0). */
internal val AudioIcon: ImageVector by lazy {
    glyph("MusicNote", "M12,3v10.55c-0.59,-0.34 -1.27,-0.55 -2,-0.55 -2.21,0 -4,1.79 -4,4s1.79,4 4,4 4,-1.79 4,-4V7h4V3h-6z")
}

/** Material's "sort" glyph (Apache 2.0): the date sort button. */
internal val SortIcon: ImageVector by lazy {
    glyph("Sort", "M3,18h6v-2H3v2z M3,6v2h18V6H3z M3,13h12v-2H3v2z")
}

/** Material's "chat_bubble" glyph (Apache 2.0): "go to the message". */
internal val MessageIcon: ImageVector by lazy {
    glyph("ChatBubble", "M20,2H4c-1.1,0 -2,0.9 -2,2v18l4,-4h14c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2z")
}

/** Material's "download" glyph (Apache 2.0): save to the device. */
internal val SaveIcon: ImageVector by lazy {
    glyph("Download", "M19,9h-4V3H9v6H5l7,7 7,-7z M5,18v2h14v-2H5z")
}
