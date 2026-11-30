#!/usr/bin/env python3
"""A tiny WebDAV share for testing the NAS path of Music and Video on the emulator. Test use only.

    python tools/test-media/webdav_server.py [--port 8085] [--root test-media/out-nas]

Listens on 127.0.0.1 only: the Android emulator reaches it as http://10.0.2.2:<port>/.
Basic auth user "video", password "test1234". Supports OPTIONS, PROPFIND (depth 0/1), GET and
HEAD with Range, PUT, MOVE, DELETE and MKCOL: enough for browsing, streaming with seeking,
downloads and the tag editor writing back.

Add it in Files (Settings → Network and PC → Add a location): WebDAV, host 10.0.2.2,
port 8085, path /, user video, password test1234, no HTTPS.
"""
import argparse
import base64
import email.utils
import mimetypes
import os
import shutil
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from xml.sax.saxutils import escape

USER, PASSWORD = "video", "test1234"
ROOT: Path = Path(".")


class Dav(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        print(f"{self.command} {urllib.parse.unquote(self.path)} -> {args[1] if len(args) > 1 else ''}")

    def authed(self):
        want = "Basic " + base64.b64encode(f"{USER}:{PASSWORD}".encode()).decode()
        if self.headers.get("Authorization") == want:
            return True
        # Drain the body first: on a kept-alive connection it would be read as the next request.
        n = int(self.headers.get("Content-Length") or 0)
        if n:
            self.rfile.read(n)
        self.send_response(401)
        self.send_header("WWW-Authenticate", 'Basic realm="music-test"')
        self.send_header("Content-Length", "0")
        self.end_headers()
        return False

    def local(self, href=None):
        p = urllib.parse.unquote(urllib.parse.urlparse(href or self.path).path)
        full = (ROOT / p.lstrip("/")).resolve()
        if ROOT not in full.parents and full != ROOT:
            raise PermissionError(p)
        return full

    def empty(self, code, extra=None):
        self.send_response(code)
        for k, v in (extra or {}).items():
            self.send_header(k, v)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def do_OPTIONS(self):
        self.empty(200, {"DAV": "1,2", "Allow": "OPTIONS, PROPFIND, GET, HEAD, PUT, MOVE, DELETE, MKCOL"})

    def prop(self, path: Path):
        rel = "/" + path.relative_to(ROOT).as_posix() if path != ROOT else "/"
        href = urllib.parse.quote(rel + ("/" if path.is_dir() and not rel.endswith("/") else ""))
        st = path.stat()
        mod = email.utils.formatdate(st.st_mtime, usegmt=True)
        if path.is_dir():
            body = "<D:resourcetype><D:collection/></D:resourcetype>"
        else:
            ctype = mimetypes.guess_type(path.name)[0] or "application/octet-stream"
            body = f"<D:resourcetype/><D:getcontentlength>{st.st_size}</D:getcontentlength><D:getcontenttype>{ctype}</D:getcontenttype>"
        return (f"<D:response><D:href>{escape(href)}</D:href><D:propstat><D:prop>"
                f"<D:displayname>{escape(path.name)}</D:displayname>{body}<D:getlastmodified>{mod}</D:getlastmodified>"
                f"</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>")

    def do_PROPFIND(self):
        if not self.authed():
            return
        n = int(self.headers.get("Content-Length") or 0)
        if n:
            self.rfile.read(n)
        p = self.local()
        if not p.exists():
            return self.empty(404)
        items = [p]
        if p.is_dir() and self.headers.get("Depth", "1") != "0":
            items += sorted(p.iterdir(), key=lambda x: x.name.lower())
        xml = '<?xml version="1.0" encoding="utf-8"?><D:multistatus xmlns:D="DAV:">' + "".join(self.prop(i) for i in items) + "</D:multistatus>"
        data = xml.encode()
        self.send_response(207)
        self.send_header("Content-Type", 'application/xml; charset="utf-8"')
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_HEAD(self):
        self.do_GET(head=True)

    def do_GET(self, head=False):
        if not self.authed():
            return
        p = self.local()
        if not p.is_file():
            return self.empty(404)
        size = p.stat().st_size
        start, end, code = 0, size - 1, 200
        rng = self.headers.get("Range")
        if rng and rng.startswith("bytes="):
            a, _, b = rng[6:].split(",")[0].partition("-")
            if a:
                start = int(a)
                end = int(b) if b else size - 1
            else:
                start = max(0, size - int(b))
            end = min(end, size - 1)
            if start >= size:
                return self.empty(416, {"Content-Range": f"bytes */{size}"})
            code = 206
        self.send_response(code)
        self.send_header("Content-Type", mimetypes.guess_type(p.name)[0] or "application/octet-stream")
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Last-Modified", email.utils.formatdate(p.stat().st_mtime, usegmt=True))
        if code == 206:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.send_header("Content-Length", str(end - start + 1))
        self.end_headers()
        if head:
            return
        with open(p, "rb") as f:
            f.seek(start)
            left = end - start + 1
            try:
                while left > 0:
                    chunk = f.read(min(65536, left))
                    if not chunk:
                        break
                    self.wfile.write(chunk)
                    left -= len(chunk)
            except (ConnectionResetError, BrokenPipeError, ConnectionAbortedError):
                pass

    def do_PUT(self):
        if not self.authed():
            return
        p = self.local()
        p.parent.mkdir(parents=True, exist_ok=True)
        n = int(self.headers.get("Content-Length") or 0)
        existed = p.exists()
        with open(p, "wb") as f:
            while n > 0:
                chunk = self.rfile.read(min(65536, n))
                if not chunk:
                    break
                f.write(chunk)
                n -= len(chunk)
        self.empty(204 if existed else 201)

    def do_MKCOL(self):
        if not self.authed():
            return
        self.local().mkdir(parents=True, exist_ok=True)
        self.empty(201)

    def do_DELETE(self):
        if not self.authed():
            return
        p = self.local()
        if p.is_dir():
            shutil.rmtree(p)
        elif p.exists():
            p.unlink()
        else:
            return self.empty(404)
        self.empty(204)

    def do_MOVE(self):
        if not self.authed():
            return
        src = self.local()
        dst = self.local(self.headers.get("Destination", ""))
        if not src.exists():
            return self.empty(404)
        overwrite = self.headers.get("Overwrite", "T") != "F"
        if dst.exists() and not overwrite:
            return self.empty(412)
        existed = dst.exists()
        dst.parent.mkdir(parents=True, exist_ok=True)
        os.replace(src, dst)
        self.empty(204 if existed else 201)


def main():
    global ROOT
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=8085)
    ap.add_argument("--root", default=str(Path(__file__).resolve().parents[2] / "test-media" / "out-nas"))
    a = ap.parse_args()
    ROOT = Path(a.root).resolve()
    print(f"WebDAV on http://127.0.0.1:{a.port}/ (emulator: http://10.0.2.2:{a.port}/) serving {ROOT}")
    ThreadingHTTPServer(("127.0.0.1", a.port), Dav).serve_forever()


if __name__ == "__main__":
    main()
