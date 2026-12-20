package io.github.kuddev.pebrel.mobile.connection

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

internal const val TRANSFER_LIMIT = 10 * 1024 * 1024
internal const val UPLOAD_BLOCK = 64 * 1024
internal data class SharedFile(val id: String, val name: String, val size: Long)
internal data class FileListing(val outbox: String, val files: List<SharedFile>, val blocks: Boolean)
internal class PendingUpload(val name: String, val bytes: ByteArray) {
    val id = UUID.randomUUID().toString()
    val digest by lazy { fileDigest(bytes) }
    var confirmed = 0
}
internal fun fileDigest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
    .joinToString("") { "%02x".format(it) }

internal class PiFiles(private val invitation: PiReaderInvitation) {
    private val url = invitation.url.newBuilder().addPathSegments("v1/files").build()
    private val client = PinnedDesktopTls.client(TailnetSockets.client(OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).callTimeout(100, TimeUnit.SECONDS)
        .readTimeout(75, TimeUnit.SECONDS).writeTimeout(75, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false).build()), invitation.pin)

    private suspend fun <T> request(builder: Request.Builder, read: (Response) -> T): T {
        TailnetSockets.awaitReady(url.host)
        return suspendCancellableCoroutine { waiter ->
            waiter.context.ensureActive()
            val call = client.newCall(builder.header("Authorization", "Bearer ${invitation.token}").build())
            waiter.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    waiter.resumeWith(Result.failure(e))
                }
                override fun onResponse(call: Call, response: Response) {
                    waiter.resumeWith(runCatching {
                        response.use {
                            if (!it.isSuccessful) throw DesktopRpcFailure(when (it.code) {
                                401, 403 -> "pi_reader_auth"
                                404, 405 -> "pi_update"
                                409 -> "file_changed"
                                413 -> "file_limit"
                                400 -> "file_invalid"
                                else -> "file_unavailable"
                            })
                            read(it)
                        }
                    })
                }
            })
        }
    }

    private fun json(response: Response): JSONObject {
        val source = checkNotNull(response.body).source()
        check(!source.request(128 * 1024L + 1))
        return JSONObject(source.readUtf8())
    }

    suspend fun list(): FileListing = request(Request.Builder().url(url)) {
        val data = json(it)
        val rows = data.getJSONArray("files")
        check(data.getInt("version") == 1 && rows.length() <= 100)
        FileListing(data.getString("outbox"), List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            val name = row.getString("name")
            check(name.isNotBlank() && name.length <= 120 && name.none { c -> c.isISOControl() || c in "/\\:" })
            SharedFile(row.getString("id"), name, row.getLong("size")).also { file ->
                check(file.id.matches(Regex("[0-9a-f]{64}")) && file.size in 0L..TRANSFER_LIMIT.toLong())
            }
        }, data.optInt("chunkBytes") == UPLOAD_BLOCK)
    }

    suspend fun upload(name: String, bytes: ByteArray) = upload(PendingUpload(name, bytes)) {}

    suspend fun upload(file: PendingUpload, progress: (Int) -> Unit): String = with(file) {
        if (bytes.size > TRANSFER_LIMIT) throw DesktopRpcFailure("file_limit")
        val blocks = bytes.size > UPLOAD_BLOCK
        val target = url.newBuilder().addQueryParameter("name", name).addQueryParameter("id", id)
        if (blocks) target.addQueryParameter("total", bytes.size.toString())
        var path: String? = null
        do {
            currentCoroutineContext().ensureActive()
            val offset = confirmed
            val count = minOf(bytes.size - offset, UPLOAD_BLOCK)
            if (blocks) target.setQueryParameter("offset", offset.toString())
            val receipt = request(Request.Builder().url(target.build()).header("X-Content-SHA256", digest)
                .post(bytes.toRequestBody("application/octet-stream".toMediaType(), offset, count))) { json(it) }
            check(receipt.getString("id") == id && receipt.getString("sha256") == digest &&
                receipt.getLong("size") == bytes.size.toLong())
            val next = offset + count
            if (next < bytes.size) {
                check(!receipt.has("path") && receipt.getLong("received") == next.toLong())
            } else {
                val saved = receipt.getString("path")
                check(saved.length <= 2048 && saved.none(Char::isISOControl) &&
                    saved.replace('\\','/').endsWith("/Inbox/$id/$name"))
                path = saved
            }
            confirmed = next
            progress(next)
        } while (confirmed < bytes.size)
        checkNotNull(path)
    }

    suspend fun download(file: SharedFile): ByteArray {
        check(file.size in 0L..TRANSFER_LIMIT.toLong())
        val target = url.newBuilder().addQueryParameter("file", file.id).build()
        return request(Request.Builder().url(target)) {
            val body = checkNotNull(it.body)
            check(body.contentLength() == file.size && !body.source().request(file.size + 1))
            val bytes = body.bytes()
            check(bytes.size.toLong() == file.size && fileDigest(bytes) == it.header("X-Content-SHA256"))
            bytes
        }
    }

    fun close() {
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }
}
