<div align="center">

<img src="docs/imagens/icone.png" width="110" alt="Ícone do BC Cloud">

# BC Cloud

**Sua biblioteca de jogos em uma nuvem particular, no seu próprio Telegram.**
Windows e Linux, pensado para a AMD BC-250.

[English summary](#english-summary)

</div>

![Tela Início do BC Cloud](docs/imagens/inicio-claro.png)

## O que é

O BC Cloud guarda a sua coleção de jogos em um canal privado do Telegram, na sua conta. No Windows,
a nuvem aparece como a unidade `T:`: você copia um jogo para lá e ele sobe. No Linux, a mesma
biblioteca aparece em `~/TeleDrive`, pronta para outros programas usarem.

É uma versão modificada do [TeleDrive](https://github.com/Mahmud0808/TeleDrive), de Mahmudul Hasan
Khan (DrDisagree), que continua sendo a base de tudo: envio, criptografia opcional e sincronização.
O autor original não tem relação com esta versão nem a endossa.

## O que esta versão acrescenta

- **Unidade virtual:** `T:` no Windows (WinFsp) e `~/TeleDrive` no Linux (FUSE).
- **Biblioteca de jogos:** sistemas agrupados por fabricante, em um menu que recolhe e expande.
- **Lista de jogos (`catalogo.json`):** título, sistema, tamanho e SHA-256 de cada arquivo.
- **Situação de cada jogo:** só na nuvem, neste computador, enviando ou precisando de atenção.
- **Manter no PC e Liberar espaço:** só apaga cópias criadas pelo programa, nunca o seu original.
- **Painel de envios:** fila, velocidade e tempo restante.
- **Set completo:** quantos jogos oficiais de cada sistema você tem e quais faltam, por região, com base
  nas listas No-Intro e Redump. Só informa, não baixa nada.
- **Envio em lote:** `tools/biblioteca/teledrive_biblioteca.py`, que confere cada jogo depois de enviar.

![Lista de jogos com a ficha](docs/imagens/jogos-sistema-claro.png)

*As imagens usam dados de exemplo.*

## Situação

Primeira versão publicada, em uso diário e ainda em desenvolvimento. Por enquanto só o código está
disponível, sem instalador. O aplicativo Android vem do projeto original e não foi testado aqui.

## Compilar

Você precisa do JDK 21.

```
./gradlew :desktop:createDistributable
```

No Windows, instale também o [WinFsp](https://winfsp.dev). No Linux, o `fuse3`.

Ao abrir pela primeira vez, o programa pede as suas credenciais da API do Telegram, criadas em
[my.telegram.org](https://my.telegram.org). O passo a passo está no
[guia do TeleDrive](docs/teledrive/README.md).

Testes:

```
./gradlew :shared:desktopTest :ui:desktopTest :desktop:test
```

## Avisos

- O projeto **não inclui jogos, BIOS nem links para baixá-los**. Use apenas cópias que você tem
  direito de usar.
- O Telegram não garante armazenamento permanente. Mantenha outra cópia do que for importante.
- Não compartilhe a pasta de dados do programa: ela guarda a sua sessão do Telegram.

## Licença

[Apache 2.0](LICENSE), a mesma do TeleDrive. Os créditos e o resumo das mudanças estão em
[NOTICE](NOTICE).

## English summary

BC Cloud is a modified version of [TeleDrive](https://github.com/Mahmud0808/TeleDrive) by Mahmudul
Hasan Khan (DrDisagree). It turns a private Telegram channel into a personal game library: a `T:`
drive on Windows, a FUSE mount on Linux, a per-system game list and a new desktop interface. It was
built with the AMD BC-250 in mind. Source only for now; you need your own Telegram API credentials
to sign in. No games, BIOS files or download links are included. The original author is not
affiliated with this version and does not endorse it.
