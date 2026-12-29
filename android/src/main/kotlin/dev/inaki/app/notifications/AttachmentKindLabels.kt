package dev.inaki.app.notifications

import androidx.annotation.StringRes
import dev.inaki.app.R

/** The word a preview puts between parentheses for this kind of file. */
@get:StringRes
val AttachmentKind.labelRes: Int
    get() = when (this) {
        AttachmentKind.AUDIO -> R.string.preview_kind_audio
        AttachmentKind.PHOTO -> R.string.preview_kind_photo
        AttachmentKind.VIDEO -> R.string.preview_kind_video
        AttachmentKind.DOCUMENT -> R.string.preview_kind_document
        AttachmentKind.ARTIFACT -> R.string.preview_kind_artifact
    }
