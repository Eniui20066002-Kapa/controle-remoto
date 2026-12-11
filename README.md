# LAN Music

Reprodutor de músicas para **Android 6.0+** que toca arquivos direto do seu PC pela rede local (Wi-Fi/roteador).

```
server/   -> servidor Python (janela simples, sem CMD)
android/  -> aplicativo Android (Kotlin, minSdk 23)
```

## 1) Servidor no PC

1. Instale o Python 3 (com tkinter, que já vem no instalador oficial do Windows).
2. Nada mais para instalar: a biblioteca que lê título, autor e duração (`mutagen`) já vem na pasta `server/vendor`. Mantenha a pasta `vendor` junto do `.pyw`.
3. Dê dois cliques em `server/servidor_musicas.pyw` (abre sem janela de CMD).
4. Clique em **Selecionar pasta de músicas**. A janela mostra o endereço, por exemplo `http://192.168.0.10:8000`.
5. Na primeira vez, o Windows pergunta sobre o firewall: permita em **redes privadas**.

Formatos: `.mp3`, `.ogg`, `.opus`, `.mp4` (só o áudio), `.m4a`, `.aac`, `.flac`, `.wav`. Subpastas também são lidas.

## 2) App no celular

1. Baixe o `LanMusic.apk` em **Releases** (gerado automaticamente pelo GitHub Actions) e instale
   (permita "fontes desconhecidas").
2. Abra o app e digite o endereço da janela do servidor (ex.: `192.168.0.10:8000`).
3. A lista mostra título, autor, tipo do arquivo e duração. Toque numa música para tocar direto;
   o controle (barra de tempo, anterior, play/pause, próxima, aleatório e repetir) fica embaixo da lista.
   Use o botão de atualizar (setas) quando adicionar músicas na pasta.

Celular e PC precisam estar na mesma rede. Dica: reserve um IP fixo para o PC no roteador.

## Compilar

O APK é compilado pelo workflow `.github/workflows/build.yml` a cada push em `android/`.
Para compilar localmente, abra a pasta `android/` no Android Studio.
