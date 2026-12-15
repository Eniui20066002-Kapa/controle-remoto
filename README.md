# LAN Music

Reprodutor de músicas para **Android 6.0+** que toca arquivos direto do seu PC pela rede local (Wi-Fi/roteador).

```
server/   -> servidor Python (janela simples, sem CMD)
android/  -> aplicativo Android (Kotlin, minSdk 23)
```

## 1) Servidor no PC

1. Instale o Python 3 (com tkinter, que já vem no instalador oficial do Windows).
2. Para as cores tiradas da capa: `pip install pillow` (opcional; sem ele só fica sem cores).
3. Para converter o bitrate: ter o `ffmpeg.exe` no PATH ou ao lado do `servidor_musicas.pyw` (opcional).
4. A biblioteca que lê título, autor, duração e capa (`mutagen`) já vem em `server/vendor`. Mantenha a pasta `vendor` junto do `.pyw`.
5. Dê dois cliques em `server/servidor_musicas.pyw` (abre sem janela de CMD).
6. Clique em **Selecionar pasta de músicas**. A janela mostra o endereço, por exemplo `http://192.168.0.10:8000`.
7. Na primeira vez, o Windows pergunta sobre o firewall: permita em **redes privadas**.

Na janela do servidor:
- **Qualidade (kbit/s):** qualquer número (8 a 320). As músicas com bitrate maior são convertidas para MP3 na hora, sem gravar nada. `0` envia o arquivo original. Vale para a próxima música aberta.
- **Atraso por lote (ms):** pausa artificial entre os lotes da lista, só para ver a barra de carregamento andando. Use `0` para carregar sem atraso.

Formatos: `.mp3`, `.ogg`, `.opus`, `.mp4` (só o áudio), `.m4a`, `.aac`, `.flac`, `.wav`. Subpastas também são lidas.
A cor vem da capa dentro do arquivo ou de `cover.jpg`/`folder.jpg` na pasta da música.

## 2) App no celular

1. Baixe o `LanMusic.apk` em **Releases** (gerado automaticamente pelo GitHub Actions) e instale
   (permita "fontes desconhecidas").
2. Abra o app e digite o endereço da janela do servidor (ex.: `192.168.0.10:8000`).
3. A lista chega aos poucos (barra de carregamento) com título, autor, tipo e duração. Toque numa música para tocar direto;
   o controle (barra de tempo, anterior, play/pause, próxima, aleatório e repetir) fica embaixo da lista.
   A música tocando e o painel de controle usam a cor da capa.
4. Engrenagem: endereço do servidor e **Carregar a música inteira antes de tocar** (baixa tudo antes, mostra a porcentagem e
   permite avançar/voltar mesmo com a conversão de bitrate ligada).

Com a conversão de bitrate ligada e sem a opção acima, a barra de tempo só mostra o tempo (não dá para pular).

Celular e PC precisam estar na mesma rede. Dica: reserve um IP fixo para o PC no roteador.

## Compilar

O APK é compilado pelo workflow `.github/workflows/build.yml` a cada push em `android/`.
Para compilar localmente, abra a pasta `android/` no Android Studio.
