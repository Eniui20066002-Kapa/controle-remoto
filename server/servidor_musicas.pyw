"""
Servidor de Músicas (LAN)

- Abre uma janelinha (sem CMD, por causa da extensão .pyw).
- Você escolhe a pasta com as músicas e a janela mostra o endereço http
  que deve ser digitado no aplicativo Android.
- Lê .mp3, .ogg, .opus, .mp4, .m4a, .aac, .flac e .wav (subpastas incluídas).

A leitura de título/artista/duração usa a biblioteca "mutagen", que já vem
embutida na pasta "vendor" (não precisa instalar nada).
"""

import glob
import hashlib
import json
import os
import re
import socket
import sys
import threading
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

PORT_START = 8000
PORT_TRIES = 20
CHUNK = 64 * 1024


# --------------------------------------------------------------------------
# Biblioteca de músicas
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


def read_metadata(path):
    """Retorna (titulo, artista, album, duracao_em_ms)."""
    title = os.path.splitext(os.path.basename(path))[0]
    artist = album = ""
    duration_ms = 0
    if MutagenFile is None:
        return title, artist, album, duration_ms

    # 1) duração (não depende das tags)
    try:
        f = MutagenFile(path)
        if f is not None:
            length = getattr(getattr(f, "info", None), "length", 0) or 0
            duration_ms = int(length * 1000)
    except Exception:
        pass

    # 2) tags simplificadas (título/artista/álbum)
    try:
        f = MutagenFile(path, easy=True)
        if f is not None:
            title = _tag(f, "title") or title
            artist = _tag(f, "artist") or _tag(f, "albumartist")
            album = _tag(f, "album")
            if not duration_ms:
                length = getattr(getattr(f, "info", None), "length", 0) or 0
                duration_ms = int(length * 1000)
    except Exception:
        pass
    return title, artist, album, duration_ms


class Library:
    def __init__(self):
        self.root = None
        self._songs = {}  # id -> dict (com "path")
        self._cache = {}  # path -> (mtime, size, meta)
        self._lock = threading.Lock()

    def set_root(self, root):
        with self._lock:
            self.root = root
        return self.scan()

    def scan(self):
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
                    title, artist, album, duration_ms = meta
                    songs[song_id] = {
                        "id": song_id,
                        "title": title,
                        "artist": artist,
                        "album": album,
                        "durationMs": duration_ms,
                        "ext": ext.lstrip("."),
                        "sizeBytes": st.st_size,
                        "path": path,
                    }
        with self._lock:
            self._songs = songs
        return len(songs)

    def listing(self):
        with self._lock:
            items = list(self._songs.values())
        items.sort(key=lambda s: (s["title"].lower(), s["artist"].lower()))
        public = [{k: v for k, v in s.items() if k != "path"} for s in items]
        return {"folder": os.path.basename(self.root or ""), "songs": public}

    def path_of(self, song_id):
        with self._lock:
            song = self._songs.get(song_id)
        return song["path"] if song else None


LIBRARY = Library()


# --------------------------------------------------------------------------
# Servidor HTTP (com suporte a Range, necessário para avançar/voltar a música)
# --------------------------------------------------------------------------
class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "ServidorMusicas/1.0"

    def log_message(self, fmt, *args):  # sem logs (não há console)
        pass

    def do_HEAD(self):
        self._route(head_only=True)

    def do_GET(self):
        self._route(head_only=False)

    def _route(self, head_only):
        path = urllib.parse.urlparse(self.path).path
        try:
            if path in ("/", "/index.html"):
                count = len(LIBRARY.listing()["songs"])
                body = ("Servidor de Músicas ativo. %d música(s).\n" % count).encode("utf-8")
                self._send_bytes(200, body, "text/plain; charset=utf-8", head_only)
            elif path == "/api/songs":
                LIBRARY.scan()  # sempre reflete a pasta atual
                body = json.dumps(LIBRARY.listing(), ensure_ascii=False).encode("utf-8")
                self._send_bytes(200, body, "application/json; charset=utf-8", head_only)
            elif path.startswith("/stream/"):
                song_id = path[len("/stream/"):].split("/")[0].split(".")[0]
                file_path = LIBRARY.path_of(song_id)
                if not file_path or not os.path.isfile(file_path):
                    self._send_bytes(404, b"Musica nao encontrada", "text/plain; charset=utf-8", head_only)
                else:
                    self._send_file(file_path, head_only)
            else:
                self._send_bytes(404, b"Nao encontrado", "text/plain; charset=utf-8", head_only)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            pass

    def _send_bytes(self, status, body, content_type, head_only):
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-cache")
        self.end_headers()
        if not head_only:
            self.wfile.write(body)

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
    root.geometry("420x210")
    root.resizable(False, False)

    frame = ttk.Frame(root, padding=14)
    frame.pack(fill="both", expand=True)

    status = tk.StringVar(value="Nenhuma pasta selecionada.")
    url_var = tk.StringVar(value="")
    info = tk.StringVar(value="")

    ttk.Label(frame, textvariable=status, wraplength=390).pack(anchor="w")

    choose_btn = ttk.Button(frame, text="Selecionar pasta de músicas")
    choose_btn.pack(fill="x", pady=(10, 8))

    url_row = ttk.Frame(frame)
    url_entry = ttk.Entry(url_row, textvariable=url_var, state="readonly", font=("Consolas", 12))
    url_entry.pack(side="left", fill="x", expand=True)

    def copy_url():
        root.clipboard_clear()
        root.clipboard_append(url_var.get())
        info.set("Endereço copiado!")

    copy_btn = ttk.Button(url_row, text="Copiar", width=8, command=copy_url)
    copy_btn.pack(side="left", padx=(6, 0))

    url_hint = ttk.Label(frame, text="Digite este endereço no aplicativo:")
    ttk.Label(frame, textvariable=info, foreground="#555555", wraplength=390).pack(side="bottom", anchor="w")

    if MutagenFile is None:
        info.set("Aviso: pasta 'vendor' não encontrada; título, autor e duração não serão lidos.")

    def choose_folder():
        folder = filedialog.askdirectory(title="Escolha a pasta com as músicas")
        if not folder:
            return
        count = LIBRARY.set_root(folder)
        try:
            port = server.start()
        except OSError as e:
            messagebox.showerror("Erro", "Não consegui abrir o servidor:\n%s" % e)
            return
        status.set("Pasta: %s\n%d música(s) encontrada(s)." % (folder, count))
        url_var.set("http://%s:%d" % (lan_ip(), port))
        url_hint.pack(anchor="w")
        url_row.pack(fill="x", pady=(2, 0))
        choose_btn.configure(text="Trocar pasta")
        if MutagenFile is not None:
            info.set("Músicas novas aparecem ao atualizar a lista no app.")

    choose_btn.configure(command=choose_folder)

    def on_close():
        server.stop()
        root.destroy()

    root.protocol("WM_DELETE_WINDOW", on_close)
    root.mainloop()


if __name__ == "__main__":
    main()
