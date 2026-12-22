package com.drdisagree.teledrive.presentation.shell

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Who made a system. Each maker keeps one colour everywhere; no brand logos are drawn. */
enum class SystemMaker(val color: Color) {
    NINTENDO(Color(0xFFC8102E)),
    SONY(Color(0xFF1F6FC4)),
    SEGA(Color(0xFFA86A00)),
    MICROSOFT(Color(0xFF3C7A3C)),
    ATARI(Color(0xFFB5541C)),
    ARCADE(Color(0xFF7A3FA0)),
    OTHER(Color(0xFF8B9098))
}

/** The physical shape of a system, drawn as a small line icon in the tree and the tables. */
enum class SystemKind { CARTRIDGE, DISC, HANDHELD, COMPUTER, ARCADE }

private val ARCADE_SYSTEMS =
    "arcade mame fbneo fba cps cps1 cps2 cps3 neogeo naomi naomi2 naomigd atomiswave daphne model2 model3 stv triforce type-x"
        .split(' ')

object SystemStyle {

    private val makers: Map<String, SystemMaker> = buildMap {
        "nes famicom fds snes sfc n64 n64dd gb gbc gba nds 3ds n3ds gc gamecube wii wiiu switch switch2 virtualboy pokemini gameandwatch satellaview sufami sgb"
            .split(' ').forEach { put(it, SystemMaker.NINTENDO) }
        "psx ps1 ps2 ps3 ps4 ps5 psp psvita".split(' ').forEach { put(it, SystemMaker.SONY) }
        "megadrive genesis megadrivejp mastersystem gamegear saturn dreamcast segacd megacd megacdjp sega32x sg1000 sg-1000 mark3 pico"
            .split(' ').forEach { put(it, SystemMaker.SEGA) }
        "xbox xbox360".split(' ').forEach { put(it, SystemMaker.MICROSOFT) }
        "atari2600 atari5200 atari7800 atari800 atarijaguar atarijaguarcd atarilynx atarist atarixe"
            .split(' ').forEach { put(it, SystemMaker.ATARI) }
        ARCADE_SYSTEMS.forEach { put(it, SystemMaker.ARCADE) }
    }

    private val kinds: Map<String, SystemKind> = buildMap {
        "gb gbc gba nds 3ds n3ds psp psvita gamegear atarilynx lynx ngp ngpc wonderswan wonderswancolor virtualboy pokemini gameandwatch"
            .split(' ').forEach { put(it, SystemKind.HANDHELD) }
        "psx ps1 ps2 ps3 ps4 saturn dreamcast segacd megacd megacdjp gc gamecube wii wiiu pcenginecd 3do cdimono1 xbox xbox360 neogeocd amigacd32"
            .split(' ').forEach { put(it, SystemKind.DISC) }
        ARCADE_SYSTEMS.forEach { put(it, SystemKind.ARCADE) }
        "dos pc windows c64 amiga amiga1200 amiga600 msx msx2 zxspectrum amstradcpc atarist x68000 pc88 pc98 apple2 scummvm macintosh"
            .split(' ').forEach { put(it, SystemKind.COMPUTER) }
    }

    fun maker(systemId: String): SystemMaker = makers[systemId.lowercase()] ?: SystemMaker.OTHER

    fun kind(systemId: String): SystemKind = kinds[systemId.lowercase()] ?: SystemKind.CARTRIDGE

    fun icon(kind: SystemKind): ImageVector = when (kind) {
        SystemKind.CARTRIDGE -> Cartridge
        SystemKind.DISC -> Disc
        SystemKind.HANDHELD -> Handheld
        SystemKind.COMPUTER -> Computer
        SystemKind.ARCADE -> Arcade
    }

    private fun circle(cx: Float, cy: Float, r: Float) =
        "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0"

    private fun lineIcon(name: String, vararg paths: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            paths.forEach { d ->
                addPath(
                    pathData = addPathNodes(d),
                    fill = null,
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = 1.8f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round
                )
            }
        }.build()

    val Cartridge = lineIcon(
        "Cartridge",
        "M5 3h14v14h-2v4H7v-4H5z", "M8.5 6.5h7v5h-7zM10 21v-2.5M14 21v-2.5"
    )
    val Disc = lineIcon(
        "Disc",
        circle(12f, 12f, 9f), circle(12f, 12f, 2.6f), "M12 6a6 6 0 0 1 6 6"
    )
    val Handheld = lineIcon(
        "Handheld",
        "M7.5 2.5h9a2 2 0 0 1 2 2v15a2 2 0 0 1-2 2h-9a2 2 0 0 1-2-2v-15a2 2 0 0 1 2-2z",
        "M8.5 5.5h7v6h-7zM8 16h4M10 14v4", circle(15.3f, 16f, 0.9f)
    )
    val Computer = lineIcon(
        "Computer",
        "M4.5 4h15a1.5 1.5 0 0 1 1.5 1.5v9a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 14.5v-9A1.5 1.5 0 0 1 4.5 4z",
        "M12 16v4M8 20h8"
    )
    val Arcade = lineIcon(
        "Arcade",
        "M6 21V8l2-5h9l1 5-2 4v2l2 2v5z", "M9 6.5h6M10 14.5h4"
    )
}
