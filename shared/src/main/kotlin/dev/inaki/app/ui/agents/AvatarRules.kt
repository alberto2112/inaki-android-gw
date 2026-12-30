package dev.inaki.app.ui.agents

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.AvatarProblem
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.servers.ServerError
import dev.inaki.core.servers.ServerResult
import kotlin.math.max

/** What an agent's default color is derived from: stable for that agent of that server. */
val AgentKey.avatarSeed: String get() = "$serverId/$agentId"

/** Container and content color (ARGB) of each avatar color, fixed so they read the same in light and dark. */
val AVATAR_COLORS: List<Pair<Long, Long>> = listOf(
    0xFFCECBF6 to 0xFF3C3489,
    0xFF9FE1CB to 0xFF085041,
    0xFFF5C4B3 to 0xFF712B13,
    0xFFF4C0D1 to 0xFF72243E,
    0xFFB5D4F4 to 0xFF0C447C,
    0xFFC0DD97 to 0xFF27500A,
    0xFFFAC775 to 0xFF633806,
    0xFFD3D1C7 to 0xFF444441,
)

/** The color an avatar gets until the person picks one: stable for its [seed]. */
fun defaultAvatarColor(seed: String): Int = Math.floorMod(seed.hashCode(), AVATAR_COLORS.size)

/** What `PUT /v1/agents/{id}/avatar` takes (agent-avatar S10): a picked image is shrunk to it before it is sent. */
object AvatarLimits {
    /** Longest side sent: the server crops to a 512 px square, so this leaves room for the crop. */
    const val MAX_SIDE = 1024

    /** The server's body cap is 2 MiB; stay under it with room for the envelope. */
    const val MAX_BYTES = 2 * 1024 * 1024 - 64 * 1024

    /** JPEG qualities tried in order until the result fits [MAX_BYTES]. */
    private val QUALITIES = intArrayOf(90, 80, 65, 50)

    /** The size [width]×[height] shrinks to so its long side is at most [maxSide]; never enlarges. */
    fun fit(width: Int, height: Int, maxSide: Int = MAX_SIDE): Pair<Int, Int> {
        val longSide = max(width, height)
        if (longSide <= maxSide || width <= 0 || height <= 0) return width to height
        val scale = maxSide.toDouble() / longSide
        return max(1, Math.round(width * scale).toInt()) to max(1, Math.round(height * scale).toInt())
    }

    /** What [jpeg] gives at the best quality that fits [MAX_BYTES]; null when it cannot, or even the lowest does not. */
    fun best(jpeg: (quality: Int) -> ByteArray?): ByteArray? {
        for (quality in QUALITIES) {
            val bytes = jpeg(quality) ?: return null
            if (bytes.size <= MAX_BYTES) return bytes
        }
        return null
    }
}

/** Why a photo change did not go through; the screen shows a message for each. */
enum class AvatarError {
    NOT_OPERATOR, INVALID_IMAGE, TOO_LARGE,

    /** The picked image could not be read or shrunk to fit on this device. */
    UNREADABLE,

    /** Any other failure: no network, a server error. */
    FAILED,
    ;

    companion object {
        /** The error [result] stands for, or null when it succeeded. */
        fun of(result: ServerResult<*>): AvatarError? = when (result) {
            is ServerResult.Ok -> null
            is ServerResult.Err -> {
                val cause = (result.error as? ServerError.Api)?.cause
                when ((cause as? ApiResult.HttpError)?.let(AvatarProblem::of)) {
                    AvatarProblem.NOT_OPERATOR -> NOT_OPERATOR
                    AvatarProblem.INVALID_IMAGE -> INVALID_IMAGE
                    AvatarProblem.TOO_LARGE -> TOO_LARGE
                    null -> FAILED
                }
            }
        }
    }
}
