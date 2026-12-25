#!/usr/bin/env python3
"""Biblioteca de jogos na nuvem do TeleDrive.

A nuvem e a pasta onde o TeleDrive monta o drive: T:\\ no Windows, ~/TeleDrive no Linux.
Dentro dela, Biblioteca/ espelha a arvore de ROMs do ES-DE/EmuDeck usada na BC 250:

    Biblioteca/
      catalogo.json              lista de jogos com tamanho e SHA-256 de cada arquivo
      roms/<sistema>/<arquivo>   mesmo caminho relativo que o jogo tem em <raiz-local>/roms

Assim um jogo baixado volta para exatamente o caminho que os atalhos da Steam e do ES-DE
esperam, e "remover" apaga so a copia local: a nuvem nunca e alterada por baixar/remover.

Comandos (todos aceitam --json para o Nexo ou outro programa ler a saida):
    adicionar  copia um arquivo ou pasta de jogo para a nuvem e registra no catalogo
    levantar   so le E:\\Jogos: por sistema, quantos jogos, tamanho, o que ja esta no catalogo
    lote       envia varios jogos (um sistema por vez, do menor ao maior), com retomada
    listar     mostra os jogos da nuvem e se cada um esta instalado localmente
    baixar     copia um jogo da nuvem para a pasta local, conferindo o SHA-256
    remover    apaga a copia local de um jogo (so se a nuvem tiver o mesmo conteudo)
    verificar  confere o SHA-256 das copias locais (ou da nuvem, com --nuvem-tambem)
    status     diz se a nuvem esta montada (codigo de saida 7 = nuvem indisponivel)

So usa a biblioteca padrao do Python 3.8+.
"""
from __future__ import annotations

import argparse
import datetime as _dt
import gzip
import hashlib
import json
import os
import platform
import re
import shutil
import sqlite3
import sys
import tempfile
import time
import unicodedata
from urllib.error import HTTPError
from urllib.parse import quote
from urllib.request import Request, urlopen
from pathlib import Path

VERSAO_CATALOGO = 1
BLOCO = 4 * 1024 * 1024
PARCIAL = ".teledrive-parcial"

# Nome da pasta em E:\Jogos (fabricante\sistema) -> nome do sistema no ES-DE/EmuDeck.
SISTEMAS = {
    "famicom disk system": "fds",
    "game & watch": "gameandwatch",
    "game boy": "gb",
    "game boy advance": "gba",
    "game boy color": "gbc",
    "gamecube": "gc",
    "nes": "nes",
    "nintendo 3ds": "n3ds",
    "nintendo 64": "n64",
    "nintendo ds": "nds",
    "pokémon mini": "pokemini",
    "super nintendo": "snes",
    "switch": "switch",
    "switch 2": "switch2",
    "virtual boy": "virtualboy",
    "wii": "wii",
    "wii u": "wiiu",
    "dreamcast": "dreamcast",
    "game gear": "gamegear",
    "master system": "mastersystem",
    "mega drive": "megadrive",
    "saturn": "saturn",
    "sega 32x": "sega32x",
    "sg-1000": "sg-1000",
    "playstation": "psx",
    "playstation 2": "ps2",
    "playstation 3": "ps3",
    "playstation 4": "ps4",
    "playstation 5": "ps5",
    "ps vita": "psvita",
    "psp": "psp",
    "atari 2600": "atari2600",
    "atari 5200": "atari5200",
    "atari 7800": "atari7800",
    "atari st": "atarist",
    "jaguar": "atarijaguar",
    "lynx": "atarilynx",
    "neo geo pocket": "ngp",
    "neo geo pocket color": "ngpc",
    "pc engine": "pcengine",
    "supergrafx": "supergrafx",
}

NOMES_PLATAFORMA = {v: k.title() for k, v in SISTEMAS.items()}


# --------------------------------------------------------------------------------------------
# Caminhos padrao


def nuvem_padrao() -> Path:
    if platform.system() == "Windows":
        return Path("T:/Biblioteca")
    return Path.home() / "TeleDrive" / "Biblioteca"


def local_padrao() -> Path:
    """Raiz que contem roms/<sistema>. Na BC 250 e o HD externo, como no ES-DE/EmuDeck."""
    env = os.environ.get("TELEDRIVE_BIBLIOTECA_LOCAL")
    if env:
        return Path(env)
    bc250 = Path("/home/deck/HD1TB")
    if bc250.is_dir():
        return bc250
    return Path.home() / "Jogos"


# --------------------------------------------------------------------------------------------
# Utilidades


class Saida:
    def __init__(self, como_json: bool):
        self.json = como_json

    def evento(self, tipo: str, **dados):
        if self.json:
            print(json.dumps({"evento": tipo, **dados}, ensure_ascii=False), flush=True)

    def texto(self, msg: str):
        if not self.json:
            print(msg, flush=True)

    def erro(self, msg: str, codigo: int = 1) -> int:
        if self.json:
            print(json.dumps({"evento": "erro", "mensagem": msg}, ensure_ascii=False), flush=True)
        else:
            print(f"ERRO: {msg}", file=sys.stderr, flush=True)
        return codigo


def agora() -> str:
    return _dt.datetime.now(_dt.timezone.utc).replace(microsecond=0).isoformat()


def tamanho_legivel(n: int) -> str:
    for unidade in ("B", "KB", "MB", "GB", "TB"):
        if n < 1024 or unidade == "TB":
            return f"{n:.0f} {unidade}" if unidade == "B" else f"{n:.1f} {unidade}"
        n /= 1024
    return str(n)


REGIOES = {
    "usa": "US", "us": "US", "europe": "EU", "eu": "EU", "japan": "JP", "jp": "JP",
    "brazil": "BR", "br": "BR", "world": "WORLD", "korea": "KR", "spain": "ES",
    "france": "FR", "germany": "DE", "italy": "IT", "china": "CN", "asia": "AS",
}


# Fliperama: o arquivo tem nome em codigo ("avsp.zip"), que nao pode mudar porque o emulador o
# exige. O titulo vem da tabela do MAME; BIOS nao e jogo e nao vira atalho.
SISTEMAS_ARCADE = {"arcade", "atomiswave", "cps1", "cps2", "cps3", "fbneo", "mame", "model2", "model3",
                   "naomi", "naomi2", "neogeo"}
_nomes_arcade: dict = {}


def nome_arcade(sistema: str | None, arquivo: str):
    """Titulo do fliperama, "" se for BIOS, None se nao for fliperama ou for desconhecido."""
    if sistema not in SISTEMAS_ARCADE:
        return None
    if not _nomes_arcade:
        with gzip.open(Path(__file__).with_name("arcade_nomes.tsv.gz"), "rt", encoding="utf-8") as f:
            _nomes_arcade.update(linha.rstrip("\n").split("\t", 1) for linha in f)
    codigo = re.sub(r"\.[A-Za-z0-9]{1,5}$", "", arquivo).lower()
    if codigo.startswith("uni-bios"):
        return ""
    versao = re.search(r"-\d[a-z]$", codigo)  # "mslug5-5a": versao alternativa de "mslug5"
    nome = _nomes_arcade.get(codigo)
    if nome is None and versao and _nomes_arcade.get(codigo[:versao.start()]):
        nome = re.sub(r"\s*\(.*$", "", _nomes_arcade[codigo[:versao.start()]]) + f" (versao {versao[0][1:]})"
    # "Fatal Fury / Garou Densetsu (NGM-033)" -> "Fatal Fury (NGM-033)"
    return re.sub(r"^([^(]+?) / [^(]*?(?=\s*(\(|$))", r"\1", nome) if nome else nome


def titulo_do_arquivo(sistema: str | None, arquivo: str) -> str:
    return nome_arcade(sistema, arquivo) or re.sub(r"\.[A-Za-z0-9]{1,5}$", "", arquivo)


def separar_codigo(sistema: str | None, titulo: str) -> tuple:
    """("Rayman Legends", "BLUS31183") a partir de "Rayman Legends [BLUS31183]"; sem codigo, (titulo, None)."""
    padrao = {"ps3": r"[BN][CLP][A-Z]{2}\d{5}", "ps4": r"CUSA\d{5}", "ps5": r"PPSA\d{5}"}.get(sistema)
    m = re.search(rf"\s*[\[(]?\b({padrao})\b[\])]?", titulo) if padrao else None
    if not m:
        return titulo, None
    return (titulo[:m.start()] + titulo[m.end():]).strip(" -") or titulo, m.group(1)


def metadados_do_nome(nome: str, caminho: Path) -> dict:
    """Regiao/idioma pelas etiquetas No-Intro do nome (ex.: "(USA)", "(Brazil)", "(BR)") e por
    pastas como PT-BR. O usuario prefere PT-BR, entao isso fica explicito no catalogo."""
    etiquetas = [t.strip().lower() for grupo in re.findall(r"\(([^)]*)\)", nome)
                 for t in grupo.split(",")]
    regioes = sorted({REGIOES[t] for t in etiquetas if t in REGIOES})
    pt_br = ("BR" in regioes or "pt-br" in str(caminho).lower()
             or re.search(r"\bbr\b", nome.lower()) is not None)
    titulo_base = re.sub(r"\s*[\(\[].*$", "", re.sub(r"\.[A-Za-z0-9]{1,5}$", "", nome)).strip()
    # "Legend of Zelda, The" -> ordena por "legend of zelda"; artigo inicial tambem sai.
    ordenacao = re.sub(r",\s*(the|a|an|o|a|os|as)$", "", titulo_base, flags=re.I)
    ordenacao = re.sub(r"^(the|a|an)\s+", "", ordenacao, flags=re.I).lower()
    return {
        "titulo_ordenacao": ordenacao or titulo_base.lower(),
        "regiao": regioes or None,
        "idioma": "pt-BR" if pt_br else None,
    }


# Acervo publico de capas do Libretro, com os mesmos nomes No-Intro/Redump das ROMs.
CAPAS_LIBRETRO = "https://raw.githubusercontent.com/libretro-thumbnails"
SISTEMAS_LIBRETRO = {
    "nes": "Nintendo - Nintendo Entertainment System", "gb": "Nintendo - Game Boy",
    "gbc": "Nintendo - Game Boy Color", "gba": "Nintendo - Game Boy Advance",
    "snes": "Nintendo - Super Nintendo Entertainment System", "n64": "Nintendo - Nintendo 64",
    "nds": "Nintendo - Nintendo DS", "gc": "Nintendo - GameCube", "wii": "Nintendo - Wii",
    "megadrive": "Sega - Mega Drive - Genesis", "mastersystem": "Sega - Master System - Mark III",
    "gamegear": "Sega - Game Gear", "saturn": "Sega - Saturn", "dreamcast": "Sega - Dreamcast",
    "psx": "Sony - PlayStation", "ps2": "Sony - PlayStation 2", "psp": "Sony - PlayStation Portable",
    "ps3": "Sony - PlayStation 3", "xbox": "Microsoft - Xbox", "atari2600": "Atari - 2600",
    "atari5200": "Atari - 5200", "atari7800": "Atari - 7800", "atarijaguar": "Atari - Jaguar",
    "colecovision": "Coleco - ColecoVision", "sega32x": "Sega - 32X",
    "pcengine": "NEC - PC Engine - TurboGrafx 16", "supergrafx": "NEC - PC Engine SuperGrafx",
    "atarilynx": "Atari - Lynx", "fds": "Nintendo - Family Computer Disk System",
    "sg-1000": "Sega - SG-1000", "virtualboy": "Nintendo - Virtual Boy",
    "ngp": "SNK - Neo Geo Pocket", "ngpc": "SNK - Neo Geo Pocket Color",
    "pokemini": "Nintendo - Pokemon Mini", "atarist": "Atari - ST",
    "n3ds": "Nintendo - Nintendo 3DS", "wiiu": "Nintendo - Wii U",
    "ps4": "Sony - PlayStation 4", "psvita": "Sony - PlayStation Vita",
    "xbox360": "Microsoft - Xbox 360",
}
CAPAS_ARCADE = {"neogeo": ["SNK - Neo Geo"], "atomiswave": ["Atomiswave"]}


ROMANOS = {"ii": "2", "iii": "3", "iv": "4", "v": "5", "vi": "6", "vii": "7", "viii": "8", "ix": "9"}
_indices_de_capas: dict = {}
# Jogos que o acervo guarda com outro titulo: nome na colecao -> nome no acervo.
APELIDOS_DE_CAPA = {
    "nes": {
        "The Legend of Zelda II - The Adventure of Link": "Zelda II - The Adventure of Link",
        "G.I. Joe": "G.I. Joe - A Real American Hero",
        "Hudson's Adventure Island II": "Adventure Island II",
        "Takahashi Meijin no Bouken Shima IV": "Takahashi Meijin no Bouken Jima IV",
        "The Adventures of Captain Comic": "Captain Comic - The Adventure",
        "Transformers Tatakae! Chou Robotto Seimeitai - Convoy no Nazo": "Transformers - Comvoy no Nazo",
    },
}


def chave_titulo(nome: str) -> str:
    """Titulo sem etiquetas, artigos, acentos e pontuacao: "Megaman II [BR]" == "Mega Man 2 (USA)"."""
    texto = unicodedata.normalize("NFKD", re.sub(r"\s*[\(\[].*$", "", nome))
    texto = "".join(c for c in texto if not unicodedata.combining(c)).lower().replace("'", "").replace("_", " ")
    palavras = [ROMANOS.get(p, p) for p in re.findall(r"[a-z0-9]+", texto) if p not in ("the", "and")]
    if len(palavras) > 1:  # "A Nightmare on..." == "Nightmare on..., A"
        palavras = palavras[1:] if palavras[0] == "a" else palavras[:-1] if palavras[-1] == "a" else palavras
    return "".join(palavras)


def indice_de_capas(pasta: str) -> dict:
    """{chave do titulo: arquivo da capa} do acervo; um pedido por sistema. {} sem internet."""
    if pasta not in _indices_de_capas:
        indice = {}
        ordem = ("(usa", "world", "europe", "japan")
        try:
            url = (f"https://api.github.com/repos/libretro-thumbnails/{pasta.replace(' ', '_')}"
                   "/git/trees/master:Named_Boxarts")
            with urlopen(Request(url, headers={"User-Agent": "biblioteca-jogos/1"}), timeout=30) as r:
                nomes = [i["path"] for i in json.load(r)["tree"]
                         if i["path"].endswith(".png") and i.get("mode") != "120000"]  # sem links
            nomes.sort(key=lambda n: (next((k for k, o in enumerate(ordem) if o in n.lower()), 9),
                                      n.count("("), n))
            for n in nomes:
                indice.setdefault(chave_titulo(n[:-4]), n)
        except (OSError, ValueError, KeyError):
            pass
        _indices_de_capas[pasta] = indice
    return _indices_de_capas[pasta]


def capa_libretro(sistema: str, nome: str):
    """URL da capa se ela existir no acervo; None se nao houver ou se estiver sem internet."""
    if sistema in SISTEMAS_ARCADE:
        chave = chave_titulo(titulo_do_arquivo(sistema, nome))
        for acervo in CAPAS_ARCADE.get(sistema, []) + ["FBNeo - Arcade Games", "MAME"]:
            achado = indice_de_capas(acervo).get(chave)
            if achado:
                return f"{CAPAS_LIBRETRO}/{acervo.replace(' ', '_')}/master/Named_Boxarts/{quote(achado)}"
        return None
    pasta = SISTEMAS_LIBRETRO.get(sistema)
    if not pasta:
        return None
    base = re.sub(r"\.[A-Za-z0-9]{1,6}$", "", nome)
    base = {chave_titulo(k): v for k, v in APELIDOS_DE_CAPA.get(sistema, {}).items()}.get(
        chave_titulo(base), base)
    if not re.search(r"\(", base):  # sem regiao (traducoes): so a lista do acervo resolve
        achado = indice_de_capas(pasta).get(chave_titulo(base))
        if achado:
            return f"{CAPAS_LIBRETRO}/{pasta.replace(' ', '_')}/master/Named_Boxarts/{quote(achado)}"
    nomes = [base]
    sem_revisao = re.sub(r"\s*\((v[\d.]+|Rev [^)]*)\)", "", base, flags=re.I)
    titulo = re.sub(r"\s*[\(\[].*$", "", base)
    nomes += [sem_revisao] + [f"{titulo} ({r})" for r in (
        "USA", "USA, Europe", "World", "Europe", "Japan, USA", "Japan, Europe", "Japan")]
    for n in dict.fromkeys(nomes):
        arquivo = re.sub(r'[&*/:`<>?\\|"]', "_", n) + ".png"
        url = f"{CAPAS_LIBRETRO}/{pasta.replace(' ', '_')}/master/Named_Boxarts/{quote(arquivo)}"
        try:
            pedido = Request(url, method="HEAD", headers={"User-Agent": "biblioteca-jogos/1"})
            with urlopen(pedido, timeout=10) as r:
                # Um link simbolico do repositorio volta como texto curto, nao como imagem.
                if r.headers.get("Content-Type", "").startswith("image/"):
                    return url
        except HTTPError:
            continue
        except OSError:
            return None
    achado = indice_de_capas(pasta).get(chave_titulo(base))
    if achado:
        return f"{CAPAS_LIBRETRO}/{pasta.replace(' ', '_')}/master/Named_Boxarts/{quote(achado)}"
    return None


def formato_de(origem: Path) -> str:
    """zar, iso, chd, cso, nes... ou "pasta" para jogos que sao diretorios (ex.: .ps3dir)."""
    if origem.is_dir():
        return origem.suffix.lstrip(".").lower() or "pasta"
    return origem.suffix.lstrip(".").lower() or "arquivo"


def slug(texto: str) -> str:
    texto = texto.lower()
    texto = re.sub(r"\.[a-z0-9]{1,5}$", "", texto)
    texto = re.sub(r"[^a-z0-9]+", "-", texto)
    return texto.strip("-")[:80] or "jogo"


def sha256_arquivo(caminho: Path, progresso=None) -> str:
    h = hashlib.sha256()
    lido = 0
    with open(caminho, "rb") as f:
        while True:
            bloco = f.read(BLOCO)
            if not bloco:
                break
            h.update(bloco)
            lido += len(bloco)
            if progresso:
                progresso(len(bloco))
    return h.hexdigest()


def copiar_com_hash(origem: Path, destino: Path, progresso=None) -> str:
    """Copia em blocos calculando o SHA-256 do que foi lido."""
    h = hashlib.sha256()
    destino.parent.mkdir(parents=True, exist_ok=True)
    with open(origem, "rb") as src, open(destino, "wb") as dst:
        while True:
            bloco = src.read(BLOCO)
            if not bloco:
                break
            h.update(bloco)
            dst.write(bloco)
            if progresso:
                progresso(len(bloco))
        dst.flush()
        os.fsync(dst.fileno())
    return h.hexdigest()


class Progresso:
    """Mostra o andamento a cada ~1 s (texto) ou emite eventos JSON."""

    def __init__(self, saida: Saida, total: int, etapa: str, jogo: str):
        self.saida, self.total, self.etapa, self.jogo = saida, total, etapa, jogo
        self.feito = 0
        self.inicio = self.ultimo = time.monotonic()

    def __call__(self, n: int):
        self.feito += n
        t = time.monotonic()
        if t - self.ultimo < 1 and self.feito < self.total:
            return
        self.ultimo = t
        velocidade = self.feito / max(t - self.inicio, 1e-6)
        if self.saida.json:
            self.saida.evento("progresso", etapa=self.etapa, id=self.jogo, bytes=self.feito,
                              total=self.total, bytes_por_segundo=int(velocidade))
        else:
            pct = 100 * self.feito / self.total if self.total else 100
            print(f"\r  {self.etapa}: {pct:5.1f}%  {tamanho_legivel(self.feito)} de "
                  f"{tamanho_legivel(self.total)}  ({tamanho_legivel(velocidade)}/s)   ",
                  end="", flush=True)
            if self.feito >= self.total:
                print(flush=True)


# --------------------------------------------------------------------------------------------
# Catalogo


class NuvemIndisponivel(Exception):
    pass


def checar_nuvem(raiz_nuvem: Path, criar: bool = False):
    """A nuvem so existe com o TeleDrive aberto e o drive montado (T:\\ ou ~/TeleDrive)."""
    montagem = raiz_nuvem.parent
    if not montagem.is_dir() or (platform.system() != "Windows" and not os.path.ismount(montagem)
                                 and not any(montagem.iterdir())):
        raise NuvemIndisponivel(f"nuvem indisponivel: {montagem} nao esta montado "
                                "(o TeleDrive esta aberto?)")
    if not criar and not raiz_nuvem.is_dir():
        raise NuvemIndisponivel(f"biblioteca ainda nao existe em {raiz_nuvem}")


class Catalogo:
    def __init__(self, raiz_nuvem: Path, criar: bool = False, novo_ok: bool = False):
        checar_nuvem(raiz_nuvem, criar)
        self.raiz = raiz_nuvem
        self.arquivo = raiz_nuvem / "catalogo.json"
        self.dados = {"versao": VERSAO_CATALOGO, "atualizado": agora(), "jogos": []}
        lido = self.ler_do_disco(novo_ok)
        self.existia = lido is not None
        if lido is not None:
            self.dados = lido

    def ler_do_disco(self, novo_ok: bool = False, tentativas: int = 8,
                     espera: float = 2.0) -> dict | None:
        """Le o catalogo da nuvem. Ao trocar o arquivo ele some por 2 a 5 s: se a pasta roms/
        existe, um catalogo ausente (ou lido pela metade) e a troca em andamento, nunca um
        catalogo vazio. Comecar do zero nesse momento apagaria a lista inteira ao salvar."""
        for i in range(tentativas):
            try:
                if self.arquivo.exists():
                    with open(self.arquivo, encoding="utf-8") as f:
                        return json.load(f)
                if novo_ok or not (self.raiz / "roms").is_dir():
                    return None  # biblioteca nova de verdade
            except (json.JSONDecodeError, OSError):
                pass
            if i < tentativas - 1:
                time.sleep(espera)
        raise NuvemIndisponivel(f"catalogo.json de {self.raiz} nao pode ser lido agora (troca "
                                "em andamento?); nada foi alterado, tente de novo")

    @property
    def jogos(self) -> list[dict]:
        return self.dados["jogos"]

    def achar(self, id_ou_titulo: str) -> dict | None:
        alvo = id_ou_titulo.lower()
        for jogo in self.jogos:
            if jogo["id"] == alvo:
                return jogo
        candidatos = [j for j in self.jogos if alvo in j["titulo"].lower()]
        return candidatos[0] if len(candidatos) == 1 else None

    def salvar(self):
        self.dados["atualizado"] = agora()
        self.jogos.sort(key=lambda j: (j["sistema"], j["titulo"].lower()))
        self.raiz.mkdir(parents=True, exist_ok=True)
        # Escreve num arquivo temporario fora da nuvem e copia de uma vez: o TeleDrive so envia
        # o catalogo quando o arquivo fecha, entao nunca sobe um JSON pela metade.
        with tempfile.NamedTemporaryFile("w", encoding="utf-8", suffix=".json",
                                         delete=False) as tmp:
            json.dump(self.dados, tmp, ensure_ascii=False, indent=2)
            temporario = Path(tmp.name)
        try:
            shutil.copyfile(temporario, self.arquivo)
        finally:
            temporario.unlink(missing_ok=True)


def caminho_local(jogo: dict, raiz_local: Path) -> list[Path]:
    return [raiz_local / a["caminho"] for a in jogo["arquivos"]]


def estado_local(jogo: dict, raiz_local: Path) -> str:
    """instalado / parcial / ausente, comparando so a existencia e o tamanho (rapido)."""
    presentes = 0
    for arq, dest in zip(jogo["arquivos"], caminho_local(jogo, raiz_local)):
        if dest.is_file() and dest.stat().st_size == arq["tamanho"]:
            presentes += 1
    if presentes == len(jogo["arquivos"]):
        return "instalado"
    return "parcial" if presentes else "ausente"


# --------------------------------------------------------------------------------------------
# Comandos


def ler_pacote(origem: Path) -> dict | None:
    """Um jogo em pasta pode vir num .tar.zst so, que a loja extrai ao instalar. Ao lado dele, o arquivo
    `<nome>.tar.zst.json` traz o objeto `pacote` do catalogo. None = nao e pacote ou o registro nao serve."""
    if not origem.name.lower().endswith(".tar.zst"):
        return None
    try:
        dados = json.loads(origem.with_name(origem.name + ".json").read_text(encoding="utf-8"))
        p = dados["pacote"]
        pasta, abre = p["pasta"].split("/"), p["abre"].split("/")
        certo = (p["formato"] == "tar.zst" and dados["tamanho"] == origem.stat().st_size
                 and all(type(p[k]) is int and p[k] > 0 for k in ("arquivos", "tamanho"))
                 and len(pasta) > 2 and pasta[0] == "roms" and pasta[1] == origem.parent.name.lower()
                 and not any(x in ("", ".", "..") or "\\" in x or ":" in x for x in pasta + abre))
        return p if certo else None
    except (OSError, ValueError, KeyError, TypeError, AttributeError):
        return None


def montar_jogo(jogo_id: str, titulo: str, sistema: str, origem: Path, registro: list,
                total: int, capa, title_id=None, tipo: str | None = None) -> dict:
    """Registro de um jogo no catalogo (o mesmo para `adicionar` e para `lote`)."""
    pacote = ler_pacote(origem)
    return {
        "id": jogo_id,
        "titulo": titulo,
        "sistema": sistema,
        "plataforma": NOMES_PLATAFORMA.get(sistema, sistema),
        "tipo": tipo or ("arquivo" if origem.is_file() else "pasta"),
        "formato": "tar.zst" if pacote else formato_de(origem),
        "title_id": title_id,
        **metadados_do_nome(nome_arcade(sistema, origem.name) or origem.name, origem),
        "capa": capa,
        "arquivos": registro,
        # O que o emulador abre, quando o jogo tem varios arquivos (o envio poe esse em primeiro).
        **({"abrir": registro[0]["caminho"]} if len(registro) > 1 and (origem.is_file() or sistema == "ps4") else {}),
        # Com pacote, a loja mostra o tamanho ja extraido.
        "tamanho_total": pacote["tamanho"] if pacote else total,
        **({"pacote": pacote} if pacote else {}),
        "adicionado": agora(),
    }


def cmd_adicionar(args, saida: Saida) -> int:
    origem = Path(args.origem).resolve()
    if not origem.exists():
        return saida.erro(f"nao existe: {origem}")
    sistema = args.sistema or SISTEMAS.get(origem.parent.name.lower())
    if not sistema:
        return saida.erro(f"nao sei o sistema de '{origem.parent.name}'; use --sistema "
                          "(nome do ES-DE, ex.: snes, psx, ps2)")
    catalogo = Catalogo(args.nuvem, criar=True)
    titulo = args.titulo or titulo_do_arquivo(sistema, origem.name)
    jogo_id = f"{sistema}/{slug(origem.name)}"
    if catalogo.achar(jogo_id) and not args.substituir:
        return saida.erro(f"ja esta na biblioteca: {jogo_id} (use --substituir)", 2)

    arquivos = [origem] if origem.is_file() else sorted(p for p in origem.rglob("*") if p.is_file())
    base = origem.parent
    total = sum(p.stat().st_size for p in arquivos)
    saida.texto(f"Adicionando {titulo} [{sistema}] — {len(arquivos)} arquivo(s), "
                f"{tamanho_legivel(total)}")
    saida.evento("inicio", etapa="adicionar", id=jogo_id, total=total)
    progresso = Progresso(saida, total, "enviando para a nuvem", jogo_id)
    registro = []
    for arquivo in arquivos:
        relativo = Path("roms") / sistema / arquivo.relative_to(base)
        destino = args.nuvem / relativo
        hash_origem = copiar_com_hash(arquivo, destino, progresso)
        registro.append({"caminho": relativo.as_posix(), "tamanho": arquivo.stat().st_size,
                         "sha256": hash_origem})

    # Confere lendo de volta da nuvem antes de registrar.
    conferencia = Progresso(saida, total, "conferindo na nuvem", jogo_id)
    for arq in registro:
        lido = sha256_arquivo(args.nuvem / arq["caminho"], conferencia)
        if lido != arq["sha256"]:
            return saida.erro(f"a copia na nuvem de {arq['caminho']} difere da original")

    jogo = montar_jogo(jogo_id, titulo, sistema, origem, registro, total,
                       args.capa or capa_libretro(sistema, origem.name), args.title_id)
    catalogo.dados["jogos"] = [j for j in catalogo.jogos if j["id"] != jogo_id] + [jogo]
    catalogo.salvar()
    saida.evento("concluido", etapa="adicionar", id=jogo_id)
    saida.texto(f"OK: {jogo_id} esta na nuvem e confere byte a byte.")
    return 0


def cmd_listar(args, saida: Saida) -> int:
    catalogo = Catalogo(args.nuvem)
    jogos = [j for j in catalogo.jogos if not args.sistema or j["sistema"] == args.sistema]
    linhas = []
    for jogo in jogos:
        estado = estado_local(jogo, args.local)
        linhas.append({**{k: jogo[k] for k in ("id", "titulo", "sistema", "plataforma",
                                               "tamanho_total")},
                       "estado": estado,
                       "caminho_local": str(caminho_local(jogo, args.local)[0])})
    if saida.json:
        print(json.dumps({"evento": "lista", "atualizado": catalogo.dados["atualizado"],
                          "jogos": linhas}, ensure_ascii=False), flush=True)
        return 0
    if not linhas:
        print("Biblioteca vazia.")
        return 0
    marca = {"instalado": "[instalado]", "parcial": "[parcial]  ", "ausente": "[na nuvem] "}
    for l in linhas:
        print(f"{marca[l['estado']]} {l['sistema']:<12} {l['titulo']:<55} "
              f"{tamanho_legivel(l['tamanho_total']):>9}   id: {l['id']}")
    instalados = sum(1 for l in linhas if l["estado"] == "instalado")
    print(f"\n{len(linhas)} jogo(s) na nuvem, {instalados} instalado(s) em {args.local}")
    return 0


def cmd_baixar(args, saida: Saida) -> int:
    catalogo = Catalogo(args.nuvem)
    jogo = catalogo.achar(args.jogo)
    if not jogo:
        return saida.erro(f"jogo nao encontrado (ou nome ambiguo): {args.jogo}")
    if estado_local(jogo, args.local) == "instalado" and not args.forcar:
        saida.texto(f"{jogo['titulo']} ja esta instalado.")
        saida.evento("concluido", etapa="baixar", id=jogo["id"], ja_instalado=True)
        return 0
    livre = shutil.disk_usage(args.local if args.local.exists() else args.local.anchor).free
    if livre < jogo["tamanho_total"] * 1.05:
        return saida.erro(f"espaco insuficiente: precisa {tamanho_legivel(jogo['tamanho_total'])}, "
                          f"livre {tamanho_legivel(livre)}", 3)

    saida.texto(f"Baixando {jogo['titulo']} ({tamanho_legivel(jogo['tamanho_total'])})")
    saida.evento("inicio", etapa="baixar", id=jogo["id"], total=jogo["tamanho_total"])
    progresso = Progresso(saida, jogo["tamanho_total"], "baixando", jogo["id"])
    prontos = []
    try:
        for arq, dest in zip(jogo["arquivos"], caminho_local(jogo, args.local)):
            if dest.is_file() and dest.stat().st_size == arq["tamanho"] and not args.forcar:
                progresso(arq["tamanho"])
                continue
            parcial = dest.with_name(dest.name + PARCIAL)
            lido = copiar_com_hash(args.nuvem / arq["caminho"], parcial, progresso)
            if lido != arq["sha256"]:
                parcial.unlink(missing_ok=True)
                return saida.erro(f"{arq['caminho']} veio diferente da nuvem (SHA-256 nao "
                                  "confere); nada foi instalado. Tente de novo.", 4)
            prontos.append((parcial, dest))
        # Todos conferem: so agora os arquivos ganham o nome final.
        for parcial, dest in prontos:
            os.replace(parcial, dest)
    finally:
        for parcial, _ in prontos:
            if parcial.exists():
                parcial.unlink(missing_ok=True)
    saida.evento("concluido", etapa="baixar", id=jogo["id"],
                 caminho=str(caminho_local(jogo, args.local)[0]))
    saida.texto(f"OK: instalado em {caminho_local(jogo, args.local)[0]}")
    return 0


def cmd_remover(args, saida: Saida) -> int:
    catalogo = Catalogo(args.nuvem)
    jogo = catalogo.achar(args.jogo)
    if not jogo:
        return saida.erro(f"jogo nao encontrado (ou nome ambiguo): {args.jogo}")
    destinos = caminho_local(jogo, args.local)
    existentes = [(a, d) for a, d in zip(jogo["arquivos"], destinos) if d.exists()]
    if not existentes:
        saida.texto(f"{jogo['titulo']} nao esta instalado.")
        saida.evento("concluido", etapa="remover", id=jogo["id"], nada_a_remover=True)
        return 0
    # Seguranca: so apaga o que a nuvem tem igual. Um arquivo local diferente (save, patch,
    # outra versao) nao e apagado.
    for arq, dest in existentes:
        if dest.stat().st_size != arq["tamanho"] or (args.conferir and
                                                     sha256_arquivo(dest) != arq["sha256"]):
            return saida.erro(f"{dest} e diferente da copia na nuvem; nao apaguei nada.", 5)
    for _, dest in existentes:
        dest.unlink()
    saida.evento("concluido", etapa="remover", id=jogo["id"])
    saida.texto(f"OK: copia local de {jogo['titulo']} removida; continua na nuvem.")
    return 0


def cmd_verificar(args, saida: Saida) -> int:
    catalogo = Catalogo(args.nuvem)
    jogos = [catalogo.achar(args.jogo)] if args.jogo else catalogo.jogos
    if None in jogos:
        return saida.erro(f"jogo nao encontrado: {args.jogo}")
    raiz = args.nuvem if args.nuvem_tambem else args.local
    problemas = 0
    for jogo in jogos:
        for arq in jogo["arquivos"]:
            caminho = raiz / arq["caminho"]
            if not caminho.is_file():
                estado = "ausente"
            elif sha256_arquivo(caminho) == arq["sha256"]:
                estado = "ok"
            else:
                estado = "DIFERENTE"
                problemas += 1
            saida.evento("verificado", id=jogo["id"], arquivo=arq["caminho"], estado=estado)
            saida.texto(f"  {estado:<10} {arq['caminho']}")
    saida.texto("Tudo confere." if problemas == 0 else f"{problemas} arquivo(s) com problema.")
    return 0 if problemas == 0 else 6


def cmd_reindexar(args, saida: Saida) -> int:
    """Completa campos que faltam (formato, regiao, idioma, ordenacao) sem copiar nenhum jogo."""
    catalogo = Catalogo(args.nuvem)
    mudou = 0
    for jogo in catalogo.jogos:
        primeiro = Path(jogo["arquivos"][0]["caminho"])
        nome = primeiro.name if jogo["tipo"] == "arquivo" else primeiro.parts[2]
        extra = {"formato": formato_de(Path(nome)) if jogo["tipo"] == "arquivo"
                 else (Path(nome).suffix.lstrip(".").lower() or "pasta"),
                 **metadados_do_nome(nome, primeiro), "capa": None, "title_id": None}
        novos = {k: v for k, v in extra.items() if k not in jogo}
        if not jogo.get("capa"):
            capa = capa_libretro(jogo["sistema"], nome)
            if capa:
                novos["capa"] = capa
        if novos:
            jogo.update(novos)
            mudou += 1
    if mudou:
        catalogo.salvar()
    saida.evento("concluido", etapa="reindexar", jogos_atualizados=mudou)
    saida.texto(f"{mudou} jogo(s) com metadados completados.")
    return 0


def cmd_status(args, saida: Saida) -> int:
    catalogo = Catalogo(args.nuvem)
    if saida.json:
        print(json.dumps({"evento": "status", "nuvem": "disponivel",
                          "versao_catalogo": catalogo.dados.get("versao"),
                          "jogos": len(catalogo.jogos),
                          "atualizado": catalogo.dados.get("atualizado")}, ensure_ascii=False))
    else:
        print(f"Nuvem disponivel em {args.nuvem}: {len(catalogo.jogos)} jogo(s), "
              f"catalogo v{catalogo.dados.get('versao')} atualizado em "
              f"{catalogo.dados.get('atualizado')}")
    return 0


# --------------------------------------------------------------------------------------------
# Lote: levantamento (somente leitura) e envio de muitos jogos, com retomada

RAIZ_JOGOS_PADRAO = Path("E:/Jogos")
ESTADO_PADRAO = Path.home() / ".teledrive-biblioteca"
VELOCIDADE_PADRAO = 12 * 1024 * 1024  # bytes/s, ate haver uma medida real

EXT_JOGO = {
    "nes", "fds", "unf", "sfc", "smc", "fig", "swc", "gb", "gbc", "gba", "nds", "3ds", "cia", "cci",
    "3dsx", "n64", "z64", "v64", "ndd", "md", "gen", "smd", "sms", "gg", "sg", "32x", "68k", "pce",
    "sgx", "chd", "iso", "cso", "cue", "gdi", "cdi", "ccd", "img", "mdf", "nrg", "pbp", "m3u",
    "zip", "7z", "rar", "rvz", "wbfs", "wad", "gcm", "gcz", "ciso", "nsp", "xci", "nsz", "xcz",
    "xex", "zar", "pkg", "vpk", "ws", "wsc", "ngp", "ngc", "a26", "a52", "a78", "st", "stx", "msa",
    "lnx", "jag", "j64", "vb", "vboy", "nfd", "dsk", "adf", "adz", "dms", "ipf", "tap", "tzx",
    "d64", "t64", "prg", "crt", "mx1", "mx2", "rom", "col", "int", "vec", "bin", "min", "pc2",
    "sg1000", "cas", "t88", "d88", "hdf", "hdi", "fdi", "dim", "xdf", "z80", "sna", "p", "81",
}
EXT_APOIO = {  # imagens, videos, saves e textos: nunca sao jogos
    "png", "jpg", "jpeg", "gif", "bmp", "webp", "mp4", "mkv", "avi", "mp3", "ogg", "wav", "flac",
    "txt", "nfo", "html", "htm", "bat", "sh", "srm", "sav", "state", "cfg", "ini", "ips", "ups",
    "bps", "xml", "db", "dat", "url", "lnk", "pdf", "log", "sub", "idx", "tmp",
}
EXT_PASTA = {".ps3dir"}  # pasta que e, ela mesma, um jogo
PASTAS_CONTAINER = {"pt-br"}  # pasta so de organizacao: os jogos de dentro seguem valendo
PASTAS_APOIO = {"media", "mappings", "manuals", "manuais", "images", "covers", "snaps", "saves",
                "states", "screenshots"}
SISTEMAS_DISCO = {"psx", "saturn", "dreamcast", "segacd", "pcenginecd"}  # .bin solto e suspeito
# Motivos de duvida: BLOQUEIAM = nao envia sem --incluir-duvidosos; FIXOS = nunca envia.
MOTIVOS_BLOQUEIAM = {"extensao_estranha", "pasta", "nome_repetido", "disco_solto"}
MOTIVOS_FIXOS = {"sistema_desconhecido", "incompleto", "vazio", "bios", "nao_pronto", "arquivos_demais"}
# So sobe o que o emulador abre direto. Nestes sistemas ele nao abre pacote nem instalador; nos de
# cartucho e fliperama o .zip e o proprio formato de uso.
SO_PRONTO = {"psx", "saturn", "dreamcast", "segacd", "pcenginecd", "gc", "wii", "wiiu", "psp", "psvita",
             "ps2", "ps3", "ps4", "ps5", "n3ds", "switch", "xbox", "xbox360"}
EXT_NAO_PRONTA = {"zip", "7z", "rar", "zst", "gz", "nsz", "xcz", "pkg"}
MAX_ARQUIVOS = 5000  # cada arquivo e uma mensagem no Telegram
MOTIVOS_TEXTO = {
    "sistema_desconhecido": "sistema nao reconhecido (use --mapear \"Pasta=nome-esde\")",
    "extensao_estranha": "extensao estranha",
    "pasta": "pasta (nao e .ps3dir)",
    "nome_repetido": "nome repetido no mesmo sistema",
    "disco_solto": ".bin solto num sistema de disco",
    "varios_arquivos": "varios arquivos (cue+bin, gdi, m3u)",
    "incompleto": "faltam arquivos citados",
    "vazio": "arquivo vazio",
    "bios": "BIOS de fliperama, nao e jogo",
    "nao_pronto": "compactado ou instalador: o emulador nao abre assim",
    "arquivos_demais": "arquivos demais para enviar um a um",
}
GIB = 1024 ** 3


def norm(nome: str) -> str:
    return unicodedata.normalize("NFC", nome).lower()


class ErroJogo(Exception):
    """Falha de um jogo so: o lote segue para o proximo."""


def _arquivos_da_pasta(pasta: Path) -> list[Path]:
    achados = []
    for atual, _dirs, nomes in os.walk(pasta):
        for n in nomes:
            achados.append(Path(atual) / n)
    return sorted(achados)


def _refs_lista(principal: Path) -> tuple[list[Path], list[str]]:
    """Arquivos citados por um .cue/.gdi/.m3u e os nomes que nao existem."""
    try:
        texto = principal.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return [], [principal.name]
    ext = principal.suffix.lower()
    nomes = []
    if ext == ".cue":
        nomes = [a or b for a, b in re.findall(r'^\s*FILE\s+(?:"([^"]+)"|(\S+))', texto,
                                               re.I | re.M)]
    elif ext == ".gdi":
        nomes = [a or b for a, b in re.findall(r'(?:"([^"]+)"|(\S+\.(?:bin|raw|iso)))\s+\d+\s*$',
                                               texto, re.I | re.M)]
    elif ext == ".m3u":
        nomes = [l.strip() for l in texto.splitlines() if l.strip() and not l.startswith("#")]
    achados, faltam = [], []
    for n in nomes:
        alvo = principal.parent / n.replace("\\", "/")
        if alvo.is_file():
            achados.append(alvo)
        else:
            faltam.append(n)
    return achados, faltam


_DISCO_N = re.compile(r"\s*\((?:disc|disk|cd)\s*(\d+)\)", re.I)


def _jogo_da_pasta(d: Path, sistema: str) -> tuple[str, list[Path]] | None:
    """(nome, arquivos) se a pasta guarda um jogo so, com o arquivo que o emulador abre em primeiro."""
    dentro = varrer_sistema(d, sistema)["itens"]
    if not dentro or any(set(i["motivos"]) - {"varios_arquivos"} for i in dentro):
        return None
    if len(dentro) == 1:
        return dentro[0]["nome"], dentro[0]["arquivos"]
    numeros = [_DISCO_N.search(i["nome"]) for i in dentro]
    if not all(numeros) or len({_DISCO_N.sub("", i["nome"]).lower() for i in dentro}) != 1:
        return None
    ordem = sorted(zip((int(m[1]) for m in numeros), dentro), key=lambda x: x[0])
    if [n for n, _ in ordem] != list(range(1, len(ordem) + 1)):
        return None  # falta um disco
    return _DISCO_N.sub("", ordem[0][1]["nome"]), [a for _, i in ordem for a in i["arquivos"]]


def _ps4_instalado(d: Path) -> tuple[str, Path, list[Path]] | None:
    """(nome, pasta CUSAxxxxx, arquivos com o eboot.bin em primeiro) de um jogo de PS4 ja instalado."""
    prontas = [p for p in [d, *d.iterdir()] if re.fullmatch(r"CUSA\d{5}", p.name, re.I)
               and (p / "eboot.bin").is_file()]
    if len(prontas) != 1:
        return None
    eboot = prontas[0] / "eboot.bin"
    nome = re.sub(r"\s+v\d+(\.\d+)*\b.*$", "", d.name, flags=re.I)
    return nome, prontas[0], [eboot] + [a for a in _arquivos_da_pasta(prontas[0]) if a != eboot]


def varrer_sistema(pasta: Path, sistema: str | None) -> dict:
    """Lista os jogos de uma pasta de sistema. So le nomes e tamanhos (nao calcula hash)."""
    ignorados: dict[str, int] = {}

    def ignorar(chave: str):
        ignorados[chave] = ignorados.get(chave, 0) + 1

    livres: list[Path] = []
    pastas: list[Path] = []

    def andar(d: Path):
        with os.scandir(d) as it:
            entradas = sorted(it, key=lambda e: e.name.lower())
        for e in entradas:
            if e.name.startswith(".") or e.name.lower() in ("thumbs.db", "desktop.ini"):
                continue
            if e.is_dir(follow_symlinks=False):
                n = norm(e.name)
                if n in PASTAS_CONTAINER:
                    andar(Path(e.path))
                elif n in PASTAS_APOIO:
                    ignorar("[pasta] " + e.name)
                else:
                    pastas.append(Path(e.path))
            elif e.is_file():
                livres.append(Path(e.path))

    andar(pasta)
    itens: list[dict] = []

    def novo(origem: Path, arquivos: list[Path], tipo: str, motivos: list[str]) -> dict:
        return {"nome": origem.name, "origem": origem, "arquivos": arquivos, "tipo": tipo,
                "tamanho": sum(a.stat().st_size for a in arquivos), "motivos": motivos,
                "relativo": origem.relative_to(pasta).as_posix()}

    # Jogos de varios arquivos: a lista (.m3u) ou a imagem (.cue/.gdi) agrupa o que ela cita.
    consumidos: set[Path] = set()
    for ext in (".m3u", ".cue", ".gdi"):
        for p in livres:
            if p.suffix.lower() != ext or p in consumidos:
                continue
            achados, faltam = _refs_lista(p)
            extras: list[Path] = []
            for a in achados:
                if a.suffix.lower() in (".cue", ".gdi"):
                    sub, sub_faltam = _refs_lista(a)
                    extras += [a] + sub
                    faltam += sub_faltam
                else:
                    extras.append(a)
            membros = [p] + [a for a in dict.fromkeys(extras) if a != p]
            membros = [m for m in membros if m.is_file()]
            motivos = ["varios_arquivos"] if len(membros) > 1 else []
            if faltam:
                motivos.append("incompleto")
            itens.append(novo(p, membros, "arquivo", motivos))
            consumidos.update(membros)
    # Fliperama com disco: jogo.zip e a pasta jogo/ so com .chd sao um jogo; o emulador abre o .zip.
    if sistema in SISTEMAS_ARCADE:
        discos = {d.name.lower(): d for d in pastas}
        for p in livres:
            d = discos.get(p.stem.lower())
            if d is None or d.parent != p.parent or p.suffix.lower() != ".zip" or p.stat().st_size == 0:
                continue
            chds = _arquivos_da_pasta(d)
            if chds and all(a.suffix.lower() == ".chd" and a.stat().st_size for a in chds):
                itens.append(novo(p, [p] + chds, "arquivo", ["varios_arquivos"]))
                consumidos.add(p)
                pastas.remove(d)
    for p in livres:
        if p in consumidos:
            continue
        ext = p.suffix.lstrip(".").lower()
        if ext in EXT_APOIO:
            ignorar("." + ext)
            continue
        tam = p.stat().st_size
        motivos = []
        if tam == 0:
            motivos.append("vazio")
        elif nome_arcade(sistema, p.name) == "":
            motivos.append("bios")
        elif ext == "json" and p.name.lower().endswith(".tar.zst.json"):
            ignorar(".json")
            continue
        elif ler_pacote(p):
            nome = p.name[:-len(".tar.zst")]
            itens.append({**novo(p, [p], "arquivo", []), "nome": nome + ".zst"})
            continue
        elif sistema in SO_PRONTO and ext in EXT_NAO_PRONTA:
            motivos.append("nao_pronto")
        elif ext not in EXT_JOGO:
            motivos.append("extensao_estranha")
        elif ext == "bin" and sistema in SISTEMAS_DISCO:
            motivos.append("disco_solto")
        itens.append(novo(p, [p], "arquivo", motivos))
    for d in pastas:
        # PS1, Saturn e Dreamcast: uma pasta com um disco (ou os discos de um jogo) e esse jogo.
        jogo = _jogo_da_pasta(d, sistema) if sistema in SISTEMAS_DISCO else None
        if jogo:
            nome, arquivos = jogo
            item = novo(arquivos[0], arquivos, "arquivo", ["varios_arquivos"] if len(arquivos) > 1 else [])
            itens.append({**item, "nome": nome})
            continue
        ps4 = _ps4_instalado(d) if sistema == "ps4" else None
        if ps4:
            nome, origem, arquivos = ps4
            item = novo(origem, arquivos, "pasta",
                        ["arquivos_demais"] if len(arquivos) > MAX_ARQUIVOS else [])
            itens.append({**item, "nome": nome, "title_id": origem.name.upper(),
                          "destino": f"Games/{origem.name.upper()}"})  # onde o shadPS4 da BC-250 os guarda
            continue
        arquivos = _arquivos_da_pasta(d)
        if not arquivos:
            ignorar("[pasta vazia] " + d.name)
            continue
        itens.append(novo(d, arquivos, "pasta", [] if d.suffix.lower() in EXT_PASTA else ["pasta"]))

    # O original e a traducao em PT-BR/ com o mesmo nome sao dois jogos: cada um tem a sua pasta na nuvem.
    repetidos: dict[tuple, list[dict]] = {}
    for it in itens:
        if "nao_pronto" in it["motivos"]:
            continue  # o pacote nao atrapalha a versao pronta de mesmo nome
        traducao = norm(it["relativo"].split("/")[0]) in PASTAS_CONTAINER
        repetidos.setdefault((slug(it["nome"]), traducao), []).append(it)
    for grupo in repetidos.values():
        if len(grupo) > 1:
            for it in grupo:
                it["motivos"].append("nome_repetido")
    if sistema is None:
        for it in itens:
            it["motivos"].append("sistema_desconhecido")
    itens.sort(key=lambda i: i["relativo"].lower())
    return {"itens": itens, "ignorados": ignorados}


def descobrir_sistemas(raiz: Path, mapa_extra: dict) -> list[dict]:
    """Pastas <raiz>/<fabricante>/<sistema>. `sistema` e None quando nao reconhecido."""
    conhecidos = {norm(k): v for k, v in SISTEMAS.items()}
    conhecidos.update({norm(k): v for k, v in mapa_extra.items()})
    achados = []
    for fab in sorted(p for p in raiz.iterdir() if p.is_dir() and not p.name.startswith("_")):
        for sub in sorted(p for p in fab.iterdir() if p.is_dir()):
            achados.append({"pasta": sub, "nome": sub.name, "fabricante": fab.name,
                            "sistema": conhecidos.get(norm(sub.name))})
    return achados


def escolher_sistemas(raiz: Path, filtro, mapa_extra: dict) -> list[dict]:
    todos = descobrir_sistemas(raiz, mapa_extra)
    if filtro:
        alvo = norm(filtro)
        todos = [s for s in todos if alvo in (norm(s["nome"]), (s["sistema"] or "").lower())]
    for s in todos:
        s.update(varrer_sistema(s["pasta"], s["sistema"]))
        s["tamanho"] = sum(i["tamanho"] for i in s["itens"])
    return todos


def ids_do_catalogo(catalogo) -> set:
    return {j["id"] for j in catalogo.jogos} if catalogo else set()


def vai_enviar_por_padrao(item: dict) -> bool:
    return not (set(item["motivos"]) & (MOTIVOS_BLOQUEIAM | MOTIVOS_FIXOS))


def mapa_de(args) -> dict:
    mapa = {}
    for par in getattr(args, "mapear", None) or []:
        nome, _, sistema = par.partition("=")
        if nome and sistema:
            mapa[nome] = sistema
    return mapa


def tempo_legivel(segundos: float) -> str:
    if segundos < 90:
        return f"{segundos:.0f} s"
    if segundos < 5400:
        return f"{segundos / 60:.0f} min"
    return f"{segundos / 3600:.1f} h"


class EstadoLote:
    """Estado local do lote (fora da nuvem): cache de SHA-256 das origens e diario de envios.

    O diario liga "jogo conferido na nuvem" a "jogo gravado no catalogo". O catalogo e gravado
    aos poucos (cada troca do arquivo some da BC 250 por 2 a 5 s), entao um jogo conferido entra
    no diario (com fsync) antes e o diario so e apagado depois do catalogo salvo.
    """

    def __init__(self, pasta: Path):
        self.pasta = pasta
        self.arq_hashes = pasta / "hashes-origem.json"
        self.arq_diario = pasta / "diario-lote.jsonl"
        self.arq_vel = pasta / "velocidade.json"
        self.hashes: dict = {}
        self.sujo = False
        try:
            self.hashes = json.loads(self.arq_hashes.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            self.hashes = {}

    def sha_origem(self, caminho: Path, progresso=None) -> str:
        st = caminho.stat()
        ent = self.hashes.get(str(caminho))
        if ent and ent[0] == st.st_size and ent[1] == st.st_mtime_ns:
            if progresso:
                progresso(st.st_size)
            return ent[2]
        sha = sha256_arquivo(caminho, progresso)
        self.lembrar(caminho, st.st_size, st.st_mtime_ns, sha)
        return sha

    def lembrar(self, caminho: Path, tamanho: int, mtime_ns: int, sha: str):
        self.hashes[str(caminho)] = [tamanho, mtime_ns, sha]
        self.sujo = True

    def gravar_atomico(self, destino: Path, texto: str):
        self.pasta.mkdir(parents=True, exist_ok=True)
        tmp = destino.with_name(destino.name + ".tmp")
        with open(tmp, "w", encoding="utf-8") as f:
            f.write(texto)
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp, destino)

    def salvar_hashes(self):
        if self.sujo:
            self.gravar_atomico(self.arq_hashes, json.dumps(self.hashes))
            self.sujo = False

    def diario_add(self, jogo: dict):
        self.pasta.mkdir(parents=True, exist_ok=True)
        with open(self.arq_diario, "a", encoding="utf-8") as f:
            f.write(json.dumps(jogo, ensure_ascii=False) + "\n")
            f.flush()
            os.fsync(f.fileno())

    def diario_ler(self) -> list:
        jogos = []
        try:
            with open(self.arq_diario, encoding="utf-8") as f:
                for linha in f:
                    try:
                        jogos.append(json.loads(linha))
                    except ValueError:
                        pass  # ultima linha cortada por uma queda: o jogo sera refeito
        except OSError:
            pass
        return jogos

    def diario_limpar(self):
        if self.arq_diario.exists():
            self.arq_diario.unlink()

    def velocidade(self) -> float:
        try:
            return float(json.loads(self.arq_vel.read_text(encoding="utf-8"))["bytes_por_segundo"])
        except (OSError, ValueError, KeyError):
            return float(VELOCIDADE_PADRAO)

    def registrar_velocidade(self, bytes_: int, segundos: float):
        if bytes_ < 50 * 1024 * 1024 or segundos <= 0:
            return
        nova = bytes_ / segundos
        antiga = self.velocidade() if self.arq_vel.exists() else nova
        self.gravar_atomico(self.arq_vel, json.dumps(
            {"bytes_por_segundo": int(0.5 * antiga + 0.5 * nova), "atualizado": agora()}))


def cmd_levantar(args, saida: Saida) -> int:
    raiz = args.raiz
    if not raiz.is_dir():
        return saida.erro(f"pasta de jogos nao existe: {raiz}")
    sistemas = escolher_sistemas(raiz, args.sistema, mapa_de(args))
    if not sistemas:
        return saida.erro(f"nenhum sistema encontrado em {raiz} para '{args.sistema}'")
    try:
        ids = ids_do_catalogo(Catalogo(args.nuvem))
        catalogo_ok = True
    except NuvemIndisponivel:
        ids, catalogo_ok = set(), False
        saida.texto("AVISO: nuvem indisponivel; a coluna 'no cat.' fica em '?'.")
    vel = args.velocidade * 1024 * 1024 if args.velocidade else EstadoLote(args.estado).velocidade()
    linhas, duvidas = [], {}
    for s in sistemas:
        itens = s["itens"]
        no_cat = [i for i in itens if s["sistema"] and f"{s['sistema']}/{slug(i['nome'])}" in ids]
        pend = [i for i in itens if i not in no_cat and vai_enviar_por_padrao(i)]
        for i in itens:
            for m in i["motivos"]:
                if s["sistema"] is None and m != "sistema_desconhecido":
                    continue  # pasta inteira nao reconhecida: uma linha basta
                duvidas.setdefault((s["nome"], m), []).append(i)
        falta = sum(i["tamanho"] for i in pend)
        linhas.append({
            "fabricante": s["fabricante"], "pasta": s["nome"], "sistema": s["sistema"],
            "jogos": len(itens), "tamanho": s["tamanho"],
            "no_catalogo": len(no_cat) if catalogo_ok else None,
            "duvidosos": sum(1 for i in itens if set(i["motivos"]) - {"varios_arquivos"}),
            "enviaveis_pendentes": len(pend), "bytes_pendentes": falta,
            "segundos_estimados": falta / vel if vel else None,
            "ignorados": sum(s["ignorados"].values()),
        })
    linhas.sort(key=lambda l: l["tamanho"])
    if saida.json:
        print(json.dumps({"evento": "levantamento", "bytes_por_segundo": int(vel), "sistemas": linhas,
                          "duvidosos": {f"{k[0]}|{k[1]}": [i["relativo"] for i in v]
                                        for k, v in duvidas.items()}}, ensure_ascii=False))
        return 0
    print(f"{'Pasta':<22}{'ES-DE':<13}{'Jogos':>6}{'Tamanho':>11}{'No cat.':>8}{'Duvid.':>7}"
          f"{'A enviar':>10}{'Tempo est.':>11}")
    for l in linhas:
        print(f"{l['pasta'][:21]:<22}{(l['sistema'] or '?'):<13}{l['jogos']:>6}"
              f"{tamanho_legivel(l['tamanho']):>11}"
              f"{(str(l['no_catalogo']) if l['no_catalogo'] is not None else '?'):>8}"
              f"{l['duvidosos']:>7}{tamanho_legivel(l['bytes_pendentes']):>10}"
              f"{tempo_legivel(l['segundos_estimados'] or 0):>11}")
    tot = sum(l["tamanho"] for l in linhas)
    print(f"\n{sum(l['jogos'] for l in linhas)} jogo(s), {tamanho_legivel(tot)} no total; tempo "
          f"estimado a {tamanho_legivel(vel)}/s. 'A enviar' = jogos normais ainda fora do catalogo "
          "(comparado pelo nome, sem calcular hash).")
    if duvidas:
        print("\nItens para olhar (use --detalhes para ver todos):")
        for (pasta, motivo), lista in sorted(duvidas.items()):
            ex = [] if motivo == "sistema_desconhecido" else (lista if args.detalhes else lista[:3])
            print(f"  {pasta} - {MOTIVOS_TEXTO[motivo]}: {len(lista)}")
            for i in ex:
                print(f"      {i['relativo']}  ({tamanho_legivel(i['tamanho'])}, "
                      f"{len(i['arquivos'])} arq.)")
    ign: dict[str, int] = {}
    for s in sistemas:
        for k, v in s["ignorados"].items():
            ign[k] = ign.get(k, 0) + v
    if ign:
        print("\nIgnorados (imagens, saves, textos; nunca enviados): " +
              ", ".join(f"{k} x{v}" for k, v in sorted(ign.items())))
    return 0


def pasta_de_trabalho_do_app():
    base = os.environ.get("APPDATA")
    caminho = Path(base) / "TeleDrive" if base else Path.home() / ".local" / "share" / "TeleDrive"
    return caminho if caminho.is_dir() else None


def fila_do_app(app) -> tuple:
    """(bytes em area de espera, registros pendentes) do TeleDrive: o que ainda nao subiu."""
    if app is None:
        return 0, 0
    # `files/imports` guarda sobra de envio cancelado: com o banco legivel, vale o que ele diz que falta.
    total = _consultar_envios(app, "COALESCE(SUM(sizeBytes), 0)")
    pastas = [("cache", "vdrive"), ("cache", "parts")]
    if total is None:
        total = 0
        pastas.append(("files", "imports"))
    for sub in pastas:
        p = app.joinpath(*sub)
        if p.is_dir():
            for arq in _arquivos_da_pasta(p):
                try:
                    total += arq.stat().st_size
                except OSError:
                    pass
    pend = 0
    for sub in (("files", "vdrive-pending"), ("files", "stream-journal")):
        p = app.joinpath(*sub)
        if p.is_dir():
            pend += sum(1 for _ in p.iterdir())
    return total, pend


def envios_na_fila(app):
    """Envios que o app ainda nao terminou; None = nao da para saber."""
    return _consultar_envios(app, "COUNT(*)")


def _consultar_envios(app, conta: str):
    """Uma conta sobre os envios em aberto (banco aberto so para leitura); None = nao da para saber."""
    banco = app / "files" / "teledrive.db" if app else None
    if banco is None or not banco.is_file():
        return None
    try:
        con = sqlite3.connect(f"{banco.as_uri()}?mode=ro", uri=True, timeout=5)
        try:
            return con.execute(f"SELECT {conta} FROM transfers WHERE state IN ('QUEUED','RUNNING')").fetchone()[0]
        finally:
            con.close()
    except sqlite3.Error:
        return None


class ParadaDoLote(Exception):
    def __init__(self, motivo: str, codigo: int, mensagem: str):
        super().__init__(mensagem)
        self.motivo, self.codigo = motivo, codigo


def esperar_ritmo(args, app, saida: Saida):
    """Espera o app terminar de subir o que ja recebeu antes de mandar o proximo jogo."""
    limite = time.monotonic() + args.espera_fila
    avisou = False
    while True:
        em_espera, pend = fila_do_app(app)
        if em_espera <= args.fila_max_mb * 1024 * 1024 and pend == 0:
            return
        if time.monotonic() > limite:
            raise ParadaDoLote("fila_parada", 9, f"o TeleDrive nao esvaziou a fila de envio em "
                               f"{tempo_legivel(args.espera_fila)} ({tamanho_legivel(em_espera)} "
                               f"esperando, {pend} registro(s)); parei antes de encher o disco")
        if not avisou:
            saida.texto(f"  aguardando o TeleDrive subir o que ja recebeu "
                        f"({tamanho_legivel(em_espera)}, {pend} registro(s))...")
            avisou = True
        time.sleep(args.pausa_fila)


def esperar_fila_vazia(args, app, saida: Saida, motivo: str):
    """Espera TUDO subir. Usado antes e depois de gravar o catalogo: trocar o catalogo com o
    anterior ainda na fila cancela o envio dele, e a BC 250 fica sem catalogo (visto em 21/12/2026)."""
    limite = time.monotonic() + args.espera_fila
    avisou, vazias = False, 0
    while app is not None:
        em_espera, pend = fila_do_app(app)
        envios = envios_na_fila(app)
        # `files/imports` pode guardar sobra de envio cancelado: com o banco legivel, vale o banco.
        vazias = vazias + 1 if pend == 0 and (envios == 0 if envios is not None else em_espera == 0) else 0
        if vazias >= 2:  # duas leituras: o app leva um instante para registrar a ultima copia
            return
        if time.monotonic() > limite:
            raise ParadaDoLote("fila_parada", 9, f"o TeleDrive nao terminou de enviar em "
                               f"{tempo_legivel(args.espera_fila)}; parei")
        if not avisou and not vazias:
            saida.texto(f"  aguardando os envios terminarem {motivo}...")
            avisou = True
        time.sleep(args.pausa_fila)


def conferir_espaco(args, app, tamanho: int):
    onde = app or Path(tempfile.gettempdir())
    livre = shutil.disk_usage(onde).free
    precisa = args.espaco_minimo_gb * GIB + min(tamanho, GIB)
    if livre < precisa:
        raise ParadaDoLote("pouco_espaco", 8, f"pouco espaco livre em {onde.anchor or onde}: "
                           f"{tamanho_legivel(livre)} livres, preciso de pelo menos "
                           f"{tamanho_legivel(int(precisa))}; parei")


def ler_hash_da_nuvem(caminho: Path, tamanho: int, args, progresso=None) -> str:
    """Le da nuvem esperando o arquivo aparecer/ficar legivel (o app so libera a leitura de um
    arquivo grande quando a ultima parte sobe)."""
    limite = time.monotonic() + args.espera_leitura
    while True:
        try:
            if caminho.is_file() and caminho.stat().st_size == tamanho:
                return sha256_arquivo(caminho, progresso)
            erro = "arquivo ainda nao apareceu na nuvem com o tamanho certo"
        except OSError as e:
            erro = str(e)
        if time.monotonic() > limite:
            raise ErroJogo(f"nao consegui ler {caminho.name} da nuvem: {erro}")
        time.sleep(min(5, args.pausa_fila))


def enviar_item(item: dict, jogo_id: str, sistema: str, pasta_sistema: Path, args, estado,
                saida: Saida) -> list:
    """Copia, confere e devolve os registros dos arquivos. So devolve se TUDO conferiu."""
    total = item["tamanho"]
    registro = []
    em_andamento = None
    envio = Progresso(saida, total, "enviando", jogo_id)
    try:
        for arq in item["arquivos"]:
            st = arq.stat()
            dentro = (Path(item["destino"]) / arq.relative_to(item["origem"]) if item.get("destino")
                      else arq.relative_to(pasta_sistema))
            relativo = Path("roms") / sistema / dentro
            dest = args.nuvem / relativo
            sha = None
            if dest.is_file() and dest.stat().st_size == st.st_size:
                # Sobra de uma tentativa anterior: so vale se o conteudo for identico.
                try:
                    origem_sha = estado.sha_origem(arq)
                    if sha256_arquivo(dest) == origem_sha:
                        sha = origem_sha
                        envio(st.st_size)
                except OSError:
                    sha = None
            if sha is None:
                em_andamento = dest
                sha = copiar_com_hash(arq, dest, envio)
                em_andamento = None
                st2 = arq.stat()
                if (st2.st_size, st2.st_mtime_ns) != (st.st_size, st.st_mtime_ns):
                    raise ErroJogo(f"{arq.name} mudou na origem durante a copia")
                estado.lembrar(arq, st.st_size, st.st_mtime_ns, sha)
            registro.append({"caminho": relativo.as_posix(), "tamanho": st.st_size, "sha256": sha})
    except BaseException:
        if em_andamento is not None:  # copia pela metade que eu mesmo comecei
            try:
                em_andamento.unlink()
            except OSError:
                pass
        raise
    # Conferencia: le de volta da nuvem. Pode vir do cache local do app; prova que o drive
    # entrega os bytes certos agora, nao que o Telegram os guardou (ver o plano).
    conf = Progresso(saida, total, "conferindo", jogo_id)
    for r in registro:
        lido = ler_hash_da_nuvem(args.nuvem / r["caminho"], r["tamanho"], args, conf)
        if lido != r["sha256"]:
            raise ErroJogo(f"a leitura de {r['caminho']} na nuvem difere da origem")
    return registro


def id_livre(base: str, item: dict, ocupados: set) -> str:
    ext = item["origem"].suffix.lstrip(".").lower() or "pasta"
    pai = slug(Path(item["relativo"]).parent.as_posix()) if "/" in item["relativo"] else ""
    candidatos = [base, f"{base}-{ext}"] + ([f"{base}-{ext}-{pai}"] if pai else [])
    for c in candidatos:
        if c not in ocupados:
            return c
    n = 2
    while f"{base}-{n}" in ocupados:
        n += 1
    return f"{base}-{n}"


def achar_duplicado(item: dict, catalogo, estado, hash_ate):
    """Jogo do catalogo com o mesmo conteudo (SHA-256 de todos os arquivos). So calcula hash
    quando ha jogo com o mesmo conjunto de tamanhos. Devolve (jogo, incerto)."""
    tamanhos = sorted(a.stat().st_size for a in item["arquivos"])
    candidatos = [j for j in catalogo.jogos
                  if sorted(a["tamanho"] for a in j["arquivos"]) == tamanhos]
    if not candidatos:
        return None, False
    if hash_ate is not None and item["tamanho"] > hash_ate:
        return None, True  # simulacao: nao leio arquivo grande so para comparar
    shas = sorted(estado.sha_origem(a) for a in item["arquivos"])
    for j in candidatos:
        if sorted(a["sha256"] for a in j["arquivos"]) == shas:
            return j, False
    return None, False


def gravar_catalogo(catalogo, estado, novos: list, saida: Saida):
    """Junta com o que estiver na nuvem agora (outro `adicionar` pode ter acrescentado jogos),
    salva e so entao limpa o diario."""
    atual = catalogo.ler_do_disco(novo_ok=not catalogo.existia)
    if atual:
        presentes = {j["id"] for j in catalogo.jogos}
        catalogo.dados["jogos"] += [j for j in atual["jogos"] if j["id"] not in presentes]
    if len({j["id"] for j in catalogo.jogos}) != len(catalogo.jogos):
        raise ErroJogo("ids repetidos no catalogo; nao gravei")
    if atual and len(catalogo.jogos) < len(atual["jogos"]):
        raise ErroJogo("o catalogo novo teria menos jogos que o da nuvem; nao gravei")
    catalogo.salvar()
    estado.diario_limpar()
    estado.salvar_hashes()
    saida.evento("catalogo_salvo", jogos=len(catalogo.jogos), novos=len(novos))


def recuperar_diario(catalogo, estado, args, saida: Saida) -> int:
    """Jogos conferidos antes de uma interrupcao, mas ainda fora do catalogo."""
    ids = {j["id"] for j in catalogo.jogos}
    diario = estado.diario_ler()
    recuperados = 0
    for jogo in diario:
        if jogo["id"] in ids:
            continue
        ok = all((args.nuvem / a["caminho"]).is_file()
                 and (args.nuvem / a["caminho"]).stat().st_size == a["tamanho"]
                 for a in jogo["arquivos"])
        if ok:
            catalogo.dados["jogos"].append(jogo)
            ids.add(jogo["id"])
            recuperados += 1
            saida.texto(f"  recuperado do diario (conferido antes, faltava no catalogo): {jogo['id']}")
    if diario:
        gravar_catalogo(catalogo, estado, [], saida)
    return recuperados


def cmd_lote(args, saida: Saida) -> int:
    estado = EstadoLote(args.estado)
    sistemas = escolher_sistemas(args.raiz, args.sistema, mapa_de(args))
    if not sistemas:
        return saida.erro(f"nenhum sistema encontrado em {args.raiz} para '{args.sistema}'")
    sistemas.sort(key=lambda s: s["tamanho"])  # do menor para o maior
    simular = args.simular
    try:
        # Biblioteca sem catalogo mas com roms/ so e aceita se houver um diario esperando (uma
        # execucao anterior parou antes do primeiro catalogo) ou com --criar-catalogo.
        catalogo = Catalogo(args.nuvem, criar=True,
                            novo_ok=args.criar_catalogo or bool(estado.diario_ler()))
    except NuvemIndisponivel as e:
        if not simular:
            raise
        saida.texto(f"AVISO: {e}. Simulando sem catalogo.")
        catalogo = Catalogo.__new__(Catalogo)
        catalogo.dados = {"versao": VERSAO_CATALOGO, "atualizado": agora(), "jogos": []}
    app = pasta_de_trabalho_do_app()
    rel = {"enviados": [], "pulados": [], "falhas": [], "simulados": [], "parou": None}
    if not simular:
        rec = recuperar_diario(catalogo, estado, args, saida)
        if rec:
            rel["recuperados_do_diario"] = rec
    ocupados = ids_do_catalogo(catalogo)
    filtro = re.compile(args.filtro, re.I) if args.filtro else None
    novos: list = []
    ultimo_salvo = time.monotonic()
    enviados = 0
    bytes_ok, tempo_ok = 0, 0.0
    seguidas = 0
    try:
        for s in sistemas:
            sis = s["sistema"]
            if sis is None:
                rel["pulados"].append({"id": s["nome"], "motivo": "sistema nao reconhecido "
                                       "(use --mapear \"Pasta=nome-esde\")"})
                continue
            saida.texto(f"\n=== {s['nome']} [{sis}]: {len(s['itens'])} jogo(s), "
                        f"{tamanho_legivel(s['tamanho'])} ===")
            for item in s["itens"]:
                if filtro and not filtro.search(item["relativo"]):
                    continue
                base_id = f"{sis}/{slug(item['nome'])}"
                bloqueio = set(item["motivos"]) & (MOTIVOS_FIXOS | (
                    set() if args.incluir_duvidosos else MOTIVOS_BLOQUEIAM))
                if bloqueio:
                    rel["pulados"].append({"id": base_id, "arquivo": item["relativo"],
                                           "motivo": ", ".join(MOTIVOS_TEXTO[m] for m in sorted(bloqueio))})
                    continue
                dup, incerto = achar_duplicado(item, catalogo, estado,
                                               256 * 1024 * 1024 if simular else None)
                if dup:
                    rel["pulados"].append({"id": base_id, "arquivo": item["relativo"],
                                           "motivo": f"mesmo conteudo (SHA-256) de {dup['id']}"})
                    saida.texto(f"  pulado {item['nome']}: ja esta na nuvem como {dup['id']}")
                    continue
                if 0 < args.limite <= enviados:
                    raise ParadaDoLote("limite", 0, f"limite de {args.limite} jogo(s) atingido")
                jogo_id = id_livre(base_id, item, ocupados)
                if simular:
                    rel["simulados"].append({"id": jogo_id, "arquivo": item["relativo"],
                                             "tamanho": item["tamanho"], "arquivos": len(item["arquivos"]),
                                             "talvez_duplicado": incerto})
                    saida.texto(f"  [simulacao] enviaria {jogo_id}  {tamanho_legivel(item['tamanho'])}"
                                + ("  (tamanho igual a um jogo do catalogo: confiro o SHA-256 ao enviar)"
                                   if incerto else ""))
                    ocupados.add(jogo_id)
                    enviados += 1
                    continue
                checar_nuvem(args.nuvem, True)
                conferir_espaco(args, app, item["tamanho"])
                esperar_ritmo(args, app, saida)
                saida.texto(f"  enviando {jogo_id}  {tamanho_legivel(item['tamanho'])}")
                saida.evento("inicio", etapa="lote", id=jogo_id, total=item["tamanho"])
                t0 = time.monotonic()
                try:
                    registro = enviar_item(item, jogo_id, sis, s["pasta"], args, estado, saida)
                    titulo = titulo_do_arquivo(sis, item["nome"])
                    nome_da_capa = item["origem"].name
                    if sis == "ps3" or ler_pacote(item["origem"]):
                        titulo, codigo = separar_codigo(sis, titulo)
                        if codigo:
                            item["title_id"], nome_da_capa = codigo, titulo + ".iso"
                    capa = None if args.sem_capa else capa_libretro(sis, nome_da_capa)
                    jogo = montar_jogo(jogo_id, titulo, sis, item["origem"], registro,
                                       item["tamanho"], capa, item.get("title_id"), tipo=item["tipo"])
                    estado.diario_add(jogo)
                except (ErroJogo, OSError) as e:
                    try:
                        checar_nuvem(args.nuvem, True)
                    except NuvemIndisponivel as n:
                        raise ParadaDoLote("nuvem_indisponivel", 7, str(n))
                    seguidas += 1
                    rel["falhas"].append({"id": jogo_id, "arquivo": item["relativo"], "erro": str(e)})
                    saida.texto(f"  FALHOU {jogo_id}: {e}")
                    saida.evento("falha", id=jogo_id, erro=str(e))
                    if seguidas >= args.falhas_seguidas:
                        raise ParadaDoLote("muitas_falhas", 10, f"{seguidas} falhas seguidas; "
                                           "parei para nao repetir o mesmo erro em tudo")
                    continue
                seguidas = 0
                dt = time.monotonic() - t0
                bytes_ok += item["tamanho"]
                tempo_ok += dt
                catalogo.dados["jogos"].append(jogo)
                novos.append(jogo)
                ocupados.add(jogo_id)
                enviados += 1
                rel["enviados"].append({"id": jogo_id, "tamanho": item["tamanho"],
                                        "segundos": round(dt, 1), "capa": bool(capa)})
                saida.evento("concluido", etapa="lote", id=jogo_id)
                saida.texto(f"  OK {jogo_id} ({tempo_legivel(dt)}; capa: {'sim' if capa else 'nao'})")
                if len(novos) >= args.salvar_a_cada or time.monotonic() - ultimo_salvo > 300:
                    esperar_fila_vazia(args, app, saida, "antes de gravar o catalogo")
                    gravar_catalogo(catalogo, estado, novos, saida)
                    novos = []
                    esperar_fila_vazia(args, app, saida, "do catalogo")
                    ultimo_salvo = time.monotonic()
    except ParadaDoLote as p:
        rel["parou"] = p.motivo
        rel["codigo"] = p.codigo
        if p.codigo:
            saida.erro(str(p), p.codigo)
    except KeyboardInterrupt:
        rel["parou"] = "interrompido"
        rel["codigo"] = 130
        saida.texto("\nInterrompido: o jogo em andamento nao entra no catalogo; rode de novo para continuar.")
    finally:
        if not simular:
            try:
                if novos:
                    espera = not rel["parou"] or rel["parou"] == "limite"
                    if espera:
                        esperar_fila_vazia(args, app, saida, "antes de gravar o catalogo")
                    gravar_catalogo(catalogo, estado, novos, saida)
                    novos = []
                    if espera:
                        esperar_fila_vazia(args, app, saida, "do catalogo")
                else:
                    estado.salvar_hashes()
            except (ParadaDoLote, KeyboardInterrupt) as e:
                rel["parou"], rel["codigo"] = getattr(e, "motivo", "interrompido"), getattr(e, "codigo", 130)
                saida.texto(f"AVISO: {str(e) or 'interrompido'}. " + (
                    "Os jogos conferidos ficam no diario e entram no catalogo na proxima execucao." if novos
                    else "O catalogo foi gravado, mas ainda esta subindo: deixe o TeleDrive aberto."))
            except (ErroJogo, OSError, NuvemIndisponivel) as e:
                saida.texto(f"AVISO: nao consegui gravar o catalogo agora ({e}); os jogos conferidos "
                            f"ficam no diario {estado.arq_diario} e entram na proxima execucao.")
            estado.registrar_velocidade(bytes_ok, tempo_ok)
    codigo = rel.get("codigo", 10 if rel["falhas"] else 0)
    relatorio_final(rel, simular, saida, estado)
    return codigo


def relatorio_final(rel: dict, simular: bool, saida: Saida, estado):
    if saida.json:
        print(json.dumps({"evento": "relatorio", **rel}, ensure_ascii=False), flush=True)
        return
    print("\n===== Relatorio do lote" + (" (SIMULACAO: nada foi enviado)" if simular else "") + " =====")
    if simular:
        tot = sum(i["tamanho"] for i in rel["simulados"])
        print(f"Enviaria: {len(rel['simulados'])} jogo(s), {tamanho_legivel(tot)}"
              f"; tempo estimado {tempo_legivel(tot / estado.velocidade())}")
    else:
        tot = sum(i["tamanho"] for i in rel["enviados"])
        print(f"Enviados e conferidos: {len(rel['enviados'])} ({tamanho_legivel(tot)})")
    print(f"Pulados: {len(rel['pulados'])}")
    resumo: dict[str, int] = {}
    for p in rel["pulados"]:
        resumo[p["motivo"]] = resumo.get(p["motivo"], 0) + 1
    for m, n in sorted(resumo.items(), key=lambda x: -x[1])[:8]:
        print(f"   {n:>5}  {m}")
    print(f"Falhas: {len(rel['falhas'])}")
    for f in rel["falhas"]:
        print(f"   {f['id']}: {f['erro']}")
    if rel["parou"]:
        print(f"Parou por: {rel['parou']}")
    if not simular and rel["enviados"]:
        print("A conferencia leu cada jogo de volta da nuvem e comparou o SHA-256 com o da origem. "
              "Isso pode ter vindo do cache local do TeleDrive: prova que a T: entrega os bytes "
              "certos, nao que o Telegram os guardou. Para isso, mais tarde: verificar --nuvem-tambem.")
    if not simular:
        try:
            estado.gravar_atomico(estado.pasta / "ultimo-relatorio.json",
                                  json.dumps(rel, ensure_ascii=False, indent=1))
        except OSError:
            pass


def main(argv=None) -> int:
    for fluxo in (sys.stdout, sys.stderr):  # um nome com letra fora da pagina de codigo nao derruba o lote
        if hasattr(fluxo, "reconfigure"):
            fluxo.reconfigure(errors="replace")
    p = argparse.ArgumentParser(description="Biblioteca de jogos na nuvem do TeleDrive")
    p.add_argument("--nuvem", type=Path, default=nuvem_padrao(),
                   help="pasta Biblioteca dentro do drive montado (padrao: %(default)s)")
    p.add_argument("--local", type=Path, default=local_padrao(),
                   help="raiz local que contem roms/<sistema> (padrao: %(default)s)")
    p.add_argument("--json", action="store_true", help="saida em JSON, uma linha por evento")
    sub = p.add_subparsers(dest="comando", required=True)

    a = sub.add_parser("adicionar", help="envia um jogo para a nuvem")
    a.add_argument("origem")
    a.add_argument("--sistema", help="nome do sistema no ES-DE (ex.: snes, psx, ps2)")
    a.add_argument("--titulo")
    a.add_argument("--substituir", action="store_true")
    a.add_argument("--capa", help="URL https ou caminho relativo dentro da Biblioteca")
    a.add_argument("--title-id", help="ID do titulo quando houver (ex.: PPSA01234, BLUS30001)")

    lev = sub.add_parser("levantar", help="levantamento rapido e somente leitura da pasta de jogos")
    lev.add_argument("--raiz", type=Path, default=RAIZ_JOGOS_PADRAO)
    lev.add_argument("--sistema", help="so este sistema (nome da pasta ou do ES-DE)")
    lev.add_argument("--detalhes", action="store_true", help="lista todos os itens duvidosos")
    lev.add_argument("--velocidade", type=float, help="MB/s para estimar o tempo (padrao: a medida)")
    lev.add_argument("--mapear", action="append", metavar="PASTA=esde",
                     help="trata uma pasta nao reconhecida como este sistema (repetivel)")
    lev.add_argument("--estado", type=Path, default=ESTADO_PADRAO, help=argparse.SUPPRESS)

    lo = sub.add_parser("lote", help="envia varios jogos para a nuvem, com retomada")
    lo.add_argument("--raiz", type=Path, default=RAIZ_JOGOS_PADRAO)
    lo.add_argument("--sistema", help="so este sistema (sem isso, todos, do menor ao maior)")
    lo.add_argument("--limite", type=int, default=0, help="no maximo N jogos enviados (0 = sem limite)")
    lo.add_argument("--filtro", help="so jogos cujo caminho bate com esta expressao regular")
    lo.add_argument("--simular", action="store_true", help="mostra o que faria, sem enviar nada")
    lo.add_argument("--incluir-duvidosos", action="store_true",
                    help="tambem envia pastas, nomes repetidos, extensoes estranhas e .bin soltos")
    lo.add_argument("--mapear", action="append", metavar="PASTA=esde")
    lo.add_argument("--criar-catalogo", action="store_true",
                    help="aceita comecar um catalogo novo mesmo que ja haja roms/ na nuvem")
    lo.add_argument("--sem-capa", action="store_true", help="nao procura capa na internet")
    lo.add_argument("--espaco-minimo-gb", type=float, default=20, help="para se o disco do app ficar com menos")
    lo.add_argument("--salvar-a-cada", type=int, default=50, help="grava o catalogo a cada N jogos")
    lo.add_argument("--falhas-seguidas", type=int, default=5)
    lo.add_argument("--fila-max-mb", type=float, default=64, help="espera o app subir o que ja recebeu")
    lo.add_argument("--espera-fila", type=float, default=1800, help="segundos esperando a fila do app")
    lo.add_argument("--espera-leitura", type=float, default=900, help="segundos esperando a leitura na nuvem")
    lo.add_argument("--pausa-fila", type=float, default=3)
    lo.add_argument("--estado", type=Path, default=ESTADO_PADRAO, help="pasta do diario do lote")

    l = sub.add_parser("listar", help="lista os jogos da nuvem e o estado local")
    l.add_argument("--sistema")

    b = sub.add_parser("baixar", help="baixa um jogo da nuvem para a pasta local")
    b.add_argument("jogo", help="id (ex.: snes/7th-saga-the-usa) ou parte unica do titulo")
    b.add_argument("--forcar", action="store_true", help="baixa de novo mesmo se ja instalado")

    r = sub.add_parser("remover", help="apaga so a copia local de um jogo")
    r.add_argument("jogo")
    r.add_argument("--conferir", action="store_true",
                   help="confere o SHA-256 antes de apagar (mais lento, mais seguro)")

    sub.add_parser("status", help="diz se a nuvem esta montada e quantos jogos ha")
    sub.add_parser("reindexar", help="completa metadados do catalogo sem reenviar jogos")

    v = sub.add_parser("verificar", help="confere o SHA-256 dos arquivos")
    v.add_argument("jogo", nargs="?")
    v.add_argument("--nuvem-tambem", action="store_true",
                   help="confere a copia na nuvem em vez da local (baixa tudo)")

    args = p.parse_args(argv)
    saida = Saida(args.json)
    comandos = {"adicionar": cmd_adicionar, "listar": cmd_listar, "baixar": cmd_baixar,
                "remover": cmd_remover, "verificar": cmd_verificar, "status": cmd_status,
                "reindexar": cmd_reindexar, "levantar": cmd_levantar, "lote": cmd_lote}
    try:
        return comandos[args.comando](args, saida)
    except NuvemIndisponivel as e:
        if saida.json:
            print(json.dumps({"evento": "erro", "codigo": "nuvem_indisponivel",
                              "mensagem": str(e)}, ensure_ascii=False), flush=True)
            return 7
        return saida.erro(str(e), 7)
    except KeyboardInterrupt:
        return saida.erro("interrompido", 130)
    except OSError as e:
        return saida.erro(str(e))


if __name__ == "__main__":
    sys.exit(main())
