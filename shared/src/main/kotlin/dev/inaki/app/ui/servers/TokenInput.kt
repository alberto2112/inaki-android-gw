package dev.inaki.app.ui.servers

import dev.inaki.core.tls.PairingCode

/**
 * A registration token as it is being written. The server makes it of eight base32 characters
 * (`A-Z`, `2-7`) shown as `XXXX-XXXX`, and takes it in any case, with the dash or without it.
 */
object TokenInput {
    const val LENGTH = 8
    const val BLOCK = 4

    /** The characters of [text] a token can have. A zero can only be an O, and an eight a B. */
    fun clean(text: String): String = text.uppercase()
        .replace('0', 'O')
        .replace('8', 'B')
        .filter { it in 'A'..'Z' || it in '2'..'7' }
        .take(LENGTH)

    /** One may be an I or an L, so it is not guessed; nine looks like nothing a token has. */
    fun hasOneOrNine(text: String): Boolean = '1' in text || '9' in text

    fun format(token: String): String = if (token.length <= BLOCK) token else "${token.take(BLOCK)}-${token.drop(BLOCK)}"

    /**
     * What [new] says once written over the selection [start]..[end] of [old]: a whole token or a
     * link pasted there takes the place of everything, and anything else is a plain edit.
     */
    fun edited(old: String, start: Int, end: Int, new: String): String {
        val tail = old.length - end
        if (new.length < start + tail) return new
        val inserted = new.substring(start, new.length - tail)
        return if (isLink(inserted) || (inserted.length >= LENGTH && clean(inserted).length == LENGTH)) inserted else new
    }
}

enum class TokenStatus { EMPTY, PARTIAL, COMPLETE, NEVER_ONE_OR_NINE, QR, QR_WITHOUT_ADDRESS }

private const val QR_START = "inaki://"

private fun isLink(text: String) = "://" in text

internal fun isQr(text: String) = text.trim().startsWith(QR_START, ignoreCase = true)

/** The token of the code, without its dash, also when the code is the text of a QR. */
val ServerFormState.token: String
    get() = TokenInput.clean(if (isLink(code)) PairingCode.parse(code)?.token.orEmpty() else code)

val ServerFormState.tokenStatus: TokenStatus
    get() = when {
        oneOrNine -> TokenStatus.NEVER_ONE_OR_NINE
        isLink(code) -> if (url.isBlank()) TokenStatus.QR_WITHOUT_ADDRESS else TokenStatus.QR
        token.isEmpty() -> TokenStatus.EMPTY
        token.length < TokenInput.LENGTH -> TokenStatus.PARTIAL
        else -> TokenStatus.COMPLETE
    }

/**
 * The form with [text] as its code. The text of a QR is kept whole, as it may carry the pin of the
 * server, and when it says where the server is it also fills the address of a NEW server; one
 * already saved is never moved by a code. A damaged QR changes nothing but [ServerFormState.problem].
 */
fun ServerFormState.withCode(text: String): ServerFormState {
    val calm = copy(problem = problem.takeUnless { it == FormProblem.INVALID_CODE || it == FormProblem.INCOMPLETE_TOKEN })
    if (!isLink(text)) {
        return calm.copy(code = TokenInput.format(TokenInput.clean(text)), oneOrNine = TokenInput.hasOneOrNine(text))
    }
    val code = PairingCode.parse(text)?.takeIf { TokenInput.clean(it.token).length == TokenInput.LENGTH }
        ?: return copy(problem = FormProblem.INVALID_CODE)
    val read = calm.copy(code = text.trim(), oneOrNine = false)
    val address = code.address?.takeIf { id == null } ?: return read
    // An alias taken from an address follows it; one the person wrote stays.
    val ownAlias = alias.takeUnless { it.isBlank() || it == url.removePrefix("https://") }
    return read.copy(
        url = address,
        port = code.port?.toString().orEmpty(),
        alias = ownAlias ?: address.removePrefix("https://"),
    )
}

/**
 * The form with [text] as its address. The text of a QR pasted there is read as the code of a new
 * server. One typed key by key is left alone until [withTypedQr], as half of it would be damaged.
 */
fun ServerFormState.withAddress(text: String): ServerFormState {
    val start = text.indexOf(QR_START, ignoreCase = true)
    val oneKey = text.dropLast(1) == url || url.dropLast(1) == text
    return if (id != null || start < 0 || oneKey) copy(url = text) else withCode(text.substring(start))
}

/** The form with the QR that was typed as the address of a new server, if there is one, read. */
internal fun ServerFormState.withTypedQr(): ServerFormState {
    if (id != null || !isQr(url)) return this
    val read = copy(url = "").withCode(url)
    return if (read.problem == FormProblem.INVALID_CODE) copy(problem = read.problem) else read
}
