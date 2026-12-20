package dev.inaki.core.api

/** Outcome of a conditional avatar download. */
sealed interface AvatarDownload {
    /** The file was written; [version] is the server's ETag without quotes. */
    data class Fresh(val version: String, val size: Long) : AvatarDownload

    /** `304`: the version the caller sent is still current; the cached file stays. */
    data object NotModified : AvatarDownload
}

/** The avatar upload failures a screen shows, told apart from the server's envelope. */
enum class AvatarProblem {
    /** `403 solo_operadores`: only operators change avatars. */
    NOT_OPERATOR,

    /** `400 imagen_invalida`: the server could not read the bytes as an image. */
    INVALID_IMAGE,

    /** `413 avatar_demasiado_grande`: above 2 MiB. */
    TOO_LARGE,
    ;

    companion object {
        /** The problem [error] stands for, or null for any other failure (network, 5xx...). */
        fun of(error: ApiResult.HttpError): AvatarProblem? = when {
            error.error == "solo_operadores" || error.status == 403 -> NOT_OPERATOR
            error.error == "imagen_invalida" || error.status == 400 -> INVALID_IMAGE
            error.error == "avatar_demasiado_grande" || error.status == 413 -> TOO_LARGE
            else -> null
        }
    }
}
