package dev.inaki.desktop.audio

import dev.inaki.desktop.chat.glyph

// Material glyphs (Apache 2.0), the ones of the 5 seconds with a five drawn for them.
internal val PlayIcon by lazy { glyph("Play", "M8,5v14l11,-7z") }
internal val PauseIcon by lazy { glyph("Pause", "M6,19h4V5H6zM14,5v14h4V5z") }
internal val PreviousTrackIcon by lazy { glyph("PreviousTrack", "M6,6h2v12H6zM9.5,12l8.5,6V6z") }
internal val NextTrackIcon by lazy { glyph("NextTrack", "M6,18l8.5,-6L6,6v12zM16,6v12h2V6h-2z") }
internal val HeadphonesIcon by lazy {
    glyph(
        "Headphones",
        "M12,1c-4.97,0 -9,4.03 -9,9v7c0,1.66 1.34,3 3,3h3v-8H5v-2c0,-3.87 3.13,-7 7,-7s7,3.13 7,7v2h-4v8h3" +
            "c1.66,0 3,-1.34 3,-3v-7c0,-4.97 -4.03,-9 -9,-9z",
    )
}
private const val FIVE = "M10,10h4v1.2h-2.7v1.2H14v4h-4v-1.2h2.7v-1.6H10z"
internal val Back5Icon by lazy {
    glyph("Back5", "M12,5V1L7,6l5,5V7c3.31,0 6,2.69 6,6s-2.69,6 -6,6s-6,-2.69 -6,-6H4c0,4.42 3.58,8 8,8s8,-3.58 8,-8s-3.58,-8 -8,-8z$FIVE")
}
internal val Forward5Icon by lazy {
    glyph("Forward5", "M12,5V1l5,5l-5,5V7c-3.31,0 -6,2.69 -6,6s2.69,6 6,6s6,-2.69 6,-6h2c0,4.42 -3.58,8 -8,8s-8,-3.58 -8,-8s3.58,-8 8,-8z$FIVE")
}
