import json,os,sys
S=os.path.dirname(os.path.abspath(__file__)); d=json.load(open(S+'/sistemas.json',encoding='utf-8'))['sistemas']
FORA=set('''android androidapps androidgames roms shortcuts desktop steam epic lutris kodi emulators electron cloud windows
generic-applications moonlight remoteplay ports flash genesis genesiswide 3ds jaguar sneshd snesna saturnjp megacdjp megadrivejp
sega32xjp sega32xna neogeocdjp segacd mark3 tg16 tg-cd famicom sfc msx1 mame-advmame mame-mame4all consolearcade pcarcade
laserdisc fba cps primehacks cavestory sgb amiga600 amiga1200 videopac stratagus arcade tanodragon mess'''.split())
d['ps5']={'nome':'Sony PlayStation 5','ext':['.zar']}; d['switch2']={'nome':'Nintendo Switch 2','ext':['.nup','.nsp','.xci']}
LIXO={'.desktop','.sh','.appimage','.exe','.lnk','.url','.bat','.com'}
DISCO={'psx','ps2','saturn','dreamcast','megacd','pcenginecd','neogeocd','3do','cdimono1','amigacd32','cdtv','pcfx','atarijaguarcd','fmtowns','gc','wii','psp'}
ARC={'mame','fbneo','neogeo','cps1','cps2','cps3','naomi','naomi2','naomigd','atomiswave','model2','model3','cave','daphne'}
n=0; out=sys.argv[1]; faz=len(sys.argv)>2
for k,v in sorted(d.items()):
    if k in FORA: continue
    ext=[e for e in v['ext'] if e not in LIXO or k in('dos','windows3x','windows9x')]
    t=[f"{v['nome']}",'='*len(v['nome']),'',f'Coloque aqui os jogos de {v["nome"]}.','','Formatos aceitos pela BC-250:','  '+('  '.join(ext) or '(veja o emulador)'),'']
    t+=['Como usar:','- Copie o arquivo do jogo para esta pasta. Um arquivo por jogo, com o nome do jogo.',
        '- Traduzidos para o português: crie uma pasta PT-BR aqui dentro e coloque lá.']
    if k in DISCO: t+=['- Jogo com .cue e .bin: copie todos os arquivos juntos. Se puder, prefira .chd ou .iso (um arquivo só).' if ('.cue' in ext) else '- Prefira o jogo em um arquivo só.']
    if k=='ps3': t+=['- Jogo .ps3dir é uma pasta: copie a pasta inteira.']
    if k in ARC: t+=['- Arcade: NÃO mude o nome do arquivo .zip nem abra o conteúdo; o emulador usa o nome para achar o jogo.']
    t+=['- Não coloque aqui BIOS, saves nem capas.','','Para abrir na BC-250, o emulador deste sistema precisa estar configurado lá.','Este arquivo é só um lembrete e não aparece na lista de jogos.','']
    n+=1
    if faz:
        p=os.path.join(out,k); os.makedirs(p,exist_ok=True); f=os.path.join(p,'_LEIA-ME.txt')
        if not os.path.exists(f): open(f,'w',encoding='utf-8-sig',newline='').write('\r\n'.join(t))
    elif k in('psx','neogeo'): print('\n'.join(t))
if faz:
    f=os.path.join(out,'_LEIA-ME.txt')
    L=['BIBLIOTECA DE JOGOS','===================','','Cada pasta é um sistema. Coloque o jogo na pasta certa.','Dentro de cada uma há um _LEIA-ME.txt com os formatos aceitos.','NÃO edite nem apague o arquivo catalogo.json, na pasta Biblioteca: ele é a lista oficial dos jogos.','','Pasta: sistema','--------------']+[f"{k}: {d[k]['nome']}" for k in sorted(d) if k not in FORA]
    if not os.path.exists(f): open(f,'w',encoding='utf-8-sig',newline='').write('\r\n'.join(L)+'\r\n')
print(n,'pastas',[k for k in sorted(d) if k not in FORA])
