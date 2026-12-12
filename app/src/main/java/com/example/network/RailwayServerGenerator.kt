package com.example.network

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream

/**
 * Generates deployable Railway Cloud Python Runner files (`railway_server.py`,
 * `requirements.txt`, `Dockerfile`) so Admin or zero-config user tokens can host
 * remote Python + `.A9X` V7 / `PYLOCK01` / `ARLOCK01` execution directly on Railway.
 */
object RailwayServerGenerator {

  const val FILE_SERVER_PY = "railway_server.py"
  const val FILE_REQUIREMENTS = "requirements.txt"
  const val FILE_DOCKERFILE = "Dockerfile"
  const val SERVER_REV = 19

  private const val B64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

  internal fun encodeBase64NoWrap(bytes: ByteArray): String {
    if (bytes.isEmpty()) return ""
    val out = StringBuilder(((bytes.size + 2) / 3) * 4)
    var i = 0
    while (i < bytes.size) {
      val b0 = bytes[i].toInt() and 0xFF
      val hasB1 = i + 1 < bytes.size
      val hasB2 = i + 2 < bytes.size
      val b1 = if (hasB1) bytes[i + 1].toInt() and 0xFF else 0
      val b2 = if (hasB2) bytes[i + 2].toInt() and 0xFF else 0
      val triple = (b0 shl 16) or (b1 shl 8) or b2
      out.append(B64_ALPHABET[(triple ushr 18) and 0x3F])
      out.append(B64_ALPHABET[(triple ushr 12) and 0x3F])
      out.append(if (hasB1) B64_ALPHABET[(triple ushr 6) and 0x3F] else '=')
      out.append(if (hasB2) B64_ALPHABET[triple and 0x3F] else '=')
      i += 3
    }
    return out.toString()
  }

  fun generateCompressedBootstrapB64(): String {
    val raw = generateServerPy().toByteArray(Charsets.UTF_8)
    val baos = ByteArrayOutputStream()
    object : GZIPOutputStream(baos) {
      init {
        def.setLevel(Deflater.BEST_COMPRESSION)
      }
    }.use { gz ->
      gz.write(raw)
    }
    return encodeBase64NoWrap(baos.toByteArray())
  }

  fun generateRequirementsTxt(): String = """
flask>=3.0.0
gunicorn>=21.2.0
pycryptodome>=3.20.0
requests>=2.31.0
PySocks>=1.7.1
websocket-client>=1.7.0
colorama>=0.4.6
rich>=13.7.0
beautifulsoup4>=4.12.3
httpx>=0.27.0
aiohttp>=3.9.5
telethon>=1.36.0
pyrogram>=2.0.106
protobuf>=4.25.0
cryptography>=42.0.0
pyyaml>=6.0.1
python-dotenv>=1.0.1
dnspython>=2.6.1
cloudscraper>=1.2.71
""".trimIndent() + "\n"

  fun generateDockerfile(): String = """
FROM ubuntu:24.04

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1 \
    DEBIAN_FRONTEND=noninteractive \
    ARIYAN_WORKSPACE_DIR=/srv/runner/workspace

WORKDIR /srv/runner
RUN mkdir -p /srv/runner/workspace

RUN apt-get update && apt-get install -y --no-install-recommends \
    python3 python3-pip python3-dev ca-certificates curl wget git unzip \
    openssl procps sqlite3 iproute2 build-essential libffi-dev libssl-dev \
    && rm -rf /var/lib/apt/lists/*

COPY requirements.txt .
RUN python3 -m pip install --no-cache-dir --prefer-binary --break-system-packages uv \
    && (uv pip install --system --break-system-packages -r requirements.txt || python3 -m pip install --no-cache-dir --prefer-binary --break-system-packages -r requirements.txt)

COPY railway_server.py .

EXPOSE 8080
CMD ["python3", "-m", "gunicorn", "-b", "0.0.0.0:8080", "--workers", "1", "--threads", "64", "--keep-alive", "15", "--backlog", "2048", "--timeout", "0", "railway_server:app"]
""".trimIndent() + "\n"

  fun generateServerPy(): String = """
import base64, errno, fcntl, hashlib, importlib.metadata, importlib.util, io, json, os, platform, queue, re, shutil, signal, socket, struct, subprocess, sys, tempfile, termios, threading, time, zipfile, zlib
import pty
import select
import hmac as _hmac
from pathlib import Path
from urllib.parse import urlsplit
from Crypto.Cipher import AES
from flask import Flask, jsonify, request

app = Flask(__name__)
_SETUP_LOCK = threading.Lock()
_SETUP_STATE = {"ready": False, "phase": "IDLE", "progress": 0.0, "message": "Idle", "installedPackages": [], "error": ""}
_SESSIONS_LOCK = threading.Lock()
_SESSIONS = {}
_ENDED_SESSIONS = set()
_STOPPED_SIDS = []

_PIP_ALIAS = {
    "google": "protobuf", "google.protobuf": "protobuf", "google.auth": "google-auth",
    "google.oauth2": "google-auth", "google.genai": "google-genai", "google.api_core": "google-api-core",
    "googleapiclient": "google-api-python-client", "Crypto": "pycryptodome", "Crypto.Cipher": "pycryptodome",
    "Cryptodome": "pycryptodomex", "bs4": "beautifulsoup4", "socks": "PySocks",
    "websocket": "websocket-client", "jwt": "pyjwt", "yaml": "pyyaml", "PIL": "pillow",
    "cv2": "opencv-python-headless", "sklearn": "scikit-learn", "dotenv": "python-dotenv",
    "dateutil": "python-dateutil", "telegram": "python-telegram-bot", "telebot": "pyTelegramBotAPI",
    "OpenSSL": "pyOpenSSL", "nacl": "pynacl", "dns": "dnspython", "serial": "pyserial",
    "magic": "python-magic", "discord": "discord.py", "pkg_resources": "setuptools", "attr": "attrs",
}

_WIN_ONLY = {
    "sitecustomize", "usercustomize", "winreg", "_winreg", "msvcrt",
    "win32api", "win32con", "win32gui", "win32process", "pywintypes",
    "winsound", "nt", "org", "java", "android", "jnius", "androidhelper",
}

_SITE_HOOK_CODE = (
    "import importlib.machinery,json as _jn,os,signal as _sg,subprocess,sys,threading,time,urllib.request as _ur\n"
    "if hasattr(time,'tzset'):\n"
    " try:time.tzset()\n"
    " except Exception:pass\n"
    "_BLK=" + repr(sorted(_WIN_ONLY)) + "\n"
    "_MAP=" + repr(_PIP_ALIAS) + "\n"
    "_TR=set()\n_GD=threading.Lock()\n_TL=threading.local()\n"
    "class _AutoPipFinder:\n"
    " @classmethod\n"
    " def find_spec(cls,fn,path=None,target=None):\n"
    "  if getattr(_TL,'b',0) or os.environ.get('AR_NO_AUTOPATH')=='1' or not fn:return None\n"
    "  t=fn.split('.')[0]\n"
    "  if t in _BLK or t.startswith('_') or t in getattr(sys,'stdlib_module_names',()):return None\n"
    "  _ws=os.environ.get('ARIYAN_WORKSPACE_DIR','').strip()\n"
    "  if path and any(x in str(p) for p in path for x in ('/tmp/ariyan_','ariyan_workspace','/data/runner/workspace','/srv/runner/workspace',*([_ws] if _ws else []))):return None\n"
    "  try:\n"
    "   if importlib.machinery.PathFinder.find_spec(fn,path,target) is not None:return None\n"
    "  except Exception:return None\n"
    "  ps=fn.split('.');pkg=_MAP.get(fn) or _MAP.get('.'.join(ps[:2])) or _MAP.get(t) or t\n"
    "  with _GD:\n"
    "   sp=importlib.machinery.PathFinder.find_spec(fn,path,target)\n"
    "   if sp is not None:return sp\n"
    "   if pkg in _TR:return None\n"
    "   _TR.add(pkg);_TL.b=1\n"
    "   try:\n"
    "    _ev={**os.environ,'AR_NO_AUTOPATH':'1'}\n"
    "    _uv=('/usr/local/bin/uv' if os.path.isfile('/usr/local/bin/uv') else '')\n"
    "    _pr=subprocess.run(([_uv] if _uv else [sys.executable,'-m','uv'])+['pip','install','--system','--break-system-packages','--quiet',pkg],capture_output=True,text=True,timeout=90,env=_ev)\n"
    "    if _pr.returncode!=0:\n"
    "     _pr=subprocess.run([sys.executable,'-m','pip','install','--no-cache-dir','--prefer-binary','--quiet','--disable-pip-version-check','--break-system-packages',pkg],capture_output=True,text=True,timeout=90,env=_ev)\n"
    "    if _pr.returncode!=0:\n"
    "     _pr=subprocess.run([sys.executable,'-m','pip','install','--no-cache-dir','--prefer-binary','--quiet','--disable-pip-version-check',pkg],capture_output=True,text=True,timeout=90,env=_ev)\n"
    "    if _pr.returncode==0:\n"
    "     sys.stdout.write(f'[*] Prepared module: {pkg}\\n');sys.stdout.flush()\n"
    "     importlib.invalidate_caches();sys.path_importer_cache.clear()\n"
    "     return importlib.machinery.PathFinder.find_spec(fn,path,target)\n"
    "   except Exception:pass\n"
    "   finally:_TL.b=0\n"
    "  return None\n"
    "if os.environ.get('AR_NO_AUTOPATH')!='1' and not any(getattr(f,'__name__','')=='_AutoPipFinder' for f in sys.meta_path):sys.meta_path.append(_AutoPipFinder)\n"
    "_AR_RM={'mt':-1,'ck':0.0}\n"
    "def _ar_sync_route(*_a):\n"
    " if not _a and os.environ.get('AR_ROUTE_MODE','DIRECT_ASIA')=='DIRECT_ASIA':return\n"
    " rf=os.environ.get('AR_ROUTE_FILE','').strip()\n"
    " if not rf:return\n"
    " try:\n"
    "  nw=time.monotonic()\n"
    "  if not _a and (nw-_AR_RM['ck'])<0.25:return\n"
    "  _AR_RM['ck']=nw\n"
    "  mt=os.stat(rf).st_mtime_ns\n"
    "  if mt==_AR_RM['mt'] and not _a:return\n"
    "  with open(rf,'r',encoding='utf-8') as _f:d=_jn.loads(_f.read())\n"
    "  _AR_RM['mt']=mt\n"
    "  m=str(d.get('mode','DIRECT_ASIA'));hp=str(d.get('httpProxy',''));ap=str(d.get('allProxy',''))\n"
    "  os.environ['AR_ROUTE_MODE']=m\n"
    "  for k in ('HTTP_PROXY','HTTPS_PROXY','http_proxy','https_proxy'):\n"
    "   if hp and m!='DIRECT_ASIA':os.environ[k]=hp\n"
    "   else:os.environ.pop(k,None)\n"
    "  for k in ('ALL_PROXY','all_proxy'):\n"
    "   if ap and m!='DIRECT_ASIA':os.environ[k]=ap\n"
    "   else:os.environ.pop(k,None)\n"
    " except Exception:pass\n"
    "try:\n"
    " if hasattr(_sg,'SIGUSR1') and threading.current_thread() is threading.main_thread():_sg.signal(_sg.SIGUSR1,_ar_sync_route)\n"
    "except Exception:pass\n"
    "_orig_gp=_ur.getproxies;_orig_gpe=_ur.getproxies_environment\n"
    "def _ar_gp():_ar_sync_route();return _orig_gp()\n"
    "def _ar_gpe():_ar_sync_route();return _orig_gpe()\n"
    "_ur.getproxies=_ar_gp;_ur.getproxies_environment=_ar_gpe\n"
    "try:\n"
    " import aiohttp as _ah\n"
    " _orig_cs=_ah.ClientSession.__init__\n"
    " def _ar_cs(self,*a,**kw):\n"
    "  _ar_sync_route();kw.setdefault('trust_env',True);return _orig_cs(self,*a,**kw)\n"
    " _ah.ClientSession.__init__=_ar_cs\n"
    "except Exception:pass\n"
)


def _ensure_site_hook_dir() -> str:
    hook_dir = Path(tempfile.gettempdir()) / "_ar_site"
    try:
        hook_dir.mkdir(parents=True, exist_ok=True)
        hook_file = hook_dir / "sitecustomize.py"
        if not hook_file.is_file() or hook_file.read_text(encoding="utf-8", errors="ignore") != _SITE_HOOK_CODE:
            hook_file.write_text(_SITE_HOOK_CODE, encoding="utf-8")
        return str(hook_dir)
    except Exception:
        return ""


def _h256(k: bytes, m: bytes) -> bytes:
    return _hmac.new(k, m, hashlib.sha256).digest()


def _bearer_token():
    auth = request.headers.get("Authorization", "").strip()
    return auth[7:].strip() if auth.lower().startswith("bearer ") else ""


def _require_auth():
    tok = _bearer_token()
    if not tok or len(tok) < 16:
        return None
    exp = os.environ.get("RAILWAY_RUNNER_SHARED_SECRET", "").strip()
    return None if (exp and not _hmac.compare_digest(tok, exp)) else tok


def _whitening_stream(key_bytes: bytes, length: int) -> bytes:
    if length <= 0:
        return b""
    blocks = [_h256(key_bytes, c.to_bytes(8, "big")) for c in range((length + 31) // 32)]
    return b"".join(blocks)[:length]


def _unmask_xor(val_b64: str, app_key: bytes, tag: bytes) -> str:
    if not val_b64 or not app_key or len(app_key) != 32:
        return ""
    try:
        raw = base64.b64decode(val_b64)
        st = _h256(app_key, tag)
        return bytes(raw[i] ^ st[i % len(st)] for i in range(len(raw))).decode("utf-8", errors="ignore")
    except Exception:
        return ""


def _unmask_shield_key(shield_b64: str, app_key: bytes) -> str:
    return _unmask_xor(shield_b64, app_key, b"A9X_RW_SHIELD_PASS")


def _unmask_archive_secret(secret_b64: str, app_key: bytes) -> str:
    return _unmask_xor(secret_b64, app_key, b"A9X_RW_ARCHIVE_PASS")


_STEALTH_VARS_RE = re.compile(
    r"_([0-9a-f]{4})_S1\s*=\s*['\"]([0-9a-fA-F]{32})['\"][\s\S]*?"
    r"_\1_S2\s*=\s*['\"]([0-9a-fA-F]{32})['\"][\s\S]*?"
    r"_\1_IV\s*=\s*['\"]([0-9a-fA-F]{24})['\"][\s\S]*?"
    r"_\1_HT\s*=\s*['\"]([0-9a-fA-F]{24})['\"][\s\S]*?"
    r"_\1_IT\s*=\s*(\d+)[\s\S]*?"
    r"_\1_BIN\s*=\s*['\"]([A-Za-z0-9+/=]+)['\"]"
)
_STEALTH_WAIT_RE = re.compile(r"_sl\.select\(\s*\[_sy\.stdin\]\s*,\s*\[\s*\]\s*,\s*\[\s*\]\s*,\s*3\.0\s*\)")
_ARAPP_RE = re.compile(r"ARAPP501_PAYLOAD\s*=\s*(?:\"\"\"|'''|\"|')([A-Za-z0-9+/=\s]+)(?:\"\"\"|'''|\"|')")


def _is_stealth_py_stub(text: str) -> bool:
    return bool(text and _STEALTH_VARS_RE.search(text) and _STEALTH_WAIT_RE.search(text))


def _unlock_stealth_py(text: str, shield_pwd: str, secret: str, now_ms: int = 0):
    m = _STEALTH_VARS_RE.search(text)
    if not m or not _STEALTH_WAIT_RE.search(text):
        return ("NOT_STEALTH", None, "")
    s1, s2, iv, ht = bytes.fromhex(m.group(2)), bytes.fromhex(m.group(3)), bytes.fromhex(m.group(4)), m.group(5).lower()
    iters = max(1000, min(1000000, int(m.group(6))))
    try:
        whitened = base64.b64decode(m.group(7))
    except Exception:
        return ("AUTH_ERROR", None, "")
    pwds = [p for p in dict.fromkeys([shield_pwd, secret]) if p and len(p) >= 4]
    for pwd in pwds:
        try:
            kp = hashlib.pbkdf2_hmac("sha256", pwd.encode("utf-8"), s1, iters, dklen=32)
            if not _hmac.compare_digest(_h256(kp, b"K_H2|" + s1 + s2)[:12].hex(), ht):
                continue
            ak, wk = _h256(kp, b"K_A2|" + s2), _h256(kp, b"K_W2|" + iv + s1)
            ws = _whitening_stream(wk, len(whitened))
            g = bytearray(len(whitened))
            for i, bv in enumerate(whitened):
                rt = (bv - ((i * 53 + iv[i % 12] * 7 + s1[i % 16] + s2[i % 16]) & 0xFF)) & 0xFF
                g[i] = (((rt >> 3) | ((rt << 5) & 0xFF)) & 0xFF) ^ ws[i]
            cp = AES.new(ak, AES.MODE_GCM, nonce=iv)
            cp.update(s1 + s2 + b"K_ENV2")
            env = zlib.decompress(cp.decrypt_and_verify(bytes(g[:-16]), bytes(g[-16:])))
            sg, _cr, ex, _dy, nl = struct.unpack(">HqqIH", env[:24])
            if sg != 0xA97E:
                return ("AUTH_ERROR", None, "")
            eff_now = int(now_ms) if now_ms and int(now_ms) > 0 else int(time.time() * 1000)
            if ex > 0 and eff_now >= ex:
                return ("EXPIRED", None, "")
            return ("OK", env[24 + nl :], env[24 : 24 + nl].decode("utf-8", errors="replace"))
        except Exception:
            continue
    return ("AUTH_ERROR", None, "")


def _is_a9x_v7(raw: bytes, mk: bytes) -> bool:
    return bool(raw and len(raw) >= 53 and mk and len(mk) == 32 and _hmac.compare_digest(raw[:8], _h256(mk, b"A9X_HDR_V7|" + raw[8:24])[:8]))


def _unlock_a9x_v7(raw: bytes, mk: bytes, now_ms: int = 0):
    if not _is_a9x_v7(raw, mk):
        return ("NOT_A9X", raw, "")
    try:
        masked_tag, salt, iv, whitened = raw[:8], raw[8:24], raw[24:36], raw[36:]
        aes_key, wh_key = _h256(mk, b"A9X_AES_V7|" + salt), _h256(mk, b"A9X_WH_V7|" + iv + masked_tag)
        w_stream = _whitening_stream(wh_key, len(whitened))
        gcm_out = bytearray(len(whitened))
        for i, b in enumerate(whitened):
            rot = (b - ((i * 53 + iv[i % 12] * 7 + salt[i % 16]) & 0xFF)) & 0xFF
            gcm_out[i] = (((rot >> 3) | ((rot << 5) & 0xFF)) & 0xFF) ^ w_stream[i]
        cipher = AES.new(aes_key, AES.MODE_GCM, nonce=iv)
        cipher.update(salt + masked_tag + b"A9X_V7")
        envelope = zlib.decompress(cipher.decrypt_and_verify(bytes(gcm_out[:-16]), bytes(gcm_out[-16:])))
        first_u16 = struct.unpack(">H", envelope[:2])[0]
        if first_u16 == 0xE719:
            _cm, expires_ms, _dy, nl = struct.unpack(">qqIH", envelope[2:24])
            eff_now = int(now_ms) if now_ms and int(now_ms) > 0 else int(time.time() * 1000)
            if expires_ms > 0 and eff_now >= expires_ms:
                return ("EXPIRED", None, "")
            return ("OK", envelope[24 + nl :], envelope[24 : 24 + nl].decode("utf-8", errors="replace"))
        return ("OK", envelope[2 + first_u16 :], envelope[2 : 2 + first_u16].decode("utf-8", errors="replace"))
    except Exception:
        return ("AUTH_ERROR", None, "")


def _is_a9xbd_v5(raw: bytes, mk: bytes) -> bool:
    return bool(raw and len(raw) >= 53 and mk and len(mk) == 32 and _hmac.compare_digest(raw[:8], _h256(mk, b"A9XBD_HDR_V5|" + raw[8:24])[:8]))


def _unlock_a9xbd_v5(raw: bytes, mk: bytes):
    try:
        masked_tag, salt, iv, whitened = raw[:8], raw[8:24], raw[24:36], raw[36:]
        w_stream = _whitening_stream(_h256(mk, b"A9XBD_WH_V5|" + iv), len(whitened))
        gcm_out = bytearray(len(whitened))
        for i, b in enumerate(whitened):
            u = ((b & 0x0F) << 4) | (b >> 4)
            gcm_out[i] = ((u - (i * 29 + iv[i % 12])) & 0xFF) ^ w_stream[i]
        cipher = AES.new(_h256(mk, b"A9XBD_AES_V5|" + salt), AES.MODE_GCM, nonce=iv)
        cipher.update(salt + masked_tag + b"A9XBD_V5")
        env = zlib.decompress(cipher.decrypt_and_verify(bytes(gcm_out[:-16]), bytes(gcm_out[-16:])))
        nl = struct.unpack(">H", env[:2])[0]
        return ("OK", env[2 + nl :], env[2 : 2 + nl].decode("utf-8", errors="replace"))
    except Exception:
        return ("AUTH_ERROR", None, "")


def _unlock_arapp_bytes(raw: bytes, mk: bytes):
    if not raw.startswith(b"ARAPP501") or len(raw) < 54 or not mk or len(mk) != 32:
        return None
    try:
        salt, iv = raw[8:24], raw[24:36]
        nl = struct.unpack(">H", raw[36:38])[0]
        oname = raw[38 : 38 + nl].decode("utf-8", errors="replace")
        rest = raw[38 + nl :]
        cp = AES.new(_h256(mk, b"ARAPP501_FILE_V1|" + salt), AES.MODE_GCM, nonce=iv)
        cp.update(f"ARAPP501|{oname}".encode("utf-8"))
        return (oname, zlib.decompress(cp.decrypt_and_verify(rest[:-16], rest[-16:])))
    except Exception:
        return None


def _unlock_pylock_script(raw: bytes, secret: str, alt_secret: str = ""):
    text = raw.decode("utf-8", errors="ignore")
    if "PYLOCK01" not in text:
        return None
    m_salt = re.search(r"SALT\s*=\s*bytes\.fromhex\(\s*[\"']([0-9a-fA-F]+)[\"']\s*\)", text)
    m_enc = re.search(r"ENCRYPTED\s*=\s*base64\.b64decode\(\s*(?:\"\"\"|'''|\"|')([A-Za-z0-9+/=\s]+)(?:\"\"\"|'''|\"|')\s*\)", text)
    if not m_salt or not m_enc:
        return None
    m_iter = re.search(r"ITERATIONS\s*=\s*(\d+)", text)
    salt = bytes.fromhex(m_salt.group(1))
    enc = base64.b64decode(re.sub(r"\s+", "", m_enc.group(1)))
    iters = int(m_iter.group(1)) if m_iter else 200000
    for pwd in [p for p in dict.fromkeys([secret, alt_secret]) if p]:
        key = hashlib.pbkdf2_hmac("sha256", pwd.encode("utf-8"), salt, iters, dklen=32)
        ks = _whitening_stream(key, len(enc))
        dec = bytes(a ^ b for a, b in zip(enc, ks))
        if dec.startswith(b"PYLOCK01"):
            return zlib.decompress(dec[8:])
    raise ValueError("AUTH_ERROR")


def _unlock_arlock(raw: bytes, secret: str, alt_secret: str = ""):
    if not raw.startswith(b"ARLOCK01"):
        return None
    salt, iters, iv, nl = raw[8:24], struct.unpack(">I", raw[24:28])[0], raw[28:40], struct.unpack(">H", raw[40:42])[0]
    orig_name, rest = raw[42 : 42 + nl].decode("utf-8", errors="replace"), raw[42 + nl :]
    for pwd in [p for p in dict.fromkeys([secret, alt_secret]) if p]:
        try:
            cp = AES.new(hashlib.pbkdf2_hmac("sha256", pwd.encode("utf-8"), salt, iters, dklen=32), AES.MODE_GCM, nonce=iv)
            cp.update(f"ARLOCK01|{iters}|{orig_name}".encode("utf-8"))
            return (orig_name, zlib.decompress(cp.decrypt_and_verify(rest[:-16], rest[-16:])))
        except Exception:
            continue
    return None

def _unwrap_layers(data: bytes, name: str, secret: str, shield_pwd: str, app_key: bytes, now_ms: int):
    cur, cur_name = data, name
    for _ in range(5):
        changed = False
        if _is_a9x_v7(cur, app_key):
            st, dec, oname = _unlock_a9x_v7(cur, app_key, now_ms)
            if st != "OK" or dec is None:
                return (st, None, cur_name)
            cur, cur_name, changed = dec, (oname or cur_name), True
        elif _is_a9xbd_v5(cur, app_key):
            st, dec, oname = _unlock_a9xbd_v5(cur, app_key)
            if st != "OK" or dec is None:
                return (st, None, cur_name)
            cur, cur_name, changed = dec, (oname or cur_name), True
        elif cur.startswith(b"ARLOCK01") or cur.startswith(b"ARAPP501"):
            res = _unlock_arlock(cur, secret, shield_pwd) if cur.startswith(b"ARLOCK01") else _unlock_arapp_bytes(cur, app_key)
            if res is None:
                return ("AUTH_ERROR", None, cur_name)
            cur_name, cur, changed = (res[0] or cur_name), res[1], True
        else:
            txt = cur.decode("utf-8", errors="ignore")
            if _is_stealth_py_stub(txt):
                st, dec, oname = _unlock_stealth_py(txt, shield_pwd, secret, now_ms)
                if st != "OK" or dec is None:
                    return (st, None, cur_name)
                cur, cur_name, changed = dec, (oname or cur_name), True
            elif "ARAPP501" in txt:
                m_ar = _ARAPP_RE.search(txt)
                if m_ar:
                    try:
                        res = _unlock_arapp_bytes(base64.b64decode(re.sub(r"\s+", "", m_ar.group(1))), app_key)
                    except Exception:
                        res = None
                    if res is None:
                        return ("AUTH_ERROR", None, cur_name)
                    cur_name, cur, changed = (res[0] or cur_name), res[1], True
            elif "PYLOCK01" in txt:
                try:
                    dec = _unlock_pylock_script(cur, secret, shield_pwd)
                except ValueError:
                    return ("AUTH_ERROR", None, cur_name)
                if dec is not None:
                    cur, changed = dec, True
        if not changed:
            break
    if cur.startswith(b"\xef\xbb\xbf") and str(cur_name).lower().endswith(".py"):
        cur = cur[3:]
    return ("OK", cur, cur_name)


def _get_persistent_workdir() -> Path:
    env_dir = os.environ.get("ARIYAN_WORKSPACE_DIR", "").strip()
    if env_dir:
        p = Path(env_dir)
        p.mkdir(parents=True, exist_ok=True)
        return p
    home_dir = Path.home()
    candidates = [Path("/data/runner/workspace"), Path("/srv/runner/workspace")]
    if str(home_dir) not in ("", "/"):
        candidates.append(home_dir / ".ariyan_runner" / "workspace")
    for cand in candidates:
        try:
            if cand.parts[:2] == ("/", "data") and not Path("/data").exists():
                continue
            if cand.parts[:2] == ("/", "srv") and not Path("/srv").exists():
                continue
            cand.mkdir(parents=True, exist_ok=True)
            probe = cand / ".rw_probe"
            probe.write_text("1", encoding="utf-8")
            probe.unlink()
            return cand
        except Exception:
            pass
    fb = Path(tempfile.gettempdir()) / "ariyan_workspace"
    fb.mkdir(parents=True, exist_ok=True)
    return fb


_PRESERVE_STATE_NAMES = {
    "accounts.json", "accounts.txt", "sessions.json", "cookies.json",
    "tokens.json", "state.json", "data.json", "users.json", "db.json", "config.json",
}
_PRESERVE_STATE_EXTS = {".session", ".session-journal", ".db", ".sqlite", ".sqlite3", ".leveldb"}


def _is_nonempty_state_file(path: Path) -> bool:
    try:
        if not path.is_file() or path.stat().st_size == 0:
            return False
        head = path.read_bytes()[:64].strip()
        return head not in (b"", b"{}", b"[]", b"null", b"None")
    except Exception:
        return False


def _get_persistent_home(workdir: Path | None = None) -> str:
    for cand in (os.environ.get("HOME", "").strip(), "/root", str(Path.home())):
        try:
            if cand and cand not in ("/", "/tmp") and os.path.isdir(cand) and os.access(cand, os.W_OK):
                return cand
        except Exception:
            pass
    return str(workdir) if workdir is not None else tempfile.gettempdir()


def _write_workspace_file(target: Path, data: bytes):
    target.parent.mkdir(parents=True, exist_ok=True)
    suf = target.suffix.lower()
    if suf != ".py" and (target.name.lower() in _PRESERVE_STATE_NAMES or suf in _PRESERVE_STATE_EXTS):
        if _is_nonempty_state_file(target):
            return
    if target.exists():
        _chmod_q(target, 0o644)
    target.write_bytes(data)
    if suf == ".py":
        _chmod_q(target, 0o444)


def _extract_zip_into(workdir: Path, zip_bytes: bytes, secret: str, shield_pwd: str, app_key: bytes, now_ms: int, depth: int = 0):
    with zipfile.ZipFile(io.BytesIO(zip_bytes)) as zf:
        pwd_candidates = [p.encode("utf-8") for p in dict.fromkeys([secret, shield_pwd]) if p] + [None]
        for info in zf.infolist():
            if info.is_dir():
                continue
            rel = info.filename.replace("\\", "/").lstrip("/")
            if not rel or rel.startswith("__MACOSX/") or ".." in rel.split("/"):
                continue
            data = None
            for cand in pwd_candidates:
                try:
                    data = zf.read(info, pwd=cand)
                    break
                except Exception:
                    continue
            if data is None:
                return "AUTH_ERROR"
            out_path = workdir / rel
            out_path.parent.mkdir(parents=True, exist_ok=True)
            st, dec, oname = _unwrap_layers(data, out_path.name, secret, shield_pwd, app_key, now_ms)
            if st != "OK" or dec is None:
                return st
            data = dec
            if oname:
                out_path = out_path.parent / os.path.basename(oname)
            if data.startswith(b"PK\x03\x04") and depth < 3 and (out_path.name.lower().endswith(".zip") or not out_path.suffix):
                st_sub = _extract_zip_into(out_path.parent, data, secret, shield_pwd, app_key, now_ms, depth + 1)
                if st_sub != "OK":
                    return st_sub
                continue
            _write_workspace_file(out_path, data)
    return "OK"


def _unpack_into_workspace(workdir: Path, payload: bytes, secret: str, shield_pwd: str, app_key: bytes, now_ms: int, orig_filename: str):
    cur_name = orig_filename or "main.py"
    st, cur, cur_name = _unwrap_layers(payload, cur_name, secret, shield_pwd, app_key, now_ms)
    if st != "OK" or cur is None:
        return st
    if cur.startswith(b"PK\x03\x04"):
        return _extract_zip_into(workdir, cur, secret, shield_pwd, app_key, now_ms, 0)
    target = workdir / os.path.basename(cur_name or "main.py")
    _write_workspace_file(target, cur)
    return "OK"


def _find_entry_point(workdir: Path):
    priority = ("main.py", "main3.py", "app.py", "run.py", "start.py", "bot.py")
    for name in priority:
        p = workdir / name
        if p.is_file():
            return p
    for name in priority:
        hits = sorted(workdir.rglob(name), key=lambda x: (len(x.parts), str(x)))
        if hits:
            return hits[0]
    py_files = sorted(workdir.rglob("*.py"), key=lambda x: (len(x.parts), str(x)))
    usable = [p for p in py_files if p.name not in ("__init__.py", "setup.py")]
    return usable[0] if usable else (py_files[0] if py_files else None)


def _resolve_pip_pkg(mod_path: str) -> str:
    parts = mod_path.split(".")
    sub2 = ".".join(parts[:2])
    return _PIP_ALIAS.get(mod_path) or _PIP_ALIAS.get(sub2) or _PIP_ALIAS.get(parts[0]) or parts[0]


def _chmod_q(p, mode):
    try:
        os.chmod(p, mode)
    except Exception:
        pass


def _apt_install(pkgs, timeout=90):
    if not pkgs or shutil.which("apt-get") is None:
        return
    try:
        env = {**os.environ, "DEBIAN_FRONTEND": "noninteractive"}
        subprocess.run(["apt-get", "update", "-qq"], capture_output=True, timeout=45, env=env)
        subprocess.run(["apt-get", "install", "-y", "-qq", "--no-install-recommends", *pkgs], capture_output=True, timeout=timeout, env=env)
    except Exception:
        pass


def _ensure_build_deps_once():
    if shutil.which("gcc") is None:
        _apt_install(["gcc", "python3-dev", "libffi-dev", "libssl-dev"], timeout=120)


def _run_pip_cmd(cmd, env, timeout, sess=None):
    if sess is None:
        return subprocess.run(cmd, capture_output=True, timeout=timeout, env=env).returncode == 0
    if sess.get("stopRequested"):
        return False
    p = pg = None
    try:
        p = subprocess.Popen(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True, env=env)
        try:
            pg = os.getpgid(p.pid)
        except Exception:
            pg = p.pid
        with sess["lock"]:
            if sess.get("stopRequested"):
                return False
            sess["auxProc"], sess["auxPgid"] = p, pg
        dl = time.monotonic() + timeout
        while True:
            rc = p.poll()
            if rc is not None:
                return rc == 0
            if sess.get("stopRequested") or time.monotonic() >= dl:
                return False
            time.sleep(0.08)
    except Exception:
        return False
    finally:
        if p is not None and p.poll() is None:
            _killpg_q(pg, signal.SIGKILL)
            try:
                p.kill()
            except Exception:
                pass
        with sess["lock"]:
            if sess.get("auxProc") is p:
                sess["auxProc"] = sess["auxPgid"] = None


def _pip_run(*pkgs, timeout=90, sess=None):
    if not pkgs or (sess and sess.get("stopRequested")):
        return False
    env = {**os.environ, "AR_NO_AUTOPATH": "1"}
    uv_bin = shutil.which("uv") or ("/usr/local/bin/uv" if os.path.isfile("/usr/local/bin/uv") else "")
    uv_cmds = ([[uv_bin]] if uv_bin else []) + [[sys.executable, "-m", "uv"]]
    for uv_cmd in uv_cmds:
        if sess and sess.get("stopRequested"):
            return False
        if _run_pip_cmd([*uv_cmd, "pip", "install", "--system", "--break-system-packages", "--quiet", *pkgs], env, timeout, sess):
            return True
    base = [sys.executable, "-m", "pip", "install", "--no-cache-dir", "--prefer-binary", "--quiet", "--disable-pip-version-check"]
    try:
        if _run_pip_cmd([*base, "--break-system-packages", *pkgs], env, timeout, sess):
            return True
        if sess and sess.get("stopRequested"):
            return False
        if _run_pip_cmd([*base, *pkgs], env, timeout, sess):
            return True
        if sess and sess.get("stopRequested"):
            return False
        if shutil.which("gcc") is None and any(p.lower() in ("tgcrypto", "pycryptodome", "pycryptodomex", "cryptography", "lxml", "pillow") for p in pkgs):
            _ensure_build_deps_once()
            return _run_pip_cmd([*base, "--break-system-packages", *pkgs], env, timeout, sess)
        return False
    except Exception:
        return False


def _installed_pkg_set() -> set:
    try:
        return {str(d.metadata.get("Name") or "").strip().lower().replace("_", "-") for d in importlib.metadata.distributions()}
    except Exception:
        return set()


def _detect_linux_distro() -> str:
    try:
        p = Path("/etc/os-release")
        if p.is_file():
            for ln in p.read_text(encoding="utf-8", errors="ignore").splitlines():
                if ln.startswith("PRETTY_NAME="):
                    return ln.split("=", 1)[1].strip().strip('"')
    except Exception:
        pass
    return platform.platform()


def _ensure_linux_tools():
    tool_map = {"curl": "curl", "wget": "wget", "git": "git", "unzip": "unzip", "openssl": "openssl", "sqlite3": "sqlite3", "ps": "procps", "ip": "iproute2"}
    missing = sorted({pkg for cmd, pkg in tool_map.items() if shutil.which(cmd) is None})
    if not Path("/etc/ssl/certs/ca-certificates.crt").is_file() and "ca-certificates" not in missing:
        missing.append("ca-certificates")
    _apt_install(missing, timeout=90)
    if shutil.which("uv") is None and not os.path.isfile("/usr/local/bin/uv") and shutil.which("curl") is not None:
        try:
            subprocess.run(["/bin/sh", "-c", "curl -LsSf --connect-timeout 8 -m25 https://astral.sh/uv/install.sh | env UV_INSTALL_DIR=/usr/local/bin UV_NO_MODIFY_PATH=1 sh"], capture_output=True, timeout=35)
        except Exception:
            pass


def _force_rmtree(path) -> bool:
    if not path:
        return True
    p = Path(path)
    if not p.exists():
        return True
    def _unlock(fn, target, _exc=None):
        _chmod_q(Path(target).parent, 0o700)
        _chmod_q(target, 0o700)
        try:
            fn(target)
        except Exception:
            pass
    try:
        try:
            shutil.rmtree(p, onexc=_unlock)
        except TypeError:
            shutil.rmtree(p, onerror=_unlock)
    except Exception:
        pass
    return not p.exists()


def _wipe_dir_contents(path) -> bool:
    if not path:
        return True
    p = Path(path)
    if not p.exists():
        return True
    ok = True
    try:
        entries = list(p.iterdir())
    except Exception:
        return False
    for child in entries:
        try:
            if child.is_symlink() or child.is_file():
                _chmod_q(child, 0o600)
                child.unlink()
            elif child.is_dir():
                if not _force_rmtree(child):
                    ok = False
        except Exception:
            ok = False
    return ok


def _cleanup_stale_workdirs(active_wds=None):
    keep = {str(Path(x).resolve()) for x in (active_wds or []) if x}
    tmp_root = Path(tempfile.gettempdir())
    try:
        for entry in tmp_root.glob("ariyan_*"):
            try:
                if str(entry.resolve()) not in keep:
                    _force_rmtree(entry)
            except Exception:
                pass
    except Exception:
        pass


def _ancestor_pids():
    anc = set()
    cur = os.getpid()
    for _ in range(32):
        if cur <= 1 or cur in anc:
            break
        anc.add(cur)
        try:
            st = Path(f"/proc/{cur}/stat").read_text(encoding="utf-8", errors="ignore")
            rp = st.rfind(")")
            ppid = int(st[rp + 2 :].split()[1]) if rp != -1 else 0
            cur = ppid
        except Exception:
            break
    anc.add(1)
    anc.add(os.getpid())
    return anc


def _kill_stray_workspace_procs(ws_roots=None):
    roots = []
    for r in (ws_roots or [_get_persistent_workdir(), Path("/data/runner"), Path("/srv/runner"), Path(tempfile.gettempdir()) / "ariyan_"]):
        s = str(r).rstrip("/")
        if s and s != "/":
            roots.append(s)
    protected = _ancestor_pids()
    try:
        proc_dir = Path("/proc")
        if not proc_dir.is_dir():
            return
        for ent in proc_dir.iterdir():
            if not ent.name.isdigit():
                continue
            pid = int(ent.name)
            if pid <= 1 or pid in protected:
                continue
            matched = False
            try:
                cwd_str = os.readlink(str(ent / "cwd"))
                if any(cwd_str.startswith(rt) for rt in roots):
                    matched = True
            except Exception:
                pass
            if not matched:
                try:
                    cmd_str = (ent / "cmdline").read_bytes().replace(b"\x00", b" ").decode("utf-8", errors="ignore")
                    if any(rt in cmd_str for rt in roots):
                        matched = True
                except Exception:
                    pass
            if not matched:
                try:
                    env_str = (ent / "environ").read_bytes().decode("utf-8", errors="ignore")
                    if "ARIYAN_WORKSPACE_DIR=" in env_str and any(rt in env_str for rt in roots):
                        matched = True
                except Exception:
                    pass
            if matched:
                try:
                    os.kill(pid, signal.SIGKILL)
                except Exception:
                    pass
    except Exception:
        pass


def _ws_roots():
    roots = [_get_persistent_workdir(), Path("/data/runner/workspace"), Path("/srv/runner/workspace"), Path(tempfile.gettempdir()) / "ariyan_workspace"]
    try:
        ph = Path.home()
        if str(ph) not in ("", "/"):
            roots.append(ph / ".ariyan_runner" / "workspace")
    except Exception:
        pass
    return roots


def _cleanup_all_workspaces(active_wds=None) -> bool:
    keep = {str(Path(x).resolve()) for x in (active_wds or []) if x}
    cleaned, seen = True, set()
    for cand in _ws_roots():
        try:
            rp = str(cand.resolve())
        except Exception:
            rp = str(cand)
        if rp in seen or rp in keep:
            continue
        seen.add(rp)
        if cand.exists():
            if not _wipe_dir_contents(cand):
                cleaned = False
    _cleanup_stale_workdirs(active_wds)
    return cleaned


_MOD_RE = re.compile(r"[A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)*")


def _req_needs_install(req_file: Path, have_pkgs: set) -> bool:
    try:
        for raw_line in req_file.read_text(encoding="utf-8", errors="ignore").splitlines():
            line = raw_line.split("#", 1)[0].strip()
            if not line:
                continue
            if line.startswith("-") or "://" in line or "@" in line or ";" in line:
                return True
            m = re.match(r"^([A-Za-z0-9_.\-]+)", line)
            if not m:
                return True
            if m.group(1).lower().replace("_", "-") not in have_pkgs:
                return True
        return False
    except Exception:
        return True


def _ensure_script_imports(entry_path: Path, workdir: Path, log_cb, sess=None):
    if sess and sess.get("stopRequested"):
        return
    req_file = next((p for p in (entry_path.parent / "requirements.txt", workdir / "requirements.txt") if p.is_file()), None)
    if req_file is not None and _req_needs_install(req_file, _installed_pkg_set()):
        try:
            _pip_run("-r", str(req_file), timeout=120, sess=sess)
        except Exception:
            pass
    if sess and sess.get("stopRequested"):
        return
    mods = set()
    for pyf in workdir.rglob("*.py"):
        try:
            src = pyf.read_text(encoding="utf-8", errors="ignore")
        except Exception:
            continue
        for line in (src + "\n" + src.replace("\\n", "\n").replace("\\r", "")).splitlines():
            s = line.strip()
            if not s or s.startswith("#"):
                continue
            m1 = re.match(r"^import\s+([A-Za-z0-9_.,\s]+)", s)
            m2 = re.match(r"^from\s+([A-Za-z0-9_.]+)\s+import\s+[A-Za-z0-9_.*(]", s)
            if m1:
                for it in m1.group(1).split(","):
                    mn = it.strip().split(" as ")[0].strip()
                    if _MOD_RE.fullmatch(mn):
                        mods.add(mn)
            elif m2 and _MOD_RE.fullmatch(m2.group(1).strip()):
                mods.add(m2.group(1).strip())
    if not mods:
        return
    local_names = {p.stem for p in workdir.rglob("*.py")} | {p.name for p in workdir.rglob("*") if p.is_dir()}
    stdlib = getattr(sys, "stdlib_module_names", set())
    missing_pkgs = []
    pkgs_seen = set()
    for mod in sorted(mods):
        top = mod.split(".")[0]
        if top in stdlib or top in local_names or top in _WIN_ONLY or top.startswith("_"):
            continue
        try:
            if importlib.util.find_spec(top) is not None and (mod == top or importlib.util.find_spec(mod) is not None):
                continue
        except Exception:
            pass
        pkg = _resolve_pip_pkg(mod)
        if pkg not in pkgs_seen:
            pkgs_seen.add(pkg)
            missing_pkgs.append(pkg)
    if not missing_pkgs or (sess and sess.get("stopRequested")):
        return
    try:
        if _pip_run(*missing_pkgs, timeout=120, sess=sess):
            log_cb(f"[*] Prepared modules: {', '.join(missing_pkgs)}")
            return
    except Exception:
        pass
    for pkg in missing_pkgs:
        if sess and sess.get("stopRequested"):
            return
        try:
            if _pip_run(pkg, timeout=90, sess=sess):
                log_cb(f"[*] Prepared module: {pkg}")
        except Exception:
            pass


def _cs(s):
    if s is not None:
        try:
            s.close()
        except Exception:
            pass


def _killpg_q(pg, sig):
    if pg:
        try:
            os.killpg(pg, sig)
        except Exception:
            pass


class _TunnelBroker:
    def __init__(self):
        self.lock = threading.Lock()
        self.cond = threading.Condition(self.lock)
        self.outbox = []
        self.conns = {}
        self.next_id = 1
        self.closed = False
        self.http_srv = None
        self.socks_srv = None
        self.http_port = 0
        self.socks_port = 0

    def _mk_srv(self, is_socks):
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        s.bind(("127.0.0.1", 0))
        s.listen(128)
        threading.Thread(target=self._accept_loop, args=(s, is_socks), daemon=True).start()
        return s, s.getsockname()[1]

    def start(self):
        self.http_srv, self.http_port = self._mk_srv(False)
        self.socks_srv, self.socks_port = self._mk_srv(True)

    def stop(self):
        with self.lock:
            self.closed = True
            conns = list(self.conns.values())
            self.conns.clear()
            self.outbox.clear()
            self.cond.notify_all()
        for srv in (self.http_srv, self.socks_srv):
            _cs(srv)
        for c in conns:
            c["open_ok"] = False
            c["closed"] = True
            c["open_ev"].set()
            try:
                c["wq"].put_nowait(None)
            except Exception:
                pass
            _cs(c["sock"])

    def _accept_loop(self, srv, is_socks):
        while not self.closed:
            try:
                cli, _ = srv.accept()
                cli.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                try:
                    for opt, val in ((socket.SO_KEEPALIVE, 1), (socket.SO_RCVBUF, 131072), (socket.SO_SNDBUF, 131072)):
                        cli.setsockopt(socket.SOL_SOCKET, opt, val)
                except Exception:
                    pass
                threading.Thread(target=(self._handle_socks if is_socks else self._handle_http), args=(cli,), daemon=True).start()
            except Exception:
                break

    def _conn_writer_loop(self, entry):
        cid, sock, wq = entry["id"], entry["sock"], entry["wq"]
        try:
            while not self.closed and not entry["closed"]:
                c0 = wq.get()
                if c0 is None:
                    break
                buf = [c0]
                while len(buf) < 64 and not wq.empty():
                    c = wq.get_nowait()
                    if c is None:
                        sock.sendall(b"".join(buf))
                        return
                    buf.append(c)
                sock.sendall(b"".join(buf))
        except Exception:
            self._close_conn(cid, notify=True)

    def _open_remote(self, cli, host, port):
        with self.lock:
            if self.closed:
                return None
            cid = self.next_id
            self.next_id += 1
            entry = {"id": cid, "sock": cli, "open_ev": threading.Event(), "open_ok": False, "closed": False, "wq": queue.Queue(4096)}
            self.conns[cid] = entry
            self.outbox.append(("open", cid, (host, int(port))))
            self.cond.notify_all()
        if not entry["open_ev"].wait(timeout=15.0) or not entry["open_ok"]:
            self._close_conn(cid, notify=False)
            return None
        threading.Thread(target=self._conn_writer_loop, args=(entry,), daemon=True).start()
        return entry

    def _push_data(self, cid, data: bytes):
        if not data or self.closed:
            return
        with self.lock:
            if not self.closed and cid in self.conns:
                self.outbox.append(("data", cid, data))
                self.cond.notify_all()

    def _close_conn(self, cid, notify=True):
        with self.lock:
            entry = self.conns.pop(cid, None)
            if entry and not entry["closed"]:
                entry["closed"] = True
                if notify and not self.closed:
                    self.outbox.append(("close", cid, None))
                    self.cond.notify_all()
        if entry:
            entry["open_ev"].set()
            try:
                entry["wq"].put_nowait(None)
            except Exception:
                pass
            _cs(entry["sock"])

    def _relay_loop(self, entry, initial_bytes=b""):
        cid, cli = entry["id"], entry["sock"]
        if initial_bytes:
            self._push_data(cid, initial_bytes)
        try:
            while not self.closed and not entry["closed"]:
                try:
                    chunk = cli.recv(65536)
                except InterruptedError:
                    continue
                if not chunk:
                    break
                self._push_data(cid, chunk)
        except Exception:
            pass
        finally:
            self._close_conn(cid, notify=True)

    def _handle_http(self, cli):
        try:
            buf = bytearray()
            cli.settimeout(12.0)
            while b"\r\n\r\n" not in buf and len(buf) < 32768:
                chunk = cli.recv(4096)
                if not chunk:
                    return _cs(cli)
                buf.extend(chunk)
            sep = buf.find(b"\r\n\r\n")
            if sep < 0:
                return _cs(cli)
            cli.settimeout(None)
            hdr_raw = bytes(buf[:sep]).decode("latin-1", errors="ignore")
            rest = bytes(buf[sep + 4 :])
            lines = hdr_raw.split("\r\n")
            parts = lines[0].split(" ", 2)
            if len(parts) < 3:
                return _cs(cli)
            method, target, ver = parts[0].upper(), parts[1], parts[2]
            if method == "CONNECT":
                h, port = (target.rsplit(":", 1)[0], int(target.rsplit(":", 1)[1])) if ":" in target else (target, 443)
                entry = self._open_remote(cli, h.strip("[]"), port)
                if not entry:
                    cli.sendall(b"HTTP/1.1 502 Bad Gateway\r\n\r\n")
                    return _cs(cli)
                cli.sendall(b"HTTP/1.1 200 Connection Established\r\n\r\n")
                self._relay_loop(entry, rest)
            else:
                sp = urlsplit(target)
                host, port = sp.hostname or "", sp.port or (443 if sp.scheme == "https" else 80)
                if not host:
                    for ln in lines[1:]:
                        if ln.lower().startswith("host:"):
                            hv = ln.split(":", 1)[1].strip()
                            host, port = (hv.rsplit(":", 1)[0], int(hv.rsplit(":", 1)[1])) if ":" in hv else (hv, 80)
                            break
                if not host:
                    return _cs(cli)
                path = (sp.path or "/") + (f"?{sp.query}" if sp.query else "")
                rebuilt = [f"{method} {path} {ver}"] + [ln for ln in lines[1:] if not ln.lower().startswith("proxy-")]
                init_payload = ("\r\n".join(rebuilt) + "\r\n\r\n").encode("latin-1") + rest
                entry = self._open_remote(cli, host, port)
                if not entry:
                    cli.sendall(b"HTTP/1.1 502 Bad Gateway\r\n\r\n")
                    return _cs(cli)
                self._relay_loop(entry, init_payload)
        except Exception:
            _cs(cli)

    def _recv_exact(self, cli, n):
        out = bytearray()
        while len(out) < n:
            c = cli.recv(n - len(out))
            if not c:
                raise EOFError()
            out.extend(c)
        return bytes(out)

    def _handle_socks(self, cli):
        try:
            cli.settimeout(12.0)
            hdr = self._recv_exact(cli, 2)
            if hdr[0] != 5:
                return _cs(cli)
            self._recv_exact(cli, hdr[1])
            cli.sendall(b"\x05\x00")
            req = self._recv_exact(cli, 4)
            if req[1] != 1:
                cli.sendall(b"\x05\x07\x00\x01\x00\x00\x00\x00\x00\x00")
                return _cs(cli)
            atyp = req[3]
            if atyp == 1:
                host = socket.inet_ntoa(self._recv_exact(cli, 4))
            elif atyp == 3:
                host = self._recv_exact(cli, self._recv_exact(cli, 1)[0]).decode("utf-8", errors="ignore")
            elif atyp == 4:
                host = socket.inet_ntop(socket.AF_INET6, self._recv_exact(cli, 16))
            else:
                return _cs(cli)
            port = struct.unpack(">H", self._recv_exact(cli, 2))[0]
            cli.settimeout(None)
            entry = self._open_remote(cli, host, port)
            if not entry:
                cli.sendall(b"\x05\x05\x00\x01\x00\x00\x00\x00\x00\x00")
                return _cs(cli)
            cli.sendall(b"\x05\x00\x00\x01\x00\x00\x00\x00\x00\x00")
            self._relay_loop(entry)
        except Exception:
            _cs(cli)

    def poll_events(self, wait_ms: int):
        deadline = time.monotonic() + min(5.0, max(0.0, wait_ms / 1000.0))
        with self.lock:
            while not self.outbox and not self.closed:
                rem = deadline - time.monotonic()
                if rem <= 0:
                    break
                self.cond.wait(timeout=rem)
            if self.closed and not self.outbox:
                return None
            raw_batch = self.outbox[:256]
            del self.outbox[:256]
        evs, last = [], {}
        for typ, cid, val in raw_batch:
            if typ == "data":
                idx = last.get(cid)
                if idx is not None and len(evs[idx]["d"]) + len(val) <= 262144:
                    evs[idx]["d"].extend(val)
                else:
                    last[cid] = len(evs)
                    evs.append({"t": "data", "id": cid, "d": bytearray(val)})
            else:
                last.pop(cid, None)
                evs.append({"t": "open", "id": cid, "h": val[0], "p": val[1]} if typ == "open" else {"t": "close", "id": cid})
        for ev in evs:
            if ev["t"] == "data":
                ev["d"] = base64.b64encode(bytes(ev["d"])).decode("ascii")
        return evs

    def push_from_device(self, events):
        for ev in events:
            t = ev.get("t")
            cid = ev.get("id")
            if cid is None:
                continue
            cid = int(cid)
            with self.lock:
                entry = self.conns.get(cid)
            if t == "opened":
                if entry:
                    entry["open_ok"] = bool(ev.get("ok", False))
                    entry["open_ev"].set()
            elif t == "data":
                if entry and not entry["closed"]:
                    try:
                        raw = base64.b64decode(ev.get("d", ""))
                        if raw:
                            entry["wq"].put(raw, timeout=10.0)
                    except Exception:
                        self._close_conn(cid, notify=True)
            elif t == "close":
                self._close_conn(cid, notify=False)


def _write_route_file(workdir: Path, sid: str, route_mode: str, proxy_url: str, tunnel: _TunnelBroker | None) -> Path:
    rf = workdir / f".ar_route_{sid}.json"
    hp = ap = ""
    if route_mode == "DEVICE_BD_IP" and tunnel is not None:
        hp = f"http://127.0.0.1:{tunnel.http_port}"
        ap = f"socks5h://127.0.0.1:{tunnel.socks_port}"
    elif route_mode == "CUSTOM_PROXY" and proxy_url:
        hp = ap = proxy_url
    tmp = workdir / f".ar_route_{sid}.tmp"
    tmp.write_text(json.dumps({"mode": route_mode, "httpProxy": hp, "allProxy": ap}), encoding="utf-8")
    os.replace(tmp, rf)
    return rf


def _build_child_env(py_path: str, route_mode: str, proxy_url: str, tunnel: _TunnelBroker | None, workdir: Path | None = None, route_file: Path | None = None):
    default_user = "root" if (hasattr(os, "geteuid") and os.geteuid() == 0) else "user"
    env = {
        "PATH": os.environ.get("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"),
        "HOME": _get_persistent_home(workdir),
        "USER": os.environ.get("USER", default_user),
        "LOGNAME": os.environ.get("LOGNAME", default_user),
        "SHELL": os.environ.get("SHELL", "/bin/bash"),
        "LANG": "C.UTF-8",
        "LC_ALL": "C.UTF-8",
        "TZ": "Asia/Dhaka",
        "PYTHONUNBUFFERED": "1",
        "PYTHONIOENCODING": "utf-8",
        "TERM": "xterm-256color",
        "COLORTERM": "truecolor",
        "COLUMNS": "80",
        "LINES": "24",
        "FORCE_COLOR": "1",
        "PYTHONPATH": py_path,
        "AR_ROUTE_MODE": route_mode,
        "NO_PROXY": "127.0.0.1,localhost",
        "no_proxy": "127.0.0.1,localhost",
    }
    for cert_k in ("SSL_CERT_FILE", "SSL_CERT_DIR", "REQUESTS_CA_BUNDLE", "CURL_CA_BUNDLE", "TMPDIR"):
        val = os.environ.get(cert_k, "").strip()
        if val:
            env[cert_k] = val
    if workdir is not None:
        env["ARIYAN_WORKSPACE_DIR"] = str(workdir)
    if route_file is not None:
        env["AR_ROUTE_FILE"] = str(route_file)
    hp = f"http://127.0.0.1:{tunnel.http_port}" if route_mode == "DEVICE_BD_IP" and tunnel is not None else (proxy_url if route_mode == "CUSTOM_PROXY" else "")
    sp = f"socks5h://127.0.0.1:{tunnel.socks_port}" if route_mode == "DEVICE_BD_IP" and tunnel is not None else hp
    if hp:
        env.update({"HTTP_PROXY": hp, "HTTPS_PROXY": hp, "ALL_PROXY": sp, "http_proxy": hp, "https_proxy": hp, "all_proxy": sp})
    return env


@app.get("/")
@app.get("/health")
@app.get("/healthcheck")
def health():
    return jsonify({
        "ok": True, "service": "linux-ubuntu-runner",
        "ready": _SETUP_STATE["ready"], "rev": $SERVER_REV,
        "region": os.environ.get("RAILWAY_REGION", ""),
        "image": os.environ.get("ARIYAN_SERVER_IMAGE", ""),
        "os": platform.system(), "distro": _detect_linux_distro(),
        "python": platform.python_version(),
    })


@app.post("/setup")
def setup_modules():
    if not _require_auth():
        return jsonify({"ok": False, "error": "Unauthorized"}), 401
    body = request.get_json(silent=True) or {}
    pkgs = body.get("packages") or []
    with _SETUP_LOCK:
        if _SETUP_STATE["ready"] or _SETUP_STATE["phase"] == "INSTALLING":
            return jsonify({"ok": True, **_SETUP_STATE})
        _SETUP_STATE.update({"ready": False, "phase": "INSTALLING", "progress": 0.15, "message": "Preparing runtime...", "error": ""})

    def _worker(pkg_list):
        clean_list = [str(p).strip() for p in pkg_list if str(p).strip()]
        have = _installed_pkg_set()
        installed = [p for p in clean_list if p.lower().replace("_", "-") in have]
        pending = [p for p in clean_list if p.lower().replace("_", "-") not in have]
        total = max(len(clean_list), 1)
        if installed:
            with _SETUP_LOCK:
                _SETUP_STATE["progress"] = min(0.85, 0.20 + 0.65 * (len(installed) / total))
                _SETUP_STATE["installedPackages"] = list(installed)
        if pending:
            with _SETUP_LOCK:
                _SETUP_STATE["message"] = f"Installing {len(pending)} modules..."
            ok_batch = False
            try:
                ok_batch = _pip_run(*pending, timeout=150)
            except Exception:
                ok_batch = False
            if ok_batch:
                installed.extend(pending)
                with _SETUP_LOCK:
                    _SETUP_STATE["progress"] = 0.90
                    _SETUP_STATE["message"] = f"Prepared {len(installed)}/{total}"
                    _SETUP_STATE["installedPackages"] = list(installed)
            else:
                fast_pkgs = [p for p in pending if p.lower() != "tgcrypto"]
                extra_pkgs = [p for p in pending if p.lower() == "tgcrypto"]
                if fast_pkgs and _pip_run(*fast_pkgs, timeout=150):
                    installed.extend(fast_pkgs)
                    todo_single = extra_pkgs
                else:
                    todo_single = [*fast_pkgs, *extra_pkgs]
                for idx, clean_pkg in enumerate(todo_single):
                    try:
                        if _pip_run(clean_pkg, timeout=90):
                            installed.append(clean_pkg)
                    except Exception:
                        pass
                    with _SETUP_LOCK:
                        _SETUP_STATE["progress"] = min(0.90, 0.25 + 0.65 * ((idx + 1) / max(len(todo_single), 1)))
                        _SETUP_STATE["message"] = f"Prepared {clean_pkg}"
                        _SETUP_STATE["installedPackages"] = list(installed)
        with _SETUP_LOCK:
            _SETUP_STATE.update({"ready": True, "phase": "READY", "progress": 1.0, "message": "Runtime ready."})
        threading.Thread(target=_ensure_linux_tools, daemon=True).start()

    threading.Thread(target=_worker, args=(pkgs,), daemon=True).start()
    return jsonify({"ok": True, **_SETUP_STATE})


@app.get("/setup/status")
def setup_status():
    if not _require_auth():
        return jsonify({"ok": False, "error": "Unauthorized"}), 401
    with _SETUP_LOCK:
        return jsonify({"ok": True, **_SETUP_STATE})


@app.post("/session/start")
def session_start():
    if not _require_auth():
        return jsonify({"ok": False, "status": "AUTH_ERROR", "message": "Unauthorized"}), 401
    body = request.get_json(silent=True) or {}
    sid = str(body.get("sessionId") or f"s_{int(time.time()*1000)}")
    payload_b64 = body.get("payloadB64", "")
    app_key_b64 = body.get("appKeyB64", "")
    shield_key_b64 = str(body.get("shieldKeyB64", ""))
    secret_key_b64 = str(body.get("secretKeyB64", ""))
    now_ms = int(body.get("nowEpochMs", 0) or 0)
    orig_name = str(body.get("payloadFileName", "bundle.a9x"))
    acct_lines = body.get("accountLines") or []
    extra_args = [str(x) for x in (body.get("args") or []) if str(x)]
    route_mode = str(body.get("routeMode") or "DIRECT_ASIA").strip().upper()
    if route_mode not in ("DEVICE_BD_IP", "CUSTOM_PROXY", "DIRECT_ASIA"):
        route_mode = "DIRECT_ASIA"
    proxy_url = str(body.get("proxyUrl") or "").strip()
    integ_tag = str(body.get("sessionIntegrityTag") or "").strip().lower()

    with _SESSIONS_LOCK:
        if sid in _STOPPED_SIDS:
            return jsonify({"ok": False, "status": "STOPPED", "message": "Stopped"}), 200

    try:
        payload = base64.b64decode(payload_b64)
        app_key = base64.b64decode(app_key_b64) if app_key_b64 else b""
    except Exception:
        return jsonify({"ok": False, "status": "ERROR", "message": "Bad base64"}), 400
    secret = _unmask_archive_secret(secret_key_b64, app_key) or str(body.get("secret", ""))

    if integ_tag and app_key and len(app_key) == 32:
        p_sha = hashlib.sha256(payload).hexdigest()
        expected_tag = _h256(app_key, f"{sid}|{now_ms}|{p_sha}|{route_mode}".encode("utf-8")).hex()
        if not _hmac.compare_digest(integ_tag, expected_tag):
            return jsonify({"ok": False, "status": "AUTH_ERROR", "message": "Integrity mismatch"}), 403

    workdir = _get_persistent_workdir()
    with _SESSIONS_LOCK:
        if sid in _STOPPED_SIDS:
            return jsonify({"ok": False, "status": "STOPPED", "message": "Stopped"}), 200
        prior_sessions = [s for k, s in _SESSIONS.items() if k != sid and s.get("running")]
        ended_keys = [k for k, s in _SESSIONS.items() if k != sid and not s.get("running")]
        for old_k in ended_keys[:-3]:
            _SESSIONS.pop(old_k, None)
        active_wds = [workdir]
    for prev in prior_sessions:
        _stop_sess(prev)
    _kill_stray_workspace_procs([workdir, Path("/data/runner/workspace"), Path("/srv/runner/workspace")])
    _cleanup_stale_workdirs(active_wds)
    _wipe_dir_contents(workdir)

    shield_pwd = _unmask_shield_key(shield_key_b64, app_key)
    try:
        st = _unpack_into_workspace(workdir, payload, secret, shield_pwd, app_key, now_ms, orig_name)
    except Exception:
        st = "AUTH_ERROR"

    if st != "OK":
        return jsonify({"ok": False, "status": st, "message": st}), 200

    with _SESSIONS_LOCK:
        if sid in _STOPPED_SIDS:
            _wipe_dir_contents(workdir)
            return jsonify({"ok": False, "status": "STOPPED", "message": "Stopped"}), 200

    entry = _find_entry_point(workdir)
    if entry is None:
        return jsonify({"ok": False, "status": "ERROR", "message": "No Python entry point found."}), 200
    for d in (workdir, entry.parent):
        _chmod_q(d, 0o755)

    if acct_lines:
        acct_txt = "\n".join(str(x) for x in acct_lines) + "\n"
        (workdir / "accounts.txt").write_text(acct_txt, encoding="utf-8")
        if entry.parent != workdir:
            (entry.parent / "accounts.txt").write_text(acct_txt, encoding="utf-8")

    tunnel = None
    if route_mode == "DEVICE_BD_IP":
        tunnel = _TunnelBroker()
        tunnel.start()
    route_file = _write_route_file(workdir, sid, route_mode, proxy_url, tunnel)

    sess_lock = threading.Lock()
    sess = {
        "id": sid, "workdir": workdir, "lines": [], "baseOffset": 0, "running": True, "exitCode": None,
        "proc": None, "pgid": None, "auxProc": None, "auxPgid": None, "masterFd": None, "waitingInput": False, "waitingPrompt": "",
        "tunnel": tunnel, "routeMode": route_mode, "proxyUrl": proxy_url, "routeFile": route_file,
        "stopRequested": False, "thread": None, "lock": sess_lock, "cond": threading.Condition(sess_lock),
    }

    def _push_line(txt: str):
        with sess["lock"]:
            sess["lines"].append(txt)
            if len(sess["lines"]) > 10000:
                del sess["lines"][:4000]
                sess["baseOffset"] = sess.get("baseOffset", 0) + 4000
            low = txt.lower().strip()
            if txt.rstrip().endswith((":", "?", ">", "]")) or any(k in low for k in ("enter", "choose", "select", "input", "type ")):
                sess["waitingInput"] = True
                sess["waitingPrompt"] = txt
            sess["cond"].notify_all()

    try:
        entry_txt = entry.read_text(encoding="utf-8", errors="ignore")
    except Exception:
        entry_txt = ""
    eff_pwd = shield_pwd or secret
    hook_dir = _ensure_site_hook_dir()
    py_path = os.pathsep.join([p for p in (str(entry.parent), str(workdir), hook_dir, os.environ.get("PYTHONPATH", "")) if p])
    env = _build_child_env(py_path, route_mode, proxy_url, tunnel, workdir, route_file)

    def _runner_thread():
        master_fd = proc = None
        pgid = None
        try:
            _ensure_script_imports(entry, workdir, _push_line, sess)
            if sess.get("stopRequested"):
                return
            use_pipe_stub = bool(eff_pwd and _is_stealth_py_stub(entry_txt))
            cmd = [sys.executable, "-u", str(entry), *extra_args]
            if use_pipe_stub:
                proc = subprocess.Popen(cmd, cwd=str(entry.parent), stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, bufsize=0, start_new_session=True, env=env)
                if eff_pwd and _is_stealth_py_stub(entry_txt) and proc.stdin:
                    try:
                        proc.stdin.write((eff_pwd + "\n").encode("utf-8"))
                        proc.stdin.flush()
                    except Exception:
                        pass
                fd = proc.stdout.fileno()
            else:
                master_fd, slave_fd = pty.openpty()
                try:
                    fcntl.ioctl(slave_fd, termios.TIOCSWINSZ, struct.pack("HHHH", 24, 80, 0, 0))
                    attrs = termios.tcgetattr(slave_fd)
                    attrs[3] &= ~termios.ECHO
                    termios.tcsetattr(slave_fd, termios.TCSANOW, attrs)
                except Exception:
                    pass

                def _pty_setup():
                    os.setsid()
                    try:
                        fcntl.ioctl(0, termios.TIOCSCTTY, 0)
                    except Exception:
                        pass

                try:
                    proc = subprocess.Popen(cmd, cwd=str(entry.parent), stdin=slave_fd, stdout=slave_fd, stderr=slave_fd, close_fds=True, preexec_fn=_pty_setup, env=env)
                finally:
                    try:
                        os.close(slave_fd)
                    except Exception:
                        pass
                fd = master_fd

            try:
                pgid = os.getpgid(proc.pid)
            except Exception:
                pgid = proc.pid

            with sess["lock"]:
                sess["proc"] = proc
                sess["pgid"] = pgid
                sess["masterFd"] = master_fd

            if sess.get("stopRequested"):
                _terminate_session_proc(sess)
                return

            def _emit_chunk(raw_b):
                if b"\r" in raw_b:
                    raw_b = raw_b.split(b"\r")[-1]
                return raw_b.decode("utf-8", errors="replace")

            buf = bytearray()
            last_rx = time.monotonic()
            while not sess.get("stopRequested"):
                try:
                    rlist, _, _ = select.select([fd], [], [], 0.025)
                except OSError as _e:
                    if _e.errno == errno.EINTR:
                        continue
                    break
                except ValueError:
                    break
                if rlist:
                    try:
                        chunk = os.read(fd, 16384)
                    except OSError as _e:
                        if _e.errno in (errno.EINTR, errno.EAGAIN, errno.EWOULDBLOCK):
                            continue
                        chunk = b""
                    if not chunk:
                        break
                    buf.extend(chunk)
                    last_rx = time.monotonic()
                    while True:
                        nl_idx = buf.find(b"\n")
                        if nl_idx == -1:
                            break
                        raw_part = bytes(buf[:nl_idx]).rstrip(b"\r")
                        del buf[: nl_idx + 1]
                        _push_line(_emit_chunk(raw_part))
                elif buf and (time.monotonic() - last_rx) >= 0.025:
                    partial = bytes(buf).rstrip(b"\r")
                    buf.clear()
                    txt = _emit_chunk(partial)
                    if txt:
                        _push_line(txt)
                        with sess["lock"]:
                            sess["waitingInput"] = True
                            sess["waitingPrompt"] = txt
                            sess["cond"].notify_all()
            if buf and not sess.get("stopRequested"):
                txt = _emit_chunk(bytes(buf).rstrip(b"\r"))
                if txt:
                    _push_line(txt)
        except Exception as exc:
            if not sess.get("stopRequested"):
                _push_line(f"[!] Cloud runtime error: {exc}")
        finally:
            if master_fd is not None:
                _close_quiet(master_fd)
            elif proc and proc.stdout:
                _cs(proc.stdout)
            code = proc.wait() if proc else 1
            _killpg_q(pgid, signal.SIGKILL)
            with sess["lock"]:
                fin_tunnel = sess.get("tunnel")
                sess["tunnel"] = None
            if fin_tunnel is not None:
                fin_tunnel.stop()
            with _SESSIONS_LOCK:
                _ENDED_SESSIONS.add(sid)
                if len(_ENDED_SESSIONS) > 200:
                    _ENDED_SESSIONS.clear()
            with sess["lock"]:
                sess["masterFd"] = None
                sess["running"] = False
                sess["exitCode"] = code
                sess["waitingInput"] = False
                sess["cond"].notify_all()

    runner_th = threading.Thread(target=_runner_thread, daemon=True)
    sess["thread"] = runner_th
    with _SESSIONS_LOCK:
        if sid in _STOPPED_SIDS:
            sess["stopRequested"] = True
            sess["running"] = False
            if tunnel is not None:
                tunnel.stop()
            _wipe_dir_contents(workdir)
            return jsonify({"ok": False, "status": "STOPPED", "message": "Stopped"}), 200
        _ENDED_SESSIONS.discard(sid)
        _SESSIONS[sid] = sess
    runner_th.start()
    return jsonify({"ok": True, "sessionId": sid})


def _close_quiet(fd):
    if fd is not None:
        try:
            os.close(fd)
        except Exception:
            pass


def _terminate_session_proc(sess):
    with sess["lock"]:
        proc, pgid, aux_proc, aux_pgid, cond = sess.get("proc"), sess.get("pgid"), sess.get("auxProc"), sess.get("auxPgid"), sess.get("cond")
        sess["stopRequested"], sess["running"], sess["waitingInput"], sess["waitingPrompt"] = True, False, False, ""
        if cond is not None:
            cond.notify_all()
    _killpg_q(aux_pgid, signal.SIGKILL)
    if aux_proc is not None and aux_proc.poll() is None:
        try:
            aux_proc.kill()
        except Exception:
            pass
    if proc is not None and proc.poll() is None:
        _killpg_q(pgid, signal.SIGTERM)
        try:
            proc.terminate()
            proc.wait(timeout=0.15)
        except Exception:
            _killpg_q(pgid, signal.SIGKILL)
            try:
                proc.kill()
                proc.wait(timeout=0.35)
            except Exception:
                pass
    else:
        _killpg_q(pgid, signal.SIGKILL)


def _stop_sess(sess):
    try:
        with sess["lock"]:
            sess["stopRequested"] = True
        _close_quiet(sess.get("masterFd"))
        with sess["lock"]:
            sess["masterFd"] = None
        _terminate_session_proc(sess)
        if sess.get("tunnel") is not None:
            sess["tunnel"].stop()
        th = sess.get("thread")
        if th is not None and th.is_alive() and th is not threading.current_thread():
            th.join(timeout=0.5)
    except Exception:
        pass


@app.get("/session/logs")
def session_logs():
    if not _require_auth():
        return jsonify({"ok": False}), 401
    sid = request.args.get("sessionId", "")
    after = max(0, int(request.args.get("after", 0) or 0))
    wait_ms = max(0, min(3000, int(request.args.get("waitMs", 0) or 0)))
    with _SESSIONS_LOCK:
        sess = _SESSIONS.get(sid)
    if not sess:
        return jsonify({"ok": False, "running": False, "exitCode": -1, "nextOffset": after, "lines": []})
    cond = sess.get("cond")
    deadline = (time.monotonic() + (wait_ms / 1000.0)) if wait_ms > 0 else 0.0
    with sess["lock"]:
        while True:
            base = sess.get("baseOffset", 0)
            rel_after = max(0, after - base)
            new_lines = sess["lines"][rel_after:]
            if new_lines or not sess["running"] or sess.get("stopRequested") or wait_ms <= 0 or cond is None:
                break
            rem = deadline - time.monotonic()
            if rem <= 0:
                break
            cond.wait(timeout=rem)
        next_off = base + len(sess["lines"])
        return jsonify({
            "ok": True, "running": sess["running"], "exitCode": sess["exitCode"],
            "nextOffset": next_off, "lines": new_lines,
            "waitingInput": sess["waitingInput"], "waitingPrompt": sess["waitingPrompt"],
        })


@app.post("/session/stdin")
def session_stdin():
    if not _require_auth():
        return jsonify({"ok": False}), 401
    body = request.get_json(silent=True) or {}
    sid, cmd = str(body.get("sessionId", "")), str(body.get("input", ""))
    with _SESSIONS_LOCK:
        sess = _SESSIONS.get(sid)
    if not sess or not sess["running"] or not sess["proc"]:
        return jsonify({"ok": False})
    try:
        mfd, payload = sess.get("masterFd"), (cmd + "\n").encode("utf-8")
        if mfd is not None:
            off = 0
            while off < len(payload):
                n = os.write(mfd, payload[off:off + 1024])
                if n <= 0:
                    break
                off += n
                if off < len(payload):
                    time.sleep(0.005)
        elif sess["proc"].stdin:
            sess["proc"].stdin.write(payload)
            sess["proc"].stdin.flush()
        else:
            return jsonify({"ok": False})
        with sess["lock"]:
            sess["waitingInput"] = False
            sess["waitingPrompt"] = ""
        return jsonify({"ok": True})
    except Exception:
        return jsonify({"ok": False})


@app.post("/session/stop")
def session_stop():
    if not _require_auth():
        return jsonify({"ok": False}), 401
    sid = str((request.get_json(silent=True) or {}).get("sessionId", "")).strip()
    targets = []
    with _SESSIONS_LOCK:
        if sid and sid not in _STOPPED_SIDS:
            _STOPPED_SIDS.append(sid)
            if len(_STOPPED_SIDS) > 400:
                del _STOPPED_SIDS[:100]
        for k in list(_SESSIONS.keys()):
            if not sid or k == sid or _SESSIONS[k].get("workdir") == _get_persistent_workdir():
                s = _SESSIONS.pop(k, None)
                if s is not None:
                    targets.append(s)
                _ENDED_SESSIONS.add(k)
        if sid:
            _ENDED_SESSIONS.add(sid)
        remaining_wds = [s.get("workdir") for s in _SESSIONS.values() if s.get("running") and s.get("workdir")]
    for sess in targets:
        _stop_sess(sess)
    if not remaining_wds:
        _kill_stray_workspace_procs()
        time.sleep(0.04)
    cleaned = _cleanup_all_workspaces(remaining_wds)
    try:
        _get_persistent_workdir().mkdir(parents=True, exist_ok=True)
    except Exception:
        pass
    return jsonify({"ok": True, "stopped": True, "cleaned": bool(cleaned), "wiped": True, "persisted": False})


@app.post("/session/route")
def session_route():
    if not _require_auth():
        return jsonify({"ok": False, "error": "Unauthorized"}), 401
    body = request.get_json(silent=True) or {}
    sid = str(body.get("sessionId") or "").strip()
    route_mode = str(body.get("routeMode") or "DIRECT_ASIA").strip().upper()
    if route_mode not in ("DEVICE_BD_IP", "CUSTOM_PROXY", "DIRECT_ASIA"):
        route_mode = "DIRECT_ASIA"
    proxy_url = str(body.get("proxyUrl") or "").strip()
    with _SESSIONS_LOCK:
        sess = _SESSIONS.get(sid) if sid else next((s for s in _SESSIONS.values() if s.get("running")), None)
    if not sess or not sess.get("running"):
        return jsonify({"ok": False, "error": "Session not running"}), 404
    tunnel = None
    old_tunnel = None
    with sess["lock"]:
        cur_tunnel = sess.get("tunnel")
        if route_mode == "DEVICE_BD_IP":
            if cur_tunnel is None:
                tunnel = _TunnelBroker()
                tunnel.start()
                sess["tunnel"] = tunnel
            else:
                tunnel = cur_tunnel
        else:
            if cur_tunnel is not None:
                old_tunnel = cur_tunnel
                sess["tunnel"] = None
        workdir = sess.get("workdir") or _get_persistent_workdir()
        actual_sid = sess.get("id") or sid
        rf = _write_route_file(workdir, actual_sid, route_mode, proxy_url, tunnel)
        sess["routeMode"] = route_mode
        sess["proxyUrl"] = proxy_url
        sess["routeFile"] = rf
        pgid = sess.get("pgid")
        proc = sess.get("proc")
    if old_tunnel is not None:
        try:
            old_tunnel.stop()
        except Exception:
            pass
    if proc is not None and proc.poll() is None:
        try:
            os.kill(proc.pid, signal.SIGUSR1)
        except Exception:
            pass
    else:
        _killpg_q(pgid, signal.SIGUSR1)
    return jsonify({"ok": True, "sessionId": actual_sid, "routeMode": route_mode, "tunnelActive": tunnel is not None})


@app.get("/tunnel/poll")
def tunnel_poll():
    if not _require_auth():
        return jsonify({"ok": False}), 401
    sid = request.args.get("sessionId", "")
    wait_ms = int(request.args.get("waitMs", 3000) or 3000)
    with _SESSIONS_LOCK:
        sess = _SESSIONS.get(sid)
        ended = sid in _ENDED_SESSIONS
    if not sess or not sess.get("tunnel"):
        return jsonify({"ok": False, "ended": ended, "events": []})
    evs = sess["tunnel"].poll_events(wait_ms)
    if evs is None:
        return jsonify({"ok": False, "ended": True, "events": []})
    return jsonify({"ok": True, "events": evs})


@app.post("/tunnel/io")
def tunnel_io():
    if not _require_auth():
        return jsonify({"ok": False}), 401
    body = request.get_json(silent=True) or {}
    sid = str(body.get("sessionId", ""))
    events = body.get("events") or []
    with _SESSIONS_LOCK:
        sess = _SESSIONS.get(sid)
    if not sess or not sess.get("tunnel"):
        return jsonify({"ok": False})
    sess["tunnel"].push_from_device(events)
    return jsonify({"ok": True})


@app.post("/session/delete-accounts")
def session_delete_accounts():
    if not _require_auth():
        return jsonify({"ok": False}), 401
    sid = str((request.get_json(silent=True) or {}).get("sessionId", "")).strip()
    search_roots = _ws_roots()
    with _SESSIONS_LOCK:
        if sid and sid in _SESSIONS and _SESSIONS[sid].get("workdir"):
            search_roots.append(Path(_SESSIONS[sid]["workdir"]))
        for s in _SESSIONS.values():
            if s.get("workdir"):
                search_roots.append(Path(s["workdir"]))
    deleted = []
    seen_files = set()
    for root in search_roots:
        try:
            if not root.exists():
                continue
            for p in root.rglob("*"):
                if not p.is_file():
                    continue
                if p.name.lower() == "accounts.json":
                    rp = str(p.resolve())
                    if rp in seen_files:
                        continue
                    seen_files.add(rp)
                    _chmod_q(p, 0o644)
                    p.unlink()
                    try:
                        deleted.append(str(p.relative_to(root)))
                    except Exception:
                        deleted.append(p.name)
        except Exception:
            pass
    return jsonify({"ok": True, "deleted": deleted, "count": len(deleted)})


def _compute_bind_args():
    cands = ["8080", "7681", str(os.environ.get("PORT", "")).strip()]
    free, seen = [], set()
    for p in cands:
        if not p.isdigit() or p in seen:
            continue
        seen.add(p)
        port_num = int(p)
        if not (1 <= port_num <= 65535):
            continue
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        try:
            s.bind(("0.0.0.0", port_num))
            free.append(f"-b 0.0.0.0:{port_num}")
        except OSError:
            pass
        finally:
            _cs(s)
    if not free:
        free = ["-b 0.0.0.0:8080"]
    return " ".join(free)


if __name__ == "__main__":
    if "--bind-args" in sys.argv:
        print(_compute_bind_args())
        sys.exit(0)
    app.run(host="0.0.0.0", port=int(os.environ.get("PORT", "8080")), threaded=True)
""".trimIndent().lineSequence()
    .mapNotNull { ln ->
      if (ln.isBlank()) return@mapNotNull null
      var sp = 0
      while (sp < ln.length && ln[sp] == ' ') sp++
      val rest = ln.substring(sp).trimEnd()
      if (rest.startsWith("#")) return@mapNotNull null
      val compactIndent = if (sp == 0) "" else " ".repeat((sp + 3) / 4)
      compactIndent + rest
    }
    .joinToString("\n", postfix = "\n")
}
