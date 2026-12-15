"""
Servidor de Músicas (LAN)

- Abre uma janelinha (sem CMD, por causa da extensão .pyw).
- Você escolhe a pasta com as músicas e a janela mostra o endereço http
  que deve ser digitado no aplicativo Android.
- Lê .mp3, .ogg, .opus, .mp4, .m4a, .aac, .flac e .wav (subpastas incluídas).
- Lista entregue em lotes (o app mostra a barra de carregamento andando).
- Cor de cada música tirada da capa (dentro do arquivo ou cover.jpg/folder.jpg
  na pasta). Precisa do Pillow:  pip install pillow
- Conversão opcional para MP3 com bitrate menor, feita na hora e sem gravar
  nada. Precisa do ffmpeg (ffmpeg.exe no PATH ou ao lado deste arquivo).

A leitura de título/artista/duração/capa usa a biblioteca "mutagen", que já
vem embutida na pasta "vendor" (não precisa instalar nada).
"""

import base64
import colorsys
import glob
import hashlib
import io
import json
import os
import re
import shutil
import socket
import subprocess
import sys
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

# mutagen embutido (um .whl é um zip e pode ser importado direto, sem instalar)
_HERE = os.path.dirname(os.path.abspath(__file__))
for _wheel in glob.glob(os.path.join(_HERE, "vendor", "*.whl")):
    if _wheel not in sys.path:
        sys.path.append(_wheel)

try:
    from mutagen import File as MutagenFile
except Exception:  # mutagen indisponível
    MutagenFile = None

try:
    from PIL import Image
except Exception:  # Pillow não instalado: sem cores
    Image = None

EXTENSIONS = {
    ".mp3": "audio/mpeg",
    ".ogg": "audio/ogg",
    ".oga": "audio/ogg",
    ".opus": "audio/ogg",
    ".mp4": "audio/mp4",
    ".m4a": "audio/mp4",
    ".aac": "audio/aac",
    ".flac": "audio/flac",
    ".wav": "audio/wav",
}

COVER_NAMES = ("cover", "folder", "front", "album", "albumart", "capa")
COVER_EXTS = (".jpg", ".jpeg", ".png", ".bmp", ".webp")

PORT_START = 8000
PORT_TRIES = 20
CHUNK = 64 * 1024
PAGE_DEFAULT = 10

# Ajustes feitos na janela (lidos a cada requisição)
SETTINGS = {
    "kbps": 0,        # 0 = enviar o arquivo original
    "delay_ms": 300,  # atraso artificial por lote da lista (teste da barra)
}

KBPS_MIN, KBPS_MAX = 8, 320


# --------------------------------------------------------------------------
# ffmpeg
# --------------------------------------------------------------------------
def find_ffmpeg():
    for name in ("ffmpeg.exe", "ffmpeg"):
        local = os.path.join(_HERE, name)
        if os.path.isfile(local):
            return local
    return shutil.which("ffmpeg")


# --------------------------------------------------------------------------
# Metadados, capa e cor
# --------------------------------------------------------------------------
def _tag(f, key):
    try:
        value = f.get(key)
    except Exception:
        return ""
    if not value:
        return ""
    if isinstance(value, (list, tuple)):
        value = value[0]
    return str(value).strip()


def extract_embedded_cover(path):
    """Bytes da imagem de capa embutida no arquivo (ou None)."""
    if MutagenFile is None:
        return None
    try:
        f = MutagenFile(path)
        if f is None:
            return None
        tags = getattr(f, "tags", None)
        # MP3 / WAV / AIFF (ID3)
        if tags is not None and hasattr(tags, "getall"):
            for apic in tags.getall("APIC"):
                if apic.data:
                    return bytes(apic.data)
        # MP4 / M4A
        if tags is not None:
            try:
                covr = tags["covr"] if "covr" in tags else None
            except Exception:
                covr = None
            if covr:
                return bytes(covr[0])
        # FLAC
        pictures = getattr(f, "pictures", None)
        if pictures:
            return bytes(pictures[0].data)
        # OGG Vorbis / Opus (imagem FLAC em base64)
        if tags is not None:
            try:
                blocks = tags.get("metadata_block_picture")
            except Exception:
                blocks = None
            if blocks:
                from mutagen.flac import Picture
                return bytes(Picture(base64.b64decode(blocks[0])).data)
    except Exception:
        pass
    return None


def find_folder_cover(path):
    """Imagem de capa na mesma pasta (cover.jpg, folder.png, ...)."""
    folder = os.path.dirname(path)
    try:
        names = os.listdir(folder)
    except OSError:
        return None
    wanted = {}
    for name in names:
        base, ext = os.path.splitext(name)
        if ext.lower() in COVER_EXTS and base.lower() in COVER_NAMES:
            wanted[base.lower()] = os.path.join(folder, name)
    for base in COVER_NAMES:
        if base in wanted:
            return wanted[base]
    return None


def dominant_color(image_bytes):
    """Cor dominante (#rrggbb) já ajustada para ficar legível com texto branco."""
    if Image is None or not image_bytes:
        return ""
    try:
        im = Image.open(io.BytesIO(image_bytes))
        try:
            im.draft("RGB", (160, 160))
        except Exception:
            pass
        im = im.convert("RGB")
        im.thumbnail((48, 48))
        buckets = {}
        for r, g, b in im.getdata():
            h, s, v = colorsys.rgb_to_hsv(r / 255.0, g / 255.0, b / 255.0)
            if v < 0.12 or (v > 0.95 and s < 0.12):  # quase preto / quase branco
                continue
            key = (r >> 5, g >> 5, b >> 5)
            weight = 0.3 + s  # cores vivas pesam mais que cinzas
            entry = buckets.get(key)
            if entry is None:
                buckets[key] = [weight, 1, r, g, b]
            else:
                entry[0] += weight
                entry[1] += 1
                entry[2] += r
                entry[3] += g
                entry[4] += b
        if not buckets:
            return ""
        _w, n, r, g, b = max(buckets.values(), key=lambda e: e[0])
        r, g, b = r / n / 255.0, g / n / 255.0, b / n / 255.0
        h, s, v = colorsys.rgb_to_hsv(r, g, b)
        v = min(max(v, 0.38), 0.70)  # nem claro demais, nem escuro demais
        r, g, b = colorsys.hsv_to_rgb(h, s, v)
        return "#%02x%02x%02x" % (int(r * 255), int(g * 255), int(b * 255))
    except Exception:
        return ""


def cover_color(path):
    data = extract_embedded_cover(path)
    color = dominant_color(data) if data else ""
    if not color:
        cover_file = find_folder_cover(path)
        if cover_file:
            try:
                with open(cover_file, "rb") as fh:
                    color = dominant_color(fh.read())
            except OSError:
                pass
    return color


def read_metadata(path):
    """Retorna dict com título, artista, álbum, duração (ms), bitrate (kbit/s) e cor."""
    meta = {
        "title": os.path.splitext(os.path.basename(path))[0],
        "artist": "",
        "album": "",
        "durationMs": 0,
        "bitrate": 0,
        "color": "",
    }
    if MutagenFile is None:
        return meta

    # 1) duração e bitrate (não dependem das tags)
    try:
        f = MutagenFile(path)
        if f is not None:
            info = getattr(f, "info", None)
            meta["durationMs"] = int((getattr(info, "length", 0) or 0) * 1000)
            meta["bitrate"] = int((getattr(info, "bitrate", 0) or 0) / 1000)
    except Exception:
        pass

    # 2) tags simplificadas (título/artista/álbum)
    try:
        f = MutagenFile(path, easy=True)
        if f is not None:
            meta["title"] = _tag(f, "title") or meta["title"]
            meta["artist"] = _tag(f, "artist") or _tag(f, "albumartist")
            meta["album"] = _tag(f, "album")
            if not meta["durationMs"]:
                length = getattr(getattr(f, "info", None), "length", 0) or 0
                meta["durationMs"] = int(length * 1000)
    except Exception:
        pass

    # 3) cor da capa
    if Image is not None:
        meta["color"] = cover_color(path)
    return meta


class Library:
    def __init__(self):
        self.root = None
        self._songs = {}  # id -> dict (com "path")
        self._cache = {}  # path -> (chave, meta)
        self._lock = threading.Lock()
        self._scan_lock = threading.Lock()

    def set_root(self, root):
        with self._lock:
            self.root = root
        return self.scan()

    def scan(self):
        with self._scan_lock:
            root = self.root
            songs = {}
            if root and os.path.isdir(root):
                for folder, _dirs, files in os.walk(root):
                    for name in files:
                        ext = os.path.splitext(name)[1].lower()
                        if ext not in EXTENSIONS:
                            continue
                        path = os.path.join(folder, name)
                        try:
                            st = os.stat(path)
                        except OSError:
                            continue
                        key = (st.st_mtime, st.st_size)
                        cached = self._cache.get(path)
                        if cached and cached[0] == key:
                            meta = cached[1]
                        else:
                            meta = read_metadata(path)
                            self._cache[path] = (key, meta)
                        rel = os.path.relpath(path, root).replace("\\", "/")
                        song_id = hashlib.md5(rel.lower().encode("utf-8")).hexdigest()[:12]
                        songs[song_id] = {
                            "id": song_id,
                            "title": meta["title"],
                            "artist": meta["artist"],
                            "album": meta["album"],
                            "durationMs": meta["durationMs"],
                            "bitrate": meta["bitrate"],
                            "color": meta["color"],
                            "ext": ext.lstrip("."),
                            "sizeBytes": st.st_size,
                            "path": path,
                        }
            with self._lock:
                self._songs = songs
            return len(songs)

    def sorted_songs(self):
        with self._lock:
            items = list(self._songs.values())
        items.sort(key=lambda s: (s["title"].lower(), s["artist"].lower()))
        return items

    def listing(self, offset=0, limit=None):
        items = self.sorted_songs()
        total = len(items)
        if limit is not None:
            items = items[offset:offset + limit]
        public = [{k: v for k, v in s.items() if k != "path"} for s in items]
        return {
            "folder": os.path.basename(self.root or ""),
            "total": total,
            "offset": offset,
            "kbps": effective_kbps(),
            "songs": public,
        }

    def song(self, song_id):
        with self._lock:
            return self._songs.get(song_id)


LIBRARY = Library()


def effective_kbps():
    """kbit/s configurado, ou 0 se a conversão estiver desligada/indisponível."""
    kbps = int(SETTINGS.get("kbps") or 0)
    if kbps <= 0 or not find_ffmpeg():
        return 0
    return min(max(kbps, KBPS_MIN), KBPS_MAX)


# --------------------------------------------------------------------------
# Servidor HTTP (com suporte a Range, necessário para avançar/voltar a música)
# --------------------------------------------------------------------------
class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "ServidorMusicas/2.0"

    def log_message(self, fmt, *args):  # sem logs (não há console)
        pass

    def do_HEAD(self):
        self._route(head_only=True)

    def do_GET(self):
        self._route(head_only=False)

    def _route(self, head_only):
        parsed = urllib.parse.urlparse(self.path)
        path = parsed.path
        query = urllib.parse.parse_qs(parsed.query)
        try:
            if path in ("/", "/index.html"):
                count = len(LIBRARY.sorted_songs())
                body = ("Servidor de Músicas ativo. %d música(s).\n" % count).encode("utf-8")
                self._send_bytes(200, body, "text/plain; charset=utf-8", head_only)
            elif path == "/api/songs":
                self._send_songs(query, head_only)
            elif path.startswith("/stream/"):
                song_id = path[len("/stream/"):].split("/")[0].split(".")[0]
                song = LIBRARY.song(song_id)
                if not song or not os.path.isfile(song["path"]):
                    self._send_bytes(404, b"Musica nao encontrada", "text/plain; charset=utf-8", head_only)
                else:
                    kbps = effective_kbps()
                    if kbps and (not song["bitrate"] or song["bitrate"] > kbps):
                        self._send_transcoded(song["path"], kbps, head_only)
                    else:
                        self._send_file(song["path"], head_only)
            else:
                self._send_bytes(404, b"Nao encontrado", "text/plain; charset=utf-8", head_only)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            pass

    def _int_arg(self, query, name, default):
        try:
            return max(0, int(query.get(name, [default])[0]))
        except (ValueError, TypeError):
            return default

    def _send_songs(self, query, head_only):
        offset = self._int_arg(query, "offset", 0)
        paged = "limit" in query
        limit = max(1, self._int_arg(query, "limit", PAGE_DEFAULT)) if paged else None
        if offset == 0:
            LIBRARY.scan()  # recomeçou a lista: reflete a pasta atual
        if paged:
            delay = int(SETTINGS.get("delay_ms") or 0)
            if delay > 0:
                time.sleep(min(delay, 5000) / 1000.0)
        body = json.dumps(LIBRARY.listing(offset, limit), ensure_ascii=False).encode("utf-8")
        self._send_bytes(200, body, "application/json; charset=utf-8", head_only)

    def _send_bytes(self, status, body, content_type, head_only):
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-cache")
        self.end_headers()
        if not head_only:
            self.wfile.write(body)

    def _send_transcoded(self, file_path, kbps, head_only):
        """Converte para MP3 na hora e envia direto (nada é gravado em disco)."""
        self.send_response(200)
        self.send_header("Content-Type", "audio/mpeg")
        self.send_header("Cache-Control", "no-cache")
        self.send_header("Connection", "close")  # sem Content-Length: o fim é o fechamento
        self.end_headers()
        self.close_connection = True
        if head_only:
            return

        cmd = [find_ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin",
               "-i", file_path, "-vn", "-map", "0:a:0", "-c:a", "libmp3lame",
               "-b:a", "%dk" % kbps]
        if kbps < 32:  # MP3 MPEG-1 só aceita >= 32 kbit/s; abaixo disso usa 22,05 kHz
            cmd += ["-ar", "22050"]
        cmd += ["-write_xing", "0", "-f", "mp3", "pipe:1"]

        flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)  # sem janela preta no Windows
        proc = subprocess.Popen(cmd, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                                stderr=subprocess.DEVNULL, bufsize=0, creationflags=flags)
        try:
            while True:
                data = proc.stdout.read(CHUNK)
                if not data:
                    break
                self.wfile.write(data)
        finally:
            if proc.poll() is None:
                proc.kill()
            try:
                proc.stdout.close()
            except Exception:
                pass
            proc.wait()

    def _send_file(self, file_path, head_only):
        size = os.path.getsize(file_path)
        ext = os.path.splitext(file_path)[1].lower()
        content_type = EXTENSIONS.get(ext, "application/octet-stream")

        start, end, status = 0, size - 1, 200
        range_header = self.headers.get("Range")
        if range_header and size > 0:
            m = re.match(r"^bytes=(\d*)-(\d*)$", range_header.strip())
            if m:
                first, last = m.groups()
                if first == "" and last == "":
                    m = None
                elif first == "":  # últimos N bytes
                    start = max(0, size - int(last))
                else:
                    start = int(first)
                    if last:
                        end = min(int(last), size - 1)
                if m:
                    if start > end or start >= size:
                        self.send_response(416)
                        self.send_header("Content-Range", "bytes */%d" % size)
                        self.send_header("Content-Length", "0")
                        self.end_headers()
                        return
                    status = 206

        length = max(0, end - start + 1)
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(length))
        if status == 206:
            self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, size))
        self.end_headers()
        if head_only or length == 0:
            return

        with open(file_path, "rb") as f:
            f.seek(start)
            remaining = length
            while remaining > 0:
                data = f.read(min(CHUNK, remaining))
                if not data:
                    break
                self.wfile.write(data)
                remaining -= len(data)


class MusicServer:
    def __init__(self):
        self.httpd = None
        self.port = None

    def start(self):
        if self.httpd:
            return self.port
        last_error = None
        for port in range(PORT_START, PORT_START + PORT_TRIES):
            try:
                self.httpd = ThreadingHTTPServer(("0.0.0.0", port), Handler)
                self.httpd.daemon_threads = True
                self.port = port
                threading.Thread(target=self.httpd.serve_forever, daemon=True).start()
                return port
            except OSError as e:
                last_error = e
        raise last_error

    def stop(self):
        if self.httpd:
            try:
                self.httpd.shutdown()
                self.httpd.server_close()
            except Exception:
                pass
            self.httpd = None


def lan_ip():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("10.255.255.255", 1))
        return s.getsockname()[0]
    except Exception:
        return "127.0.0.1"
    finally:
        s.close()


# --------------------------------------------------------------------------
# Janela
# --------------------------------------------------------------------------
def main():
    import tkinter as tk
    from tkinter import filedialog, messagebox, ttk

    server = MusicServer()

    root = tk.Tk()
    root.title("Servidor de Músicas")
    root.geometry("440x330")
    root.resizable(False, False)

    frame = ttk.Frame(root, padding=14)
    frame.pack(fill="both", expand=True)

    status = tk.StringVar(value="Nenhuma pasta selecionada.")
    url_var = tk.StringVar(value="")
    kbps_var = tk.StringVar(value="0")
    delay_var = tk.StringVar(value=str(SETTINGS["delay_ms"]))
    info = tk.StringVar(value="")

    ttk.Label(frame, textvariable=status, wraplength=410).grid(row=0, column=0, columnspan=4, sticky="w")

    choose_btn = ttk.Button(frame, text="Selecionar pasta de músicas")
    choose_btn.grid(row=1, column=0, columnspan=4, sticky="ew", pady=(10, 8))

    url_hint = ttk.Label(frame, text="Digite este endereço no aplicativo:")
    url_hint.grid(row=2, column=0, columnspan=4, sticky="w")
    url_row = ttk.Frame(frame)
    url_row.grid(row=3, column=0, columnspan=4, sticky="ew", pady=(2, 0))
    url_entry = ttk.Entry(url_row, textvariable=url_var, state="readonly", font=("Consolas", 12))
    url_entry.pack(side="left", fill="x", expand=True)

    def copy_url():
        root.clipboard_clear()
        root.clipboard_append(url_var.get())
        info.set("Endereço copiado!")

    ttk.Button(url_row, text="Copiar", width=8, command=copy_url).pack(side="left", padx=(6, 0))
    url_hint.grid_remove()
    url_row.grid_remove()

    ttk.Separator(frame).grid(row=4, column=0, columnspan=4, sticky="ew", pady=10)

    digits = (root.register(lambda text: text == "" or (text.isdigit() and len(text) <= 4)), "%P")

    ttk.Label(frame, text="Qualidade (kbit/s):").grid(row=5, column=0, sticky="w")
    ttk.Entry(frame, textvariable=kbps_var, width=7, validate="key", validatecommand=digits
              ).grid(row=5, column=1, sticky="w", padx=(6, 0))
    ttk.Label(frame, text="0 = original (sem converter)", foreground="#555555"
              ).grid(row=5, column=2, columnspan=2, sticky="w", padx=(8, 0))

    ttk.Label(frame, text="Atraso por lote (ms):").grid(row=6, column=0, sticky="w", pady=(6, 0))
    ttk.Entry(frame, textvariable=delay_var, width=7, validate="key", validatecommand=digits
              ).grid(row=6, column=1, sticky="w", padx=(6, 0), pady=(6, 0))
    ttk.Label(frame, text="só para testar a barra de carregamento", foreground="#555555"
              ).grid(row=6, column=2, columnspan=2, sticky="w", padx=(8, 0), pady=(6, 0))

    ttk.Label(frame, textvariable=info, foreground="#555555", wraplength=410, justify="left"
              ).grid(row=7, column=0, columnspan=4, sticky="w", pady=(12, 0))

    def refresh_info():
        parts = []
        kbps = int(SETTINGS["kbps"] or 0)
        if kbps > 0 and not find_ffmpeg():
            parts.append("ffmpeg não encontrado: enviando o arquivo original.")
        elif kbps > 0:
            parts.append("Convertendo para MP3 de %d kbit/s (só músicas com bitrate maior)." % effective_kbps())
        if Image is None:
            parts.append("Pillow não instalado: sem cores da capa (pip install pillow).")
        if MutagenFile is None:
            parts.append("Pasta 'vendor' não encontrada: sem título, autor e duração.")
        info.set("\n".join(parts))

    def on_kbps(*_):
        text = kbps_var.get()
        SETTINGS["kbps"] = int(text) if text.isdigit() else 0
        refresh_info()

    def on_delay(*_):
        text = delay_var.get()
        SETTINGS["delay_ms"] = int(text) if text.isdigit() else 0

    kbps_var.trace_add("write", on_kbps)
    delay_var.trace_add("write", on_delay)
    refresh_info()

    def choose_folder():
        folder = filedialog.askdirectory(title="Escolha a pasta com as músicas")
        if not folder:
            return
        root.config(cursor="watch")
        root.update_idletasks()
        count = LIBRARY.set_root(folder)
        root.config(cursor="")
        try:
            port = server.start()
        except OSError as e:
            messagebox.showerror("Erro", "Não consegui abrir o servidor:\n%s" % e)
            return
        status.set("Pasta: %s\n%d música(s) encontrada(s)." % (folder, count))
        url_var.set("http://%s:%d" % (lan_ip(), port))
        url_hint.grid()
        url_row.grid()
        choose_btn.configure(text="Trocar pasta")

    choose_btn.configure(command=choose_folder)

    def on_close():
        server.stop()
        root.destroy()

    root.protocol("WM_DELETE_WINDOW", on_close)
    root.mainloop()


if __name__ == "__main__":
    main()
