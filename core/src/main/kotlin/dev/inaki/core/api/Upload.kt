package dev.inaki.core.api

import okhttp3.RequestBody

/** One file part of a multipart message. */
class Upload(val fileName: String, val mimeType: String, val body: RequestBody)
