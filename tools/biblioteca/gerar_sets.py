"""Gera `sets.tsv.gz`: os jogos oficiais de cada sistema, para o BC Cloud mostrar o que falta.

Fonte: listas No-Intro e Redump reunidas em libretro-database (CC-BY-SA-4.0). Fica um titulo por jogo;
regioes, revisoes e discos do mesmo jogo viram uma linha so. Saem homebrew, prototipos, demos, piratas,
BIOS, relancamentos digitais e coletaneas modernas.

Formato: `#codigo<TAB>versao da lista` abre um sistema; depois `titulo<TAB>regioes` (U, E, J, O).
"""
import collections
import gzip
import re
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.parse import quote
from urllib.request import Request, urlopen

from teledrive_biblioteca import chave_titulo

BASE = "https://raw.githubusercontent.com/libretro/libretro-database/master/"
N, R, D = "metadat/no-intro/", "metadat/redump/", "dat/"
LISTAS = {
    "nes": [N + "Nintendo - Nintendo Entertainment System"], "fds": [N + "Nintendo - Family Computer Disk System"],
    "snes": [N + "Nintendo - Super Nintendo Entertainment System"], "n64": [N + "Nintendo - Nintendo 64"],
    "n64dd": [N + "Nintendo - Nintendo 64DD"], "gb": [N + "Nintendo - Game Boy"],
    "gbc": [N + "Nintendo - Game Boy Color"], "gba": [N + "Nintendo - Game Boy Advance"],
    "nds": [N + "Nintendo - Nintendo DS"], "n3ds": [N + "Nintendo - Nintendo 3DS", N + "Nintendo - New Nintendo 3DS"],
    "virtualboy": [N + "Nintendo - Virtual Boy"], "pokemini": [N + "Nintendo - Pokemon Mini"],
    "satellaview": [N + "Nintendo - Satellaview"], "sufami": [N + "Nintendo - Sufami Turbo"],
    "gc": [R + "Nintendo - GameCube"], "wii": [R + "Nintendo - Wii"], "wiiu": [D + "Nintendo - Wii U"],
    "switch": [D + "Nintendo - Nintendo Switch"],
    "mastersystem": [N + "Sega - Master System - Mark III"], "gamegear": [N + "Sega - Game Gear"],
    "megadrive": [N + "Sega - Mega Drive - Genesis"], "sega32x": [N + "Sega - 32X"], "sg-1000": [N + "Sega - SG-1000"],
    "megacd": [R + "Sega - Mega-CD - Sega CD"], "saturn": [R + "Sega - Saturn"], "dreamcast": [R + "Sega - Dreamcast"],
    "naomi": [R + "Sega - Naomi"], "naomi2": [R + "Sega - Naomi 2"],
    "psx": [R + "Sony - PlayStation"], "ps2": [R + "Sony - PlayStation 2"], "ps3": [R + "Sony - PlayStation 3"],
    "psp": [R + "Sony - PlayStation Portable"], "psvita": [N + "Sony - PlayStation Vita"],
    "xbox": [R + "Microsoft - Xbox"], "xbox360": [R + "Microsoft - Xbox 360"],
    "atari2600": [N + "Atari - 2600"], "atari5200": [N + "Atari - 5200"], "atari7800": [N + "Atari - 7800"],
    "atarijaguar": [N + "Atari - Jaguar"], "atarilynx": [N + "Atari - Lynx"],
    "pcengine": [N + "NEC - PC Engine - TurboGrafx 16"], "supergrafx": [N + "NEC - PC Engine SuperGrafx"],
    "pcenginecd": [R + "NEC - PC Engine CD - TurboGrafx-CD"], "pcfx": [R + "NEC - PC-FX"],
    "ngp": [N + "SNK - Neo Geo Pocket"], "ngpc": [N + "SNK - Neo Geo Pocket Color"], "neogeocd": [R + "SNK - Neo Geo CD"],
    "colecovision": [N + "Coleco - ColecoVision"], "intellivision": [N + "Mattel - Intellivision"],
    "vectrex": [N + "GCE - Vectrex"], "odyssey2": [N + "Magnavox - Odyssey2"], "channelf": [N + "Fairchild - Channel F"],
    "wonderswan": [N + "Bandai - WonderSwan"], "wonderswancolor": [N + "Bandai - WonderSwan Color"],
    "3do": [R + "The 3DO Company - 3DO"],
}
FORA = re.compile(
    r"\((?:[^)]*[\s,-])?(?:Aftermarket|Unl|Pirate|Beta|Proto|Possible Proto|Demo|Sample|Test Program|Program|Kiosk|Promo|"
    r"Hack|Homebrew|Virtual Console|Switch Online|Evercade|Atari Flashback|Animal Crossing|Digital|Collection|25th Anniversary Edition|Classics|"
    r"Limited Run Games|Switch|Steam|Retro-Bit[^)]*|iam8bit|Extract|Family BASIC|e-Reader|Bootleg|Debug|Trade Demo|"
    r"Tech Demo|Taikenban|Video|Update|DLC|Theme|Addon|GameCube|Wii|PS2|LodgeNet|Competition Cart[^)]*)(?:\s+[\d.]+)?"
    r"(?:[\s,][^)]*)?\)|\[BIOS\]|\[b\d?\]|BIOS\b", re.I)
SERVICO = re.compile(r"\b(?:Diagnostics?|System Test|Test (?:Program|Cartridge|Cart)|Tester|Production Test|Development Card|Firmware Update|FW Update|FW|Aging Cartridge|Wide-Boy(?:64)?)\b", re.I)
EUA = {"USA", "World", "Canada", "North America"}
EUROPA = {"Europe", "World", "Germany", "France", "Spain", "Italy", "UK", "United Kingdom", "Netherlands", "Sweden",
          "Australia", "Scandinavia", "Portugal", "Greece", "Denmark", "Finland", "Norway", "Poland", "Russia", "PAL"}
JAPAO = {"Japan", "World"}


def regioes(nome: str) -> set:
    achou = {p.strip() for g in re.findall(r"\(([^)]*)\)", nome) for p in g.split(",")}
    r = {letra for letra, grupo in (("U", EUA), ("E", EUROPA), ("J", JAPAO)) if achou & grupo}
    return r or {"O"}


def titulos(texto: str) -> dict:
    """{chave: (titulo, regioes)} dos jogos oficiais."""
    juntos = collections.OrderedDict()
    for bloco in re.split(r"^game \(", texto, flags=re.M)[1:]:
        nome = re.search(r'^\s*(?:name|comment) "([^"]+)"', bloco, re.M)
        if not nome:
            continue
        arquivo = re.search(r'rom \( name "([^"]+)"', bloco)
        completo = nome[1] + " " + (arquivo[1] if arquivo else "")
        if FORA.search(completo):
            continue
        titulo = re.sub(r"\s*[\(\[].*$", "", nome[1]).strip()
        if SERVICO.search(titulo) or titulo.startswith("Arcade Legends") or "25th Anniversary" in titulo:
            continue
        chave = chave_titulo(titulo)
        if not chave:
            continue
        r = regioes(nome[1])
        antes = juntos.get(chave)
        # O nome mostrado e o do lancamento americano, quando existe.
        melhor = titulo if antes is None or ("U" in r and "U" not in antes[1]) else antes[0]
        juntos[chave] = (melhor, r | (antes[1] if antes else set()))
    return juntos


def baixar(item):
    codigo, listas = item
    juntos, versoes = {}, []
    for lista in listas:
        with urlopen(Request(BASE + quote(lista) + ".dat", headers={"User-Agent": "biblioteca-jogos/1"}), timeout=60) as r:
            texto = r.read().decode("utf-8", "replace")
        v = re.search(r'version "([^"]+)"', texto)
        versoes.append(v[1] if v else "")
        for k, (t, reg) in titulos(texto).items():
            juntos[k] = (juntos[k][0], juntos[k][1] | reg) if k in juntos else (t, reg)
    return codigo, max(versoes), juntos


def main() -> int:
    linhas = []
    with ThreadPoolExecutor(8) as pool:
        for codigo, versao, juntos in pool.map(baixar, LISTAS.items()):
            linhas.append(f"#{codigo}\t{versao}")
            linhas += [f"{t}\t{''.join(sorted(r))}" for t, r in sorted(juntos.values(), key=lambda x: x[0].lower())]
            print(f"{codigo:<16}{len(juntos):>6}  EUA {sum('U' in r for _, r in juntos.values()):>5}  {versao}")
    destino = Path(sys.argv[1] if len(sys.argv) > 1 else Path(__file__).with_name("sets.tsv.gz"))
    with open(destino, "wb") as f, gzip.GzipFile(fileobj=f, mode="wb", mtime=0) as g:
        g.write(("\n".join(linhas) + "\n").encode("utf-8"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
