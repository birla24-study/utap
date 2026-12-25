package dev.utap.data

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream

/** Local tools, bounded decompression, and schema-free binary previews. No network requests. */
object BodyInspection {
    const val LIMIT = 1048576
    fun unzip(data: ByteArray, encoding: String = ""): ByteArray {
        val encodings=encoding.split(',').map {it.trim().lowercase()}.filter {it.isNotEmpty() && it!="identity"}
        if(encodings.size>1) return encodings.reversed().fold(data) { bytes, type -> unzip(bytes,type) }
        require(encodings.isEmpty() || encodings.single() in listOf("gzip","deflate","br")) { "Unsupported compression format: $encoding" }
        val gzip = encoding.contains("gzip", true) || (data.size >= 2 && data[0] == 0x1f.toByte() && data[1] == 0x8b.toByte())
        val input = when { encoding.trim().equals("br",true) -> org.brotli.dec.BrotliInputStream(ByteArrayInputStream(data)); gzip -> GZIPInputStream(ByteArrayInputStream(data)); encoding.contains("deflate", true) -> InflaterInputStream(ByteArrayInputStream(data)); else -> return data }
        return input.use { stream ->
            val out=java.io.ByteArrayOutputStream(); val buffer=ByteArray(8192)
            while(true) { val n=stream.read(buffer); if(n<0) break; require(out.size()+n<=LIMIT) { "Decompressed size exceeds 1 MB" };out.write(buffer,0,n) }
            out.toByteArray()
        }
    }
    fun pretty(text: String): String = when(val value = JSONTokener(text).nextValue()) {
        is JSONObject -> value.toString(2)
        is JSONArray -> value.toString(2)
        else -> error("Content is not a JSON object or array")
    }
    fun hex(data: ByteArray): String = data.take(16384).chunked(16).mapIndexed { line, bytes ->
        "%06x  ".format(line*16) + bytes.joinToString(" ") { "%02x".format(it.toInt() and 255) }.padEnd(47) + "  " + bytes.map { if(it.toInt() in 32..126) it.toInt().toChar() else '.' }.joinToString("")
    }.joinToString("\n") + if(data.size > 16384) "\n… Hex preview limited to first 16 KB" else ""
    fun preview(data: ByteArray, headers: String = ""): String {
        if(data.isEmpty()) return "(Empty body)"
        val encoding = headers.lineSequence().firstOrNull { it.startsWith("content-encoding:", true) }?.substringAfter(':')?.trim().orEmpty()
        val decoded = runCatching { unzip(data, encoding) }.getOrElse { return "Decompression failed or body incomplete: ${it.message}\n\n" + hex(data) }
        if(headers.contains("application/grpc", true)) return grpc(decoded, headers.contains("grpc-encoding: gzip", true))
        val text = decoded.toString(Charsets.UTF_8)
        if(text.count { it == '\uFFFD' || (it.code < 32 && it !in "\n\r\t") } > text.length / 20) return "Binary body · ${decoded.size} bytes\n\n" + hex(decoded)
        if(text.trimStart().startsWith("{") || text.trimStart().startsWith("[")) return runCatching { pretty(text) }.getOrDefault(text)
        if(headers.contains("application/x-www-form-urlencoded", true)) return text.split('&').joinToString("\n") { entry ->
            val name = entry.substringBefore('='); val value = entry.substringAfter('=', "")
            runCatching { "${URLDecoder.decode(name, "UTF-8")}: ${URLDecoder.decode(value, "UTF-8")}" }.getOrDefault(entry)
        }
        return text
    }
    fun grpc(data: ByteArray, gzip: Boolean): String {
        val out = StringBuilder(); var offset = 0; var messages = 0
        while(offset + 5 <= data.size && messages < 64) {
            val compressed = data[offset].toInt() and 255
            val size = (1..4).fold(0L) { acc, i -> (acc shl 8) or (data[offset+i].toLong() and 255) }
            if(size > LIMIT || size > data.size - offset - 5) break
            var payload = data.copyOfRange(offset+5, offset+5+size.toInt())
            if(compressed == 1) {
                if(!gzip) { out.append("Compressed gRPC message requires grpc-encoding: gzip\n"); break }
                payload = runCatching { unzip(payload, "gzip") }.getOrElse { out.append("gRPC decompression failed: ${it.message}\n"); break }
            } else if(compressed != 0) break
            out.append("gRPC message ${++messages} · ${payload.size} bytes\n")
            out.append(runCatching { protobuf(payload) }.getOrElse { hex(payload) }).append('\n')
            offset += 5 + size.toInt()
        }
        if(offset < data.size) out.append("Remaining ${data.size-offset} bytes: incomplete message or unknown format\n")
        return out.toString().ifBlank { "gRPC body is empty" }
    }
    fun protobuf(data: ByteArray): String {
        var offset = 0; var fields = 0
        fun varint(): Long { var n = 0L; for(i in 0..9) { require(offset < data.size) { "Incomplete varint" }; val b = data[offset++].toInt() and 255; n = n or ((b and 127).toLong() shl (7*i)); if(b and 128 == 0) return n }; error("varint too long") }
        val out = StringBuilder("Protobuf fields (no schema)\n")
        while(offset < data.size && fields++ < 256) {
            val tag = varint(); val field = tag ushr 3; require(field > 0) { "Invalid field" }
            val value = when((tag and 7).toInt()) {
                0 -> varint().toString()
                1 -> { require(offset+8 <= data.size); val b = data.copyOfRange(offset,offset+8); offset+=8; "fixed64 0x"+b.reversed().joinToString("") { "%02x".format(it.toInt() and 255) } }
                2 -> { val size = varint(); require(size in 0..(data.size-offset).toLong()); val b = data.copyOfRange(offset,offset+size.toInt()); offset+=size.toInt(); val text = b.toString(Charsets.UTF_8); if(text.all { it >= ' ' && it != '\uFFFD' }) JSONObject.quote(text) else "bytes(${b.size}) " + Base64.getEncoder().encodeToString(b) }
                5 -> { require(offset+4 <= data.size); val b = data.copyOfRange(offset,offset+4); offset+=4; "fixed32 0x"+b.reversed().joinToString("") { "%02x".format(it.toInt() and 255) } }
                else -> error("Unknown wire type")
            }
            out.append("Field $field: $value\n")
        }
        if(offset < data.size) out.append("… Field preview limit: 256\n")
        return out.toString()
    }
    fun transform(tool: String, text: String): String = when(tool) {
        "JSON Format" -> pretty(text)
        "Base64 Decode" -> Base64.getDecoder().decode(text.filterNot {it.isWhitespace()}).toString(Charsets.UTF_8)
        "Base64 Encode" -> Base64.getEncoder().encodeToString(text.toByteArray())
        "URL Decode" -> URLDecoder.decode(text, "UTF-8")
        "URL Encode" -> URLEncoder.encode(text, "UTF-8")
        "Hex → Text" -> { val h = text.replace(Regex("\\s+"), ""); require(h.length % 2 == 0); h.chunked(2).map { it.toInt(16).toByte() }.toByteArray().toString(Charsets.UTF_8) }
        "Text → Hex" -> hex(text.toByteArray())
        "Brotli Decompress" -> unzip(Base64.getDecoder().decode(text.filterNot {it.isWhitespace()}), "br").toString(Charsets.UTF_8)
        "Gzip Decompress" -> unzip(Base64.getDecoder().decode(text.filterNot {it.isWhitespace()}), "gzip").toString(Charsets.UTF_8)
        "Protobuf" -> protobuf(Base64.getDecoder().decode(text.filterNot {it.isWhitespace()}))
        else -> text
    }
    val tools = listOf("JSON Format", "Base64 Decode", "Base64 Encode", "URL Decode", "URL Encode", "Text → Hex", "Hex → Text", "Gzip Decompress", "Brotli Decompress", "Protobuf")
}
