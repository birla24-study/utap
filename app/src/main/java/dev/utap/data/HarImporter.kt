package dev.utap.data

import org.json.JSONObject
import java.net.URI
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.Base64
import kotlin.math.roundToInt

object HarImporter {
    fun import(rawText: String, idStart: Long = 1L): Result<List<Packet>> = runCatching {
        require(rawText.isNotBlank()) { "Import file is empty" }
        val root = parseJsonObject(rawText)
        val packets = when {
            root.has("log") -> {
                val log = root.getJSONObject("log")
                val entries = log.getJSONArray("entries")
                val utap = log.optJSONObject("creator")?.optString("name") == "uTap"
                List(entries.length()) { i ->
                    try {
                        fromEntry(entries.getJSONObject(i), Math.addExact(idStart, i.toLong()), utap)
                    } catch (e: Exception) {
                        throw IllegalArgumentException("HAR entry ${i + 1} is invalid: ${e.message}", e)
                    }
                }
            }
            root.has("events") -> PacketJsonCodec.decodeAll(root.getJSONArray("events"))
            root.has("favorites") -> root.getJSONArray("favorites").mapObjects {
                PacketJsonCodec.decode(it.getJSONObject("packet"))
            }
            else -> error("Unsupported file format. Choose HAR, uTap packet, or favorites JSON.")
        }
        require(packets.isNotEmpty()) { "No importable packets found in file" }
        require(packets.distinctBy { it.id }.size == packets.size) { "File contains duplicate packet IDs" }
        packets
    }.recoverCatching { throw IllegalArgumentException("Import failed: ${it.message}", it) }

    private fun fromEntry(entry: JSONObject, id: Long, utap: Boolean): Packet {
        val req = entry.getJSONObject("request")
        val resp = entry.optJSONObject("response") ?: JSONObject()
        val meta = entry.optJSONObject("_utap") ?: JSONObject()
        val uri = URI(req.getString("url"))
        val host = uri.rawAuthority?.substringAfterLast('@').orEmpty()
        require(host.isNotBlank()) { "Request URL is missing a host" }
        val path = uri.rawPath.orEmpty().ifEmpty { "/" } + (uri.rawQuery?.let { "?$it" } ?: "")
        require(uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) { "Only HTTP and HTTPS request URLs are supported" }
        val method = req.getString("method")
        val protocol = version(req.optString("httpVersion", resp.optString("httpVersion")))
        val status = resp.nullableInt("status")?.takeIf { it > 0 }
        val request = body(req, req.optJSONObject("postData"), meta.optBoolean("requestBodyDecoded", true), uri.scheme, utap)
        val response = body(resp, resp.optJSONObject("content"), meta.optBoolean("responseBodyDecoded", true))
        val truncated = meta.optBoolean("truncated")
        val note = listOf(meta.optString("decodingNote"), request.note, response.note)
            .filter(String::isNotBlank).joinToString("\n")

        val timestamp = try {
            OffsetDateTime.parse(entry.optString("startedDateTime")).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            System.currentTimeMillis()
        }
        return Packet(
            id = id, timestamp = timestamp, app = meta.optString("app", "Unknown app"),
            packageName = meta.optString("packageName"), uid = meta.nullableInt("uid"), pid = meta.optInt("pid"),
            host = host, path = path, method = method, protocol = protocol, status = status,
            durationMs = entry.optDouble("time").takeIf { it.isFinite() && it >= 0 }?.roundToInt(),
            bytes = listOf(req to request, resp to response).sumOf { (part, body) ->
                part.optLong("headersSize", -1).coerceAtLeast(0) +
                    (part.optLong("bodySize", -1).takeIf { it >= 0 } ?: body.bytes.size.toLong())
            },
            connectionId = meta.optString("connectionId"), streamId = meta.nullableInt("streamId"),
            truncated = truncated, decodingNote = note, direction = if (status == null) "Request" else "Response",
            requestHeaders = request.headers, responseHeaders = response.headers,
            request = request.preview("$method $path $protocol"),
            response = response.preview(listOfNotNull(status?.let { "${version(resp.optString("httpVersion", protocol))} $it" },
                resp.optString("statusText").takeIf(String::isNotBlank)).joinToString(" ")),
            requestBodyBase64 = BodyPreview.base64(request.bytes), responseBodyBase64 = BodyPreview.base64(response.bytes),
            requestBodyDecoded = request.decoded, responseBodyDecoded = response.decoded,
            requestComplete = meta.optBoolean("requestComplete", !truncated && request.note.isBlank()),
            responseComplete = meta.optBoolean("responseComplete", status != null && !truncated && response.note.isBlank()),
        )
    }

    private fun version(raw: String) = when (raw.uppercase()) {
        "H2", "HTTP/2.0", "HTTP/2" -> "HTTP/2"
        "H3", "HTTP/3.0", "HTTP/3" -> "HTTP/3"
        "" -> "HTTP"
        else -> raw.uppercase()
    }

    private data class HarBody(val headers: String, val bytes: ByteArray, val decoded: Boolean, val note: String) {
        fun preview(startLine: String): String {
            val head = listOf(startLine, headers).filter(String::isNotBlank).joinToString("\n")
            if (bytes.isEmpty()) return head
            val body = BodyPreview.prepare(bytes, headers, decoded)
            if (body.error.isNotBlank()) return "$head\n\n${body.error}"
            val display = when (body.kind) {
                BodyKind.BINARY, BodyKind.IMAGE -> "Binary body · ${bytes.size} bytes"
                BodyKind.PROTOBUF, BodyKind.GRPC -> runCatching { BodyPreview.format(body, headers) }
                    .getOrElse { "Binary body · ${bytes.size} bytes" }
                else -> body.text
            }
            return "$head\n\n$display"
        }
    }

    private fun body(
        message: JSONObject, content: JSONObject?, alreadyDecoded: Boolean, scheme: String? = null, legacyPost: Boolean = false,
    ): HarBody {
        val lines = message.optJSONArray("headers")?.mapObjects {
            "${it.getString("name")}: ${it.getString("value")}"
        }.orEmpty().toMutableList()
        if (scheme.equals("http", true)) {
            lines.removeAll { it.startsWith(":scheme:", true) }
            lines.add(0, ":scheme: http")
        }
        val mime = content?.optString("mimeType").orEmpty()
        if (mime.isNotBlank() && lines.none { it.startsWith("content-type:", true) }) lines.add("Content-Type: $mime")
        val headers = lines.joinToString("\n")
        val text = content?.takeUnless { it.isNull("text") }?.getString("text")
        val encoding = content?.optString("encoding", content.optString("_encoding")).orEmpty()
        // Older uTap versions omitted the encoding marker for binary POSTs. Their bodySize
        // was the original byte length, which distinguishes Base64 from literal ASCII text.
        val legacyBytes = if (legacyPost && text != null && encoding.isEmpty() &&
            text.length > message.optLong("bodySize", -1) && message.optLong("bodySize", -1) > 0) {
            runCatching { Base64.getDecoder().decode(text) }.getOrNull()
                ?.takeIf { it.size.toLong() == message.optLong("bodySize") }
        } else null
        val bytes = when {
            text == null -> byteArrayOf()
            legacyBytes != null -> legacyBytes
            encoding.equals("base64", true) -> try {
                Base64.getDecoder().decode(text.filterNot(Char::isWhitespace))
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("Invalid Base64 body encoding", e)
            }
            encoding.isBlank() || encoding.equals("utf-8", true) -> text.toByteArray(BodyPreview.charset(headers))
            else -> error("Unsupported HAR body encoding: $encoding")
        }
        val missing = text == null && (message.optLong("bodySize") > 0 || (content?.optLong("size") ?: 0) > 0)
        val note = when {
            missing -> "HAR did not include body content"
            !alreadyDecoded -> "HAR retained the raw compressed body"
            else -> ""
        }
        return HarBody(headers, bytes, bytes.isNotEmpty() && alreadyDecoded && legacyBytes == null, note)
    }
}
