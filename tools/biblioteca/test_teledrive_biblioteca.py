"""Testes do levantamento e do envio em lote (pastas temporarias, sem TeleDrive nem internet).

    python -m unittest discover -s tools/biblioteca -v
"""
import contextlib
import io
import json
import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).parent))
import teledrive_biblioteca as t  # noqa: E402


class Base(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self._tmp.cleanup)
        raiz = Path(self._tmp.name)
        self.jogos = raiz / "Jogos"
        self.nuvem = raiz / "T" / "Biblioteca"
        (raiz / "T").mkdir()
        self.estado = raiz / "estado"
        # Sem pasta do TeleDrive: nao ha fila do app para esperar.
        p = mock.patch.dict(os.environ, {"APPDATA": str(raiz / "semapp")})
        p.start()
        self.addCleanup(p.stop)
        for alvo in ("capa_libretro",):
            q = mock.patch.object(t, alvo, return_value="https://exemplo/capa.png")
            q.start()
            self.addCleanup(q.stop)
        q = mock.patch.object(t.time, "sleep", lambda s: None)
        q.start()
        self.addCleanup(q.stop)

    def jogo(self, fab, sis, nome, conteudo=None, tam=1000):
        p = self.jogos / fab / sis / nome
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(conteudo if conteudo is not None else (nome.encode() * (tam // len(nome) + 1))[:tam])
        return p

    def rodar(self, *args, extra=()):
        buf = io.StringIO()
        base = ["--nuvem", str(self.nuvem), "--local", str(self.jogos / "local")]
        with contextlib.redirect_stdout(buf), contextlib.redirect_stderr(buf):
            rc = t.main(base + list(args) + list(extra))
        return rc, buf.getvalue()

    def lote(self, *args):
        return self.rodar("lote", "--raiz", str(self.jogos), "--estado", str(self.estado),
                          "--espaco-minimo-gb", "0", *args)

    def catalogo(self):
        return json.loads((self.nuvem / "catalogo.json").read_text(encoding="utf-8"))["jogos"]

    def ids(self):
        return sorted(j["id"] for j in self.catalogo())


class Levantamento(Base):
    def test_conta_sem_calcular_hash_e_aponta_duvidas(self):
        self.jogo("Nintendo", "NES", "A (USA).nes")
        self.jogo("Nintendo", "NES", "B (USA).nes")
        self.jogo("Nintendo", "NES", "capa.png")
        self.jogo("Nintendo", "NES", "misterio.xyz")
        self.jogo("Nintendo", "NES", "A (USA).zip")  # mesmo nome-base: repetido
        self.jogo("Sony", "PlayStation", "Jogo.cue",
                  b'FILE "Jogo (Track 1).bin" BINARY\n  TRACK 01 MODE2/2352\n')
        self.jogo("Sony", "PlayStation", "Jogo (Track 1).bin", tam=5000)
        self.jogo("Estranho", "Sistema Novo", "x.rom")
        with mock.patch.object(t, "sha256_arquivo", side_effect=AssertionError("calculou hash")):
            rc, out = self.rodar("levantar", "--raiz", str(self.jogos), "--estado", str(self.estado),
                                 "--detalhes")
        self.assertEqual(rc, 0, out)
        self.assertIn("nes", out)
        self.assertIn("extensao estranha", out)
        self.assertIn("nome repetido", out)
        self.assertIn("varios arquivos", out)
        self.assertIn("sistema nao reconhecido", out)
        self.assertIn(".png x1", out)

    def test_json_e_catalogo_existente(self):
        self.jogo("Nintendo", "NES", "A (USA).nes")
        self.assertEqual(self.rodar("adicionar", str(self.jogos / "Nintendo" / "NES" / "A (USA).nes"))[0], 0)
        rc, out = self.rodar("--json", "levantar", "--raiz", str(self.jogos), "--estado", str(self.estado))
        dados = json.loads(out.strip().splitlines()[-1])
        self.assertEqual(dados["sistemas"][0]["no_catalogo"], 1)
        self.assertEqual(dados["sistemas"][0]["enviaveis_pendentes"], 0)

    def test_nuvem_indisponivel_nao_impede_levantar(self):
        self.jogo("Nintendo", "NES", "A (USA).nes")
        self.nuvem = Path(self._tmp.name) / "Z" / "Biblioteca"  # drive que nao existe
        rc, out = self.rodar("levantar", "--raiz", str(self.jogos), "--estado", str(self.estado))
        self.assertEqual(rc, 0)
        self.assertIn("nuvem indisponivel", out)


class CodigoNoTitulo(Base):
    def test_ps3_sai_do_titulo_e_fica_no_title_id(self):
        d = self.jogos / "novos" / "ps3"
        d.mkdir(parents=True)
        (d / "Rayman Legends BLUS31183.iso").write_bytes(b"r" * 300)
        (d / "Uncharted 2.iso").write_bytes(b"u" * 400)
        rc, out = self.lote("--sem-capa", "--mapear", "ps3=ps3")
        self.assertEqual(rc, 0, out)
        self.assertEqual({(j["id"], j["titulo"], j["title_id"], j["arquivos"][0]["caminho"]) for j in self.catalogo()},
                         {("ps3/rayman-legends-blus31183", "Rayman Legends", "BLUS31183",
                           "roms/ps3/Rayman Legends BLUS31183.iso"),
                          ("ps3/uncharted-2", "Uncharted 2", None, "roms/ps3/Uncharted 2.iso")})

    def test_formas_do_codigo(self):
        for nome in ("Sly BCUS98247", "Sly [BCUS98247]", "Sly (BCUS98247)", "BCUS98247 - Sly"):
            self.assertEqual(t.separar_codigo("ps3", nome), ("Sly", "BCUS98247"))
        self.assertEqual(t.separar_codigo("nes", "Sly BCUS98247"), ("Sly BCUS98247", None))


class Pacote(Base):
    PACOTE = {"formato": "tar.zst", "pasta": "roms/ps4/Games/CUSA08809", "arquivos": 916,
              "tamanho": 15000, "abre": "eboot.bin"}

    def por(self, **mudar):
        d = self.jogos / "novos" / "ps4"
        d.mkdir(parents=True, exist_ok=True)
        (d / "Shadow of the Colossus CUSA08809.tar.zst").write_bytes(b"z" * 900)
        reg = {"caminho": "outro", "tamanho": 900, "sha256": "x", "pacote": {**self.PACOTE, **mudar}}
        (d / "Shadow of the Colossus CUSA08809.tar.zst.json").write_text(json.dumps(reg), encoding="utf-8")

    def test_pacote_vai_com_o_registro_que_a_loja_le(self):
        self.por()
        rc, out = self.lote("--sem-capa", "--mapear", "ps4=ps4")
        self.assertEqual(rc, 0, out)
        (j,) = self.catalogo()
        self.assertEqual((j["id"], j["titulo"], j["title_id"], j["formato"]),
                         ("ps4/shadow-of-the-colossus-cusa08809", "Shadow of the Colossus", "CUSA08809", "tar.zst"))
        self.assertEqual((j["tamanho_total"], j["pacote"]), (15000, self.PACOTE))
        (a,) = j["arquivos"]
        self.assertEqual((a["caminho"], a["tamanho"]), ("roms/ps4/Shadow of the Colossus CUSA08809.tar.zst", 900))
        rc, out = self.lote("--sem-capa", "--mapear", "ps4=ps4")
        self.assertEqual((rc, len(self.catalogo())), (0, 1), out)

    def test_pacote_com_registro_ruim_nao_sobe(self):
        for ruim in ({"pasta": "roms/ps4/../fora"}, {"pasta": "roms/ps5/Games/X"}, {"arquivos": "916"},
                     {"abre": "/etc/x"}, {"formato": "zip"}):
            with self.subTest(ruim):
                self.por(**ruim)
                self.lote("--sem-capa", "--mapear", "ps4=ps4", "--criar-catalogo")
                self.assertFalse((self.nuvem / "roms").exists())


class Lote(Base):
    def popular(self):
        self.jogo("Nintendo", "NES", "A (USA).nes", tam=3000)
        self.jogo("Nintendo", "NES", "B (USA).nes", tam=4000)
        self.jogo("Nintendo", "NES", "C (USA).nes", tam=5000)
        self.jogo("Sega", "Mega Drive", "D (USA).md", tam=20000)
        self.jogo("Sega", "Mega Drive", "E (USA).md", tam=21000)

    def test_envia_do_menor_sistema_ao_maior_e_confere(self):
        self.popular()
        rc, out = self.lote("--sem-capa")
        self.assertEqual(rc, 0, out)
        self.assertEqual(len(self.catalogo()), 5)
        self.assertLess(out.index("=== NES"), out.index("=== Mega Drive"))
        for j in self.catalogo():
            for a in j["arquivos"]:
                self.assertEqual(t.sha256_arquivo(self.nuvem / a["caminho"]), a["sha256"])
        self.assertIsNone(self.catalogo()[0]["capa"])

    def test_capa_automatica(self):
        self.popular()
        self.lote("--sistema", "nes", "--limite", "1")
        self.assertEqual(self.catalogo()[0]["capa"], "https://exemplo/capa.png")

    def test_fliperama_ganha_titulo_e_bios_fica_de_fora(self):
        self.jogo("Arcade", "Neo Geo", "fatfury1.zip")
        self.jogo("Arcade", "Neo Geo", "neogeo.zip", tam=900)
        rc, _ = self.lote("--sistema", "neogeo", "--mapear", "Neo Geo=neogeo")
        self.assertEqual(rc, 0)
        jogo, = self.catalogo()
        self.assertEqual(jogo["id"], "neogeo/fatfury1")
        self.assertTrue(jogo["titulo"].startswith("Fatal Fury"))
        self.assertTrue(jogo["arquivos"][0]["caminho"].endswith("/fatfury1.zip"))
        self.assertIsNone(t.nome_arcade("nes", "neogeo.zip"))

    def test_limite_e_simulacao_nao_enviam(self):
        self.popular()
        rc, out = self.lote("--simular")
        self.assertEqual(rc, 0)
        self.assertIn("SIMULACAO", out)
        self.assertFalse((self.nuvem / "roms").exists())
        self.assertFalse((self.nuvem / "catalogo.json").exists())
        self.assertFalse(self.estado.exists())
        self.lote("--limite", "2", "--sem-capa")
        self.assertEqual(len(self.catalogo()), 2)

    def test_rodar_de_novo_nao_repete_nada(self):
        self.popular()
        self.lote("--sem-capa")
        antes = self.catalogo()
        with mock.patch.object(t, "copiar_com_hash", side_effect=AssertionError("copiou de novo")):
            rc, out = self.lote("--sem-capa")
        self.assertEqual(rc, 0, out)
        self.assertEqual(self.catalogo(), antes)

    def test_mesmo_conteudo_com_outro_nome_nao_sobe_duas_vezes(self):
        self.jogo("Nintendo", "NES", "A (USA).nes", conteudo=b"x" * 2000)
        self.jogo("Nintendo", "NES", "Copia de A.nes", conteudo=b"x" * 2000)
        rc, out = self.lote("--sem-capa")
        self.assertEqual(rc, 0, out)
        self.assertEqual(len(self.catalogo()), 1)
        self.assertIn("mesmo conteudo", out)
        self.assertFalse((self.nuvem / "roms" / "nes" / "Copia de A.nes").exists())

    def test_mesmo_tamanho_conteudo_diferente_sobe(self):
        self.jogo("Nintendo", "NES", "A.nes", conteudo=b"a" * 2000)
        self.jogo("Nintendo", "NES", "B.nes", conteudo=b"b" * 2000)
        self.lote("--sem-capa")
        self.assertEqual(self.ids(), ["nes/a", "nes/b"])

    def test_nome_repetido_com_conteudo_diferente(self):
        self.jogo("Nintendo", "NES", "A.nes", conteudo=b"a" * 2000)
        self.jogo("Nintendo", "NES", "A.zip", conteudo=b"b" * 2500)
        rc, out = self.lote("--sem-capa")
        self.assertFalse((self.nuvem / "catalogo.json").exists(),
                         "repetidos ficam de fora sem --incluir-duvidosos")
        rc, out = self.lote("--sem-capa", "--incluir-duvidosos")
        self.assertEqual(self.ids(), ["nes/a", "nes/a-zip"])

    def test_cue_bin_vai_como_um_jogo_so(self):
        self.jogo("Sony", "PlayStation", "Jogo.cue", b'FILE "Jogo (Track 1).bin" BINARY\n')
        self.jogo("Sony", "PlayStation", "Jogo (Track 1).bin", tam=5000)
        rc, out = self.lote("--sem-capa")
        self.assertEqual(rc, 0, out)
        jogos = self.catalogo()
        self.assertEqual(len(jogos), 1)
        self.assertEqual(len(jogos[0]["arquivos"]), 2)
        self.assertEqual(jogos[0]["id"], "psx/jogo")

    def test_fliperama_com_disco_vai_como_um_jogo_so(self):
        self.jogo("Arcade", "Naomi", "capsnk.zip", tam=2000)
        self.jogo("Arcade", "Naomi", "capsnk/gdl-0002.chd", tam=5000)
        rc, out = self.lote("--sem-capa", "--mapear", "Naomi=naomi")
        self.assertEqual(rc, 0, out)
        jogos = self.catalogo()
        self.assertEqual([[a["caminho"] for a in j["arquivos"]] for j in jogos],
                         [["roms/naomi/capsnk.zip", "roms/naomi/capsnk/gdl-0002.chd"]])
        self.assertEqual(jogos[0]["abrir"], "roms/naomi/capsnk.zip")

    def test_so_sobe_o_que_o_emulador_abre(self):
        self.jogo("Sony", "PlayStation 2", "God (USA).rar", tam=2100)
        self.jogo("Sony", "PlayStation 2", "God (USA).chd", tam=2200)
        self.jogo("Sega", "Saturn", "Quake (US).zip", tam=2300)
        self.jogo("Nintendo", "Super Nintendo", "Mario (USA).zip", tam=2400)
        self.jogo("Sony", "PlayStation 4", "Guardian + Update.zip", tam=2500)
        self.jogo("Sony", "PlayStation 4", "So pkg/jogo.pkg", tam=2600)
        for f in ("a.dat", "eboot.bin", "sce_sys/param.sfo"):
            self.jogo("Sony", "PlayStation 4", f"Guardian v1.03 by Fulano/CUSA03745/{f}", tam=2700 + len(f))
        self.jogo("Sony", "PlayStation 4", "Guardian v1.03 by Fulano/base.pkg", tam=2800)
        rc, out = self.lote("--sem-capa", "--incluir-duvidosos", "--filtro", r"^(?!So pkg)")
        self.assertEqual(rc, 0, out)
        jogos = {j["id"]: j for j in self.catalogo()}
        self.assertEqual(sorted(jogos), ["ps2/god-usa", "ps4/guardian", "snes/mario-usa"])
        ps4 = jogos["ps4/guardian"]
        base = "roms/ps4/Games/CUSA03745/"
        self.assertEqual((ps4["abrir"], ps4["title_id"], ps4["titulo"]), (base + "eboot.bin", "CUSA03745", "Guardian"))
        self.assertEqual(sorted(a["caminho"] for a in ps4["arquivos"]),
                         [base + f for f in ("a.dat", "eboot.bin", "sce_sys/param.sfo")])

    def test_pasta_com_um_jogo_de_disco(self):
        for n in (2, 1):
            self.jogo("Sony", "PlayStation", f"Dragoon/Legend (Disc {n}).chd", tam=3000 + n)
        self.jogo("Sony", "PlayStation", "The Mummy/The Mummy (BR).chd", tam=2500)
        self.jogo("Sony", "PlayStation", "Falta um/Jogo (Disc 1).chd", tam=2600)
        self.jogo("Sony", "PlayStation", "Falta um/Jogo (Disc 3).chd", tam=2700)
        rc, out = self.lote("--sem-capa")
        self.assertEqual(rc, 0, out)
        jogos = {j["id"]: j for j in self.catalogo()}
        self.assertEqual(sorted(jogos), ["psx/legend", "psx/the-mummy-br"])
        self.assertEqual([a["caminho"] for a in jogos["psx/legend"]["arquivos"]],
                         [f"roms/psx/Dragoon/Legend (Disc {n}).chd" for n in (1, 2)])
        self.assertEqual(jogos["psx/legend"]["abrir"], "roms/psx/Dragoon/Legend (Disc 1).chd")
        self.assertNotIn("abrir", jogos["psx/the-mummy-br"])

    def test_cue_incompleto_nunca_sobe(self):
        self.jogo("Sony", "PlayStation", "Jogo.cue", b'FILE "falta.bin" BINARY\n')
        rc, out = self.lote("--sem-capa", "--incluir-duvidosos")
        self.assertEqual(self.catalogo() if (self.nuvem / "catalogo.json").exists() else [], [])
        self.assertIn("faltam arquivos", out)

    def test_pt_br_mantem_subpasta_e_idioma(self):
        self.jogo("Nintendo", "Super Nintendo", "PT-BR/Jogo (BR).sfc", tam=2000)
        self.lote("--sem-capa")
        j = self.catalogo()[0]
        self.assertEqual(j["arquivos"][0]["caminho"], "roms/snes/PT-BR/Jogo (BR).sfc")
        self.assertEqual(j["idioma"], "pt-BR")

    def test_original_e_traducao_com_o_mesmo_nome_sobem_os_dois(self):
        self.jogo("Nintendo", "Super Nintendo", "Jogo (USA).smc", conteudo=b"a" * 2000)
        self.jogo("Nintendo", "Super Nintendo", "PT-BR/Jogo (USA).zip", conteudo=b"b" * 2500)
        self.lote("--sem-capa")
        jogos = {j["arquivos"][0]["caminho"]: j["idioma"] for j in self.catalogo()}
        self.assertEqual(jogos, {"roms/snes/Jogo (USA).smc": None, "roms/snes/PT-BR/Jogo (USA).zip": "pt-BR"})
        self.assertEqual(len(set(self.ids())), 2)

    def test_pasta_so_com_opcao(self):
        self.jogo("Sony", "PlayStation 3", "X.ps3dir/PS3_GAME/a.bin", tam=3000)
        self.jogo("Sony", "PlayStation 3", "Solta/b.bin", tam=3000)
        self.lote("--sem-capa")
        self.assertEqual(self.ids(), ["ps3/x-ps3dir"])
        self.assertEqual(self.catalogo()[0]["tipo"], "pasta")

    # ---- interrupcao e retomada -----------------------------------------------------------

    def test_interrompido_no_meio_e_retomado(self):
        self.popular()
        real = t.copiar_com_hash
        chamadas = []

        def bomba(origem, destino, progresso=None):
            chamadas.append(destino.name)
            if len(chamadas) == 3:  # Ctrl+C no meio da copia do terceiro jogo
                destino.parent.mkdir(parents=True, exist_ok=True)
                destino.write_bytes(b"pela metade")
                raise KeyboardInterrupt
            return real(origem, destino, progresso)

        with mock.patch.object(t, "copiar_com_hash", bomba):
            rc, out = self.lote("--sem-capa")
        self.assertEqual(rc, 130, out)
        self.assertEqual(len(self.catalogo()), 2)  # so os conferidos
        self.assertFalse((self.nuvem / "roms" / "nes" / "C (USA).nes").exists(), "parcial removido")
        rc, out = self.lote("--sem-capa")
        self.assertEqual(rc, 0, out)
        self.assertEqual(len(self.catalogo()), 5)

    def test_queda_antes_de_gravar_o_catalogo_recupera_pelo_diario(self):
        self.popular()
        with mock.patch.object(t, "gravar_catalogo", side_effect=OSError("queda")):
            rc, out = self.lote("--sem-capa", "--limite", "3")
        self.assertFalse((self.nuvem / "catalogo.json").exists())
        self.assertEqual(len(t.EstadoLote(self.estado).diario_ler()), 3)
        with mock.patch.object(t, "copiar_com_hash", side_effect=AssertionError("recopiou")):
            rc, out = self.lote("--sem-capa", "--sistema", "nes")
        self.assertEqual(rc, 0, out)
        self.assertEqual(len(self.catalogo()), 3)
        self.assertEqual(t.EstadoLote(self.estado).diario_ler(), [])

    def test_diario_com_arquivo_sumido_nao_vira_pronto(self):
        self.popular()
        with mock.patch.object(t, "gravar_catalogo", side_effect=OSError("queda")):
            self.lote("--sem-capa", "--limite", "2")
        (self.nuvem / "roms" / "nes" / "A (USA).nes").unlink()
        self.lote("--sem-capa", "--sistema", "nes")
        self.assertEqual(self.ids(), ["nes/a-usa", "nes/b-usa", "nes/c-usa"])
        for j in self.catalogo():
            self.assertTrue((self.nuvem / j["arquivos"][0]["caminho"]).is_file())

    def test_sobra_identica_na_nuvem_e_reaproveitada(self):
        self.jogo("Nintendo", "NES", "A.nes", tam=3000)
        destino = self.nuvem / "roms" / "nes" / "A.nes"
        destino.parent.mkdir(parents=True)
        (self.nuvem / "catalogo.json").write_text('{"versao": 1, "jogos": []}', encoding="utf-8")
        destino.write_bytes((self.jogos / "Nintendo" / "NES" / "A.nes").read_bytes())
        with mock.patch.object(t, "copiar_com_hash", side_effect=AssertionError("recopiou")):
            rc, out = self.lote("--sem-capa")
        self.assertEqual(rc, 0, out)
        self.assertEqual(self.ids(), ["nes/a"])

    def test_sobra_diferente_na_nuvem_e_substituida(self):
        self.jogo("Nintendo", "NES", "A.nes", tam=3000)
        destino = self.nuvem / "roms" / "nes" / "A.nes"
        destino.parent.mkdir(parents=True)
        (self.nuvem / "catalogo.json").write_text('{"versao": 1, "jogos": []}', encoding="utf-8")
        destino.write_bytes(b"z" * 3000)  # mesmo tamanho, outro conteudo
        self.lote("--sem-capa")
        j = self.catalogo()[0]
        self.assertEqual(t.sha256_arquivo(destino), j["arquivos"][0]["sha256"])
        self.assertEqual(destino.read_bytes(), (self.jogos / "Nintendo" / "NES" / "A.nes").read_bytes())

    # ---- erros ----------------------------------------------------------------------------

    def test_erro_no_meio_nao_derruba_o_lote(self):
        self.popular()
        real = t.copiar_com_hash

        def falha(origem, destino, progresso=None):
            if "B (USA)" in origem.name:
                raise OSError("disco com defeito")
            return real(origem, destino, progresso)

        with mock.patch.object(t, "copiar_com_hash", falha):
            rc, out = self.lote("--sem-capa")
        self.assertEqual(rc, 10, out)
        self.assertEqual(self.ids(), ["megadrive/d-usa", "megadrive/e-usa", "nes/a-usa", "nes/c-usa"])
        self.assertIn("Falhas: 1", out)
        self.assertIn("nes/b-usa", out)

    def test_leitura_da_nuvem_diferente_nao_registra(self):
        self.jogo("Nintendo", "NES", "A.nes", tam=3000)
        self.jogo("Nintendo", "NES", "B.nes", tam=4000)
        real = t.sha256_arquivo

        def lê(caminho, progresso=None):
            h = real(caminho, progresso)
            return "0" * 64 if caminho.name == "A.nes" and self.nuvem in caminho.parents else h

        with mock.patch.object(t, "sha256_arquivo", lê):
            rc, out = self.lote("--sem-capa", "--espera-leitura", "1")
        self.assertEqual(rc, 10)
        self.assertEqual(self.ids(), ["nes/b"])

    def test_pouco_espaco_para_antes_de_enviar(self):
        self.popular()
        usage = mock.Mock(free=1024 ** 2)
        with mock.patch.object(t.shutil, "disk_usage", return_value=usage):
            rc, out = self.rodar("lote", "--raiz", str(self.jogos), "--estado", str(self.estado),
                                 "--sem-capa", "--espaco-minimo-gb", "5")
        self.assertEqual(rc, 8, out)
        self.assertIn("pouco espaco", out)
        self.assertFalse((self.nuvem / "roms").exists())

    def test_nuvem_some_no_meio_para_com_aviso(self):
        self.popular()
        real = t.copiar_com_hash
        n = []

        def some(origem, destino, progresso=None):
            n.append(1)
            if len(n) == 2:
                raise OSError("T: desmontou")
            return real(origem, destino, progresso)

        with mock.patch.object(t, "copiar_com_hash", some), \
                mock.patch.object(t, "checar_nuvem", side_effect=[None, None, None,
                                                                  t.NuvemIndisponivel("T: sumiu")] + [None] * 20):
            rc, out = self.lote("--sem-capa")
        self.assertEqual(rc, 7, out)
        self.assertEqual(len(self.catalogo()), 1)  # o primeiro, gravado ao parar

    def test_catalogo_sumido_durante_a_troca_nao_vira_catalogo_vazio(self):
        self.jogo("Nintendo", "NES", "A.nes")
        self.lote("--sem-capa")
        (self.nuvem / "catalogo.json").unlink()  # a BC 250 troca o arquivo: some por uns segundos
        self.jogo("Nintendo", "NES", "B.nes", tam=2000)
        rc, out = self.lote("--sem-capa")
        self.assertEqual(rc, 7, out)
        self.assertFalse((self.nuvem / "catalogo.json").exists(), "nao criou catalogo vazio")

    def _app_com_fila(self, leituras):
        app = Path(self._tmp.name) / "semapp" / "TeleDrive"
        app.mkdir(parents=True)
        self.eventos = []
        fila = iter(leituras)

        def ler(_):
            n = next(fila, 0)
            self.eventos.append(n)
            return n
        gravar = t.gravar_catalogo

        def anotar(*a, **k):
            self.eventos.append("catalogo")
            return gravar(*a, **k)
        for nome, f in (("envios_na_fila", ler), ("gravar_catalogo", anotar)):
            q = mock.patch.object(t, nome, f)
            q.start()
            self.addCleanup(q.stop)

    def test_catalogo_so_e_gravado_com_a_fila_vazia_e_espera_ele_subir(self):
        for i in range(4):
            self.jogo("Nintendo", "NES", f"Jogo {i} (USA).nes")
        self._app_com_fila([3, 1, 0, 0, 1, 0, 0])
        rc, txt = self.lote("--salvar-a-cada", "2")
        self.assertEqual(rc, 0, txt)
        self.assertEqual(self.eventos[:8], [3, 1, 0, 0, "catalogo", 1, 0, 0])
        self.assertEqual(self.eventos[8:], [0, 0, "catalogo", 0, 0])
        self.assertEqual(len(self.ids()), 4)

    def test_fila_parada_guarda_no_diario_e_a_proxima_recupera(self):
        self.jogo("Nintendo", "NES", "Jogo (USA).nes")
        self._app_com_fila(iter(lambda: 5, None))
        rc, txt = self.lote("--espera-fila", "0.05")
        self.assertEqual(rc, 9, txt)
        self.assertIn("diario", txt)
        with mock.patch.object(t, "envios_na_fila", lambda _: 0):
            rc, txt = self.lote()
        self.assertEqual(rc, 0, txt)
        self.assertEqual(len(self.ids()), 1)

    def test_sobra_de_envio_cancelado_nao_conta_como_fila(self):
        import sqlite3
        app = Path(self._tmp.name) / "app"
        (app / "files" / "imports").mkdir(parents=True)
        (app / "files" / "imports" / "sobra.bin").write_bytes(b"x" * 5000)
        self.assertEqual(t.fila_do_app(app), (5000, 0))  # sem banco, conta a pasta
        con = sqlite3.connect(app / "files" / "teledrive.db")
        self.addCleanup(con.close)
        con.execute("CREATE TABLE transfers (state TEXT, sizeBytes INTEGER)")
        con.executemany("INSERT INTO transfers VALUES (?, ?)", [("CANCELLED", 5000), ("COMPLETED", 9)])
        con.commit()
        self.assertEqual(t.fila_do_app(app), (0, 0))
        con.executemany("INSERT INTO transfers VALUES (?, ?)", [("QUEUED", 70), ("RUNNING", 30)])
        con.commit()
        self.assertEqual(t.fila_do_app(app), (100, 0))

    def test_envios_na_fila_le_o_banco_sem_alterar(self):
        app = Path(self._tmp.name) / "app"
        (app / "files").mkdir(parents=True)
        self.assertIsNone(t.envios_na_fila(app))
        con = t.sqlite3.connect(app / "files" / "teledrive.db")
        con.execute("CREATE TABLE transfers (state TEXT)")
        con.executemany("INSERT INTO transfers VALUES (?)", [("QUEUED",), ("RUNNING",), ("COMPLETED",)])
        con.commit()
        con.close()
        self.assertEqual(t.envios_na_fila(app), 2)

    def test_chave_titulo_junta_traducao_e_original(self):
        for a, b in (("Megaman II [BR]", "Mega Man 2 (USA)"), ("8 Eyes [BR]", "8 Eyes (USA)"),
                     ("A Nightmare on Elm Street [BR]", "Nightmare on Elm Street, A (USA)"),
                     ("Legend of Zelda, The (USA)", "The Legend of Zelda [BR]")):
            self.assertEqual(t.chave_titulo(a), t.chave_titulo(b))
        self.assertNotEqual(t.chave_titulo("Mega Man 2 (USA)"), t.chave_titulo("Mega Man 3 (USA)"))
        self.assertNotEqual(t.chave_titulo("Contra (USA)"), t.chave_titulo("Super Contra (USA)"))

    def test_nuvem_desmontada(self):
        self.popular()
        self.nuvem = Path(self._tmp.name) / "Z" / "Biblioteca"
        rc, out = self.lote("--sem-capa")
        self.assertEqual(rc, 7)


if __name__ == "__main__":
    unittest.main()
