package com.drdisagree.teledrive.core.library

import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * `Biblioteca/catalogo.json`, written exactly like Python's `json.dump(..., ensure_ascii=False,
 * indent=2)` so that both tools produce the same bytes for the same data.
 */
object CatalogJson {
    const val VERSION = 1
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx")

    fun now(clock: () -> Long = System::currentTimeMillis): String =
        OffsetDateTime.ofInstant(java.time.Instant.ofEpochMilli(clock()), ZoneOffset.UTC).format(stamp)

    fun parse(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    fun empty(now: String): JsonObject = buildJsonObject {
        put("versao", VERSION)
        put("atualizado", now)
        put("jogos", JsonArray(emptyList()))
    }

    fun games(catalog: JsonObject): List<JsonObject> =
        catalog["jogos"]?.jsonArray?.map { it.jsonObject } ?: emptyList()

    fun paths(game: JsonObject): List<String> =
        game["arquivos"]?.jsonArray?.mapNotNull { it.jsonObject["caminho"]?.jsonPrimitive?.content }
            ?: emptyList()

    fun id(game: JsonObject): String = game["id"]?.jsonPrimitive?.content ?: ""

    fun sizes(game: JsonObject): List<Long> =
        game["arquivos"]?.jsonArray?.map { it.jsonObject["tamanho"]!!.jsonPrimitive.content.toLong() }
            ?: emptyList()

    fun hashes(game: JsonObject): List<String> =
        game["arquivos"]?.jsonArray?.map { it.jsonObject["sha256"]!!.jsonPrimitive.content } ?: emptyList()

    /** The game record of the Python tool (`montar_jogo`), field for field. */
    fun game(
        id: String,
        title: String,
        system: String,
        item: LibraryItem,
        cloudPaths: List<String>,
        cover: String?,
        now: String,
        metaName: String = item.name
    ): JsonObject {
        val full = "roms/$system/${item.relative}"
        val meta = LibraryScanner.nameMeta(metaName, full)
        val suffix = LibraryScanner.suffix(item.name).removePrefix(".").lowercase()
        val format = if (item.isFolder) suffix.ifEmpty { "pasta" } else suffix.ifEmpty { "arquivo" }
        return buildJsonObject {
            put("id", id)
            put("titulo", title)
            put("sistema", system)
            put("plataforma", LibrarySystems.platformLabel(system))
            put("tipo", if (item.isFolder) "pasta" else "arquivo")
            put("formato", format)
            put("title_id", JsonNull)
            put("titulo_ordenacao", meta.sortTitle)
            put("regiao", meta.regions?.let { r -> buildJsonArray { r.forEach { add(JsonPrimitive(it)) } } } ?: JsonNull)
            put("idioma", if (meta.portuguese) JsonPrimitive("pt-BR") else JsonNull)
            put("capa", cover?.let { JsonPrimitive(it) } ?: JsonNull)
            put("arquivos", buildJsonArray {
                item.files.zip(cloudPaths).forEach { (f, p) ->
                    add(buildJsonObject {
                        put("caminho", p)
                        put("tamanho", f.size)
                        put("sha256", f.sha256!!)
                    })
                }
            })
            // What the emulator opens, when the game has several files: the scanner puts it first.
            if (!item.isFolder && cloudPaths.size > 1) put("abrir", cloudPaths.first())
            put("tamanho_total", item.size)
            put("adicionado", now)
        }
    }

    /** Sorted like Python's `jogos.sort(key=(sistema, titulo.lower()))`; the sort is stable. */
    fun sorted(games: List<JsonObject>): List<JsonObject> =
        games.sortedWith(
            compareBy<JsonObject>({ it["sistema"]?.jsonPrimitive?.content ?: "" })
                .thenBy { (it["titulo"]?.jsonPrimitive?.content ?: "").lowercase() }
        )

    /** The catalog with a new game list and stamp; fields this code does not know are kept. */
    fun withGames(base: JsonObject, games: List<JsonObject>, now: String): JsonObject {
        val out = LinkedHashMap<String, JsonElement>(base)
        out["versao"] = out["versao"] ?: JsonPrimitive(VERSION)
        out["atualizado"] = JsonPrimitive(now)
        out["jogos"] = JsonArray(sorted(games))
        return JsonObject(out)
    }

    fun encode(value: JsonElement): String = StringBuilder().also { write(value, it, 0) }.toString()

    private fun write(v: JsonElement, out: StringBuilder, level: Int) {
        val pad = "  ".repeat(level + 1)
        when (v) {
            is JsonObject -> if (v.isEmpty()) out.append("{}") else {
                out.append("{\n")
                var first = true
                for ((k, x) in v) {
                    if (!first) out.append(",\n")
                    first = false
                    out.append(pad)
                    quote(k, out)
                    out.append(": ")
                    write(x, out, level + 1)
                }
                out.append('\n').append("  ".repeat(level)).append('}')
            }
            is JsonArray -> if (v.isEmpty()) out.append("[]") else {
                out.append("[\n")
                var first = true
                for (x in v) {
                    if (!first) out.append(",\n")
                    first = false
                    out.append(pad)
                    write(x, out, level + 1)
                }
                out.append('\n').append("  ".repeat(level)).append(']')
            }
            JsonNull -> out.append("null")
            is JsonPrimitive -> if (v.isString) quote(v.content, out) else out.append(v.content)
        }
    }

    private fun quote(s: String, out: StringBuilder) {
        out.append('"')
        for (c in s) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c == '\b' -> out.append("\\b")
                c == '\u000c' -> out.append("\\f")
                c < ' ' -> out.append("\\u%04x".format(c.code))
                else -> out.append(c)
            }
        }
        out.append('"')
    }
}
