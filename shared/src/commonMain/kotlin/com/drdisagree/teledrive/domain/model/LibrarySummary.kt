package com.drdisagree.teledrive.domain.model

import com.drdisagree.teledrive.data.local.entity.LibrarySystemRow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** [games] is null while the catalog is unknown; the screen then falls back to [files]. */
data class LibrarySystem(
    val folderId: String,
    val id: String,
    val name: String,
    val games: Int?,
    val files: Int,
    val bytes: Long,
    /** Bytes that reached the cloud; [bytes] also has what is still waiting to be sent. */
    val cloudBytes: Long = bytes
)

data class LibrarySummary(val systems: List<LibrarySystem> = emptyList()) {
    val isEmpty: Boolean get() = systems.isEmpty()
    val totalBytes: Long get() = systems.sumOf { it.bytes }
    val cloudBytes: Long get() = systems.sumOf { it.cloudBytes }
}

/** What Biblioteca/catalogo.json says: games per system id, plus the platform label it uses. */
data class LibraryCatalog(
    val gamesBySystem: Map<String, Int>,
    val platformBySystem: Map<String, String>
) {
    companion object {
        /** Null when the text is not a catalog. A game is counted once per distinct id. */
        fun parse(text: String): LibraryCatalog? {
            val games = runCatching {
                Json.parseToJsonElement(text).jsonObject["jogos"]?.jsonArray
            }.getOrNull() ?: return null
            val ids = HashSet<String>()
            val counts = HashMap<String, Int>()
            val platforms = HashMap<String, String>()
            games.forEachIndexed { index, element ->
                val game = element as? JsonObject ?: return@forEachIndexed
                val system = game["sistema"]?.jsonPrimitive?.content ?: return@forEachIndexed
                val id = game["id"]?.jsonPrimitive?.content ?: "$system#$index"
                if (!ids.add(id)) return@forEachIndexed
                counts[system.lowercase()] = (counts[system.lowercase()] ?: 0) + 1
                game["plataforma"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                    ?.let { platforms.putIfAbsent(system.lowercase(), it) }
            }
            return LibraryCatalog(counts, platforms)
        }
    }
}

object LibrarySummaryBuilder {

    private val friendlyNames = mapOf(
        "nes" to "NES", "snes" to "SNES", "gb" to "Game Boy", "gbc" to "Game Boy Color",
        "gba" to "Game Boy Advance", "n64" to "Nintendo 64", "nds" to "Nintendo DS",
        "megadrive" to "Mega Drive", "genesis" to "Mega Drive", "mastersystem" to "Master System",
        "gamegear" to "Game Gear", "saturn" to "Saturn", "dreamcast" to "Dreamcast",
        "psx" to "PlayStation 1", "ps1" to "PlayStation 1", "ps2" to "PlayStation 2",
        "ps3" to "PlayStation 3", "psp" to "PSP", "psvita" to "PS Vita",
        "pcengine" to "PC Engine", "atari2600" to "Atari 2600", "neogeo" to "Neo Geo",
        "gamecube" to "GameCube", "wii" to "Wii", "wiiu" to "Wii U", "switch" to "Switch",
        "xbox" to "Xbox", "xbox360" to "Xbox 360", "pc" to "PC", "windows" to "PC", "dos" to "DOS",
        "fds" to "Famicom Disk System", "famicom" to "Famicom", "sfc" to "Super Famicom",
        "sgb" to "Super Game Boy", "satellaview" to "Satellaview", "sufami" to "Sufami Turbo",
        "n64dd" to "Nintendo 64DD", "gc" to "GameCube", "n3ds" to "Nintendo 3DS", "3ds" to "Nintendo 3DS",
        "switch2" to "Switch 2", "virtualboy" to "Virtual Boy", "pokemini" to "Pokémon Mini",
        "gameandwatch" to "Game & Watch", "ps4" to "PlayStation 4", "ps5" to "PlayStation 5",
        "segacd" to "Sega CD", "megacd" to "Mega-CD", "megacdjp" to "Mega-CD (JP)",
        "megadrivejp" to "Mega Drive (JP)", "mark3" to "Mark III", "sg-1000" to "SG-1000",
        "sega32x" to "Sega 32X", "pico" to "Sega Pico", "arcade" to "Arcade", "mame" to "MAME",
        "fbneo" to "FinalBurn Neo", "fba" to "FinalBurn Alpha", "cps" to "Capcom CPS",
        "cps1" to "Capcom CPS-1", "cps2" to "Capcom CPS-2", "cps3" to "Capcom CPS-3", "naomi" to "NAOMI",
        "naomi2" to "NAOMI 2", "naomigd" to "NAOMI GD-ROM", "atomiswave" to "Atomiswave", "daphne" to "Daphne",
        "model2" to "Sega Model 2", "model3" to "Sega Model 3", "stv" to "Sega ST-V", "triforce" to "Triforce",
        "type-x" to "Taito Type X", "neogeocd" to "Neo Geo CD", "ngp" to "Neo Geo Pocket",
        "ngpc" to "Neo Geo Pocket Color", "atari5200" to "Atari 5200", "atari7800" to "Atari 7800",
        "atari800" to "Atari 800", "atarijaguar" to "Atari Jaguar", "atarijaguarcd" to "Atari Jaguar CD",
        "atarilynx" to "Atari Lynx", "atarist" to "Atari ST", "atarixe" to "Atari XE",
        "pcenginecd" to "PC Engine CD", "supergrafx" to "SuperGrafx", "pcfx" to "PC-FX",
        "tg16" to "TurboGrafx-16", "tg-cd" to "TurboGrafx-CD", "pc88" to "PC-88", "pc98" to "PC-98",
        "colecovision" to "ColecoVision", "intellivision" to "Intellivision", "odyssey2" to "Odyssey 2",
        "videopac" to "Videopac", "vectrex" to "Vectrex", "channelf" to "Channel F",
        "arcadia" to "Arcadia 2001", "astrocde" to "Bally Astrocade", "3do" to "3DO",
        "cdimono1" to "Philips CD-i", "amiga" to "Amiga", "amiga600" to "Amiga 600",
        "amiga1200" to "Amiga 1200", "amigacd32" to "Amiga CD32", "cdtv" to "Amiga CDTV",
        "c64" to "Commodore 64", "vic20" to "VIC-20", "plus4" to "Commodore Plus/4",
        "amstradcpc" to "Amstrad CPC", "gx4000" to "Amstrad GX4000", "zxspectrum" to "ZX Spectrum",
        "zx81" to "ZX81", "zxnext" to "ZX Spectrum Next", "msx" to "MSX", "msx1" to "MSX1", "msx2" to "MSX2",
        "msxturbor" to "MSX Turbo R", "x1" to "Sharp X1", "x68000" to "Sharp X68000", "fmtowns" to "FM Towns",
        "fm7" to "FM-7", "apple2" to "Apple II", "apple2gs" to "Apple IIGS", "macintosh" to "Macintosh",
        "scummvm" to "ScummVM", "wonderswan" to "WonderSwan", "wonderswancolor" to "WonderSwan Color",
        "supervision" to "Supervision", "megaduck" to "Mega Duck", "pico8" to "PICO-8", "openbor" to "OpenBOR",
        "ports" to "Ports", "steam" to "Steam"
    )

    fun displayName(systemId: String, catalogPlatform: String? = null): String {
        val key = systemId.lowercase()
        return friendlyNames[key] ?: catalogPlatform ?: systemId
    }

    /**
     * Systems with no files and no games are left out. The trash never reaches here: the rows are
     * counted without trashed files.
     */
    fun build(rows: List<LibrarySystemRow>, catalog: LibraryCatalog?): LibrarySummary {
        val systems = rows.mapNotNull { row ->
            val key = row.name.lowercase()
            // a system the list does not have yet has no game count: its files are shown instead
            val games = catalog?.gamesBySystem?.get(key)
            if (row.files == 0 && (games ?: 0) == 0) return@mapNotNull null
            LibrarySystem(
                folderId = row.folderId,
                id = row.name,
                name = displayName(row.name, catalog?.platformBySystem?.get(key)),
                games = games,
                files = row.files,
                bytes = row.bytes,
                cloudBytes = row.cloudBytes
            )
        }
        return LibrarySummary(systems.sortedBy { it.name.lowercase() })
    }
}
