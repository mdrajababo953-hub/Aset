package com.example

import com.example.network.NetworkRouteMode
import com.example.network.NetworkRouteParser
import com.example.network.NetworkRouteSettings
import com.example.network.RailwayServerGenerator
import com.example.python.PyLockCipher
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RailwayServerEngineTest {

  @Test
  fun `railway server v19 linux compressed bootstrap stays under limit and preserves required invariants`() {
    val serverPy = RailwayServerGenerator.generateServerPy()
    assertEquals(19, RailwayServerGenerator.SERVER_REV)
    val dockerfile = RailwayServerGenerator.generateDockerfile()
    assertTrue(dockerfile.contains("FROM ubuntu:24.04\n"))
    assertTrue(dockerfile.contains("python3 python3-pip python3-dev ca-certificates curl wget git unzip"))
    assertTrue(dockerfile.contains("openssl procps sqlite3 iproute2 build-essential"))
    assertTrue(dockerfile.contains("uv pip install --system --break-system-packages"))

    val requiredSubstrings = listOf(
      "A9X_HDR_V7|",
      "A9XBD_HDR_V5|",
      "ARAPP501_FILE_V1|",
      "_unlock_a9x_v7",
      "_unlock_stealth_py",
      "_unwrap_layers",
      "_find_entry_point",
      "_ensure_script_imports",
      "_ensure_site_hook_dir",
      "_SITE_HOOK_CODE",
      "\"google\": \"protobuf\"",
      "AR_NO_AUTOPATH",
      "_installed_pkg_set",
      "_detect_linux_distro",
      "_ensure_linux_tools",
      "\"uv\"",
      "\"/usr/local/bin/uv\"",
      "--prefer-binary",
      "@app.get(\"/\")",
      "@app.get(\"/health\")",
      "@app.get(\"/healthcheck\")",
      "@app.post(\"/setup\")",
      "@app.get(\"/setup/status\")",
      "@app.post(\"/session/start\")",
      "@app.post(\"/session/route\")",
      "@app.get(\"/session/logs\")",
      "@app.post(\"/session/stdin\")",
      "@app.post(\"/session/stop\")",
      "@app.post(\"/session/delete-accounts\")",
      "@app.get(\"/tunnel/poll\")",
      "@app.post(\"/tunnel/io\")",
      "_TunnelBroker",
      "_write_route_file",
      "_ar_sync_route",
      "SIGUSR1",
      "AR_ROUTE_FILE",
      "_build_child_env",
      "\"TZ\": \"Asia/Dhaka\"",
      "\"AR_ROUTE_MODE\"",
      "sessionIntegrityTag",
      "_ENDED_SESSIONS",
      "_unmask_shield_key",
      "_is_stealth_py_stub",
      "eff_pwd = shield_pwd or secret",
      "proc.stdin.write((eff_pwd + \"\\n\").encode(\"utf-8\"))",
      "import select",
      "import pty",
      "os.read(fd, 16384)",
      "\"rev\": ${RailwayServerGenerator.SERVER_REV}",
      "\"service\": \"linux-ubuntu-runner\"",
      "\"image\": os.environ.get(\"ARIYAN_SERVER_IMAGE\", \"\")",
      "/data/runner/workspace",
      "_extract_zip_into",
      "_get_persistent_workdir",
      "_write_workspace_file",
      "_wipe_dir_contents",
      "_cleanup_all_workspaces",
      "_terminate_session_proc",
      "_cleanup_stale_workdirs",
      "_ancestor_pids",
      "_kill_stray_workspace_procs",
      "os.killpg(",
      "_compute_bind_args",
    )
    requiredSubstrings.forEach { marker ->
      assertTrue("Missing marker: $marker", serverPy.contains(marker))
    }

    assertFalse(serverPy.contains("_check_a9xrw_expired"))
    assertFalse(serverPy.contains("ARIYAN_AUTH_FD"))

    val bootB64 = RailwayServerGenerator.generateCompressedBootstrapB64()
    assertTrue(
      "Compressed bootstrap must fit well under Railway 32KB env limit (actual: ${bootB64.length})",
      bootB64.isNotBlank() && bootB64.length < 24_000,
    )
    assertFalse(bootB64.contains('\n'))
    val decompressed = GZIPInputStream(Base64.getDecoder().decode(bootB64).inputStream()).use {
      String(it.readBytes(), Charsets.UTF_8)
    }
    assertEquals(serverPy, decompressed)
  }

  @Test
  fun `generated railway server compiles cleanly and handles nested zip entry resolution plus pty interactive io`() {
    val serverPy = RailwayServerGenerator.generateServerPy()
    val tmpDir = File(System.getProperty("java.io.tmpdir"), "rw_test_${System.nanoTime()}").apply { mkdirs() }
    try {
      val serverFile = File(tmpDir, "railway_server.py")
      serverFile.writeText(serverPy, Charsets.UTF_8)

      // 1. Validate exact Python syntax via py_compile
      val compileProc = ProcessBuilder("python3", "-m", "py_compile", serverFile.absolutePath)
        .redirectErrorStream(true)
        .start()
      assertTrue(compileProc.waitFor(10, TimeUnit.SECONDS))
      val compileOut = compileProc.inputStream.readBytes().toString(Charsets.UTF_8)
      assertEquals("python3 py_compile failed: $compileOut", 0, compileProc.exitValue())

      // 2. Verify stealth key unmask + PYLOCK01 multi-layer zip unpacking + recursive entry resolution + PTY Termux I/O
      val masterKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
      val masterKeyB64 = Base64.getEncoder().encodeToString(masterKey)
      val shieldKeyB64 = PyLockCipher.computeMaskedShieldKeyB64(masterKey)
      val expectedPwd = PyLockCipher.withUnmaskedAppShieldPassword { it }

      val innerMainScript = """
        import os, sys
        sz = os.get_terminal_size()
        print(f"LOGO_BANNER_TTY={sys.stdout.isatty()}:{sz.columns}x{sz.lines}")
        print("[1] Option One")
        print("[2] Option Two")
        choice = input("Choose [1/2]: ")
        print(f"SELECTED={choice}")
      """.trimIndent() + "\n"
      val pylockMain = PyLockCipher.encryptToLoaderScript(
        sourceText = innerMainScript,
        password = "CustomUserVaultKey!",
        iterations = 2_000,
      )

      val zipBaos = ByteArrayOutputStream()
      ZipOutputStream(zipBaos).use { zos ->
        zos.putNextEntry(ZipEntry("nested-repo/__init__.py"))
        zos.write("# empty init\n".toByteArray(Charsets.UTF_8))
        zos.closeEntry()
        zos.putNextEntry(ZipEntry("nested-repo/helper.py"))
        zos.write("HELPER_OK = True\n".toByteArray(Charsets.UTF_8))
        zos.closeEntry()
        zos.putNextEntry(ZipEntry("nested-repo/main.py"))
        zos.write(pylockMain.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
      }
      val payloadB64 = Base64.getEncoder().encodeToString(zipBaos.toByteArray())

      // Harness stubs only third-party flask & Crypto modules so offline CI tests real stdlib PTY, zipfile, unmask, and entry resolution.
      val harness = """
        import base64, json, os, sys, tempfile, types, time
        sys.modules["flask"] = types.ModuleType("flask")
        class _DummyFlask:
            def __init__(self, *a, **kw): pass
            def get(self, *a, **kw): return lambda f: f
            def post(self, *a, **kw): return lambda f: f
        sys.modules["flask"].Flask = _DummyFlask
        sys.modules["flask"].jsonify = lambda obj=None, **kw: obj if obj is not None else kw
        sys.modules["flask"].request = types.SimpleNamespace(headers={}, args={}, get_json=lambda **kw: {})
        sys.modules["Crypto"] = types.ModuleType("Crypto")
        sys.modules["Crypto.Cipher"] = types.ModuleType("Crypto.Cipher")
        sys.modules["Crypto.Cipher"].AES = types.SimpleNamespace(MODE_GCM=11)

        persistent_ws = tempfile.mkdtemp(prefix="rw_persistent_ws_")
        os.environ["ARIYAN_WORKSPACE_DIR"] = persistent_ws

        import importlib.util
        spec = importlib.util.spec_from_file_location("rw_mod", ${jsonQuote(serverFile.absolutePath)})
        rw = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(rw)

        app_key = base64.b64decode(${jsonQuote(masterKeyB64)})
        recovered = rw._unmask_shield_key(${jsonQuote(shieldKeyB64)}, app_key)
        assert recovered == ${jsonQuote(expectedPwd)}, "Unmasked shield key mismatch"

        wd = rw.Path(tempfile.mkdtemp(prefix="rw_pty_test_"))
        st = rw._unpack_into_workspace(
            wd,
            base64.b64decode(${jsonQuote(payloadB64)}),
            "CustomUserVaultKey!",
            recovered,
            app_key,
            int(time.time() * 1000),
            "bundle.zip",
        )
        assert st == "OK", f"Unpack failed: {st}"
        entry = rw._find_entry_point(wd)
        assert entry is not None and entry.name == "main.py", f"Wrong entry point: {entry}"

        # Run full interactive PTY session directly via _runner-like endpoints
        rw.request.headers = {"Authorization": "Bearer " + "x" * 24}
        payload_req = {
            "sessionId": "pty_1",
            "payloadB64": ${jsonQuote(payloadB64)},
            "appKeyB64": ${jsonQuote(masterKeyB64)},
            "shieldKeyB64": ${jsonQuote(shieldKeyB64)},
            "secret": "CustomUserVaultKey!",
            "nowEpochMs": int(time.time() * 1000),
            "payloadFileName": "bundle.zip",
        }
        rw.request.get_json = lambda **kw: payload_req
        res = rw.session_start()
        assert res["ok"] is True, f"session_start failed: {res}"

        lines = []
        offset = 0
        sent_input = False
        deadline = time.monotonic() + 8.0
        while time.monotonic() < deadline:
            rw.request.args = {"sessionId": "pty_1", "after": str(offset)}
            lp = rw.session_logs()
            if lp["lines"]:
                lines.extend(lp["lines"])
                offset = lp["nextOffset"]
            joined = "\n".join(lines)
            if not sent_input and "Choose [1/2]:" in joined:
                rw.request.get_json = lambda **kw: {"sessionId": "pty_1", "input": "1"}
                assert rw.session_stdin()["ok"] is True
                sent_input = True
            if not lp["running"]:
                break
            time.sleep(0.05)

        joined = "\n".join(lines)
        assert "LOGO_BANNER_TTY=True:80x24" in joined, f"Missing PTY banner: {joined}"
        assert "[1] Option One" in joined and "[2] Option Two" in joined, f"Missing options: {joined}"
        assert "SELECTED=1" in joined, f"Missing stdin echo result: {joined}"

        # 3. Verify sitecustomize.py compiles cleanly, alias resolution, escaped-newline scanning, and AR_NO_AUTOPATH guard
        import py_compile, subprocess
        assert rw._resolve_pip_pkg("google") == "protobuf"
        assert rw._resolve_pip_pkg("google.protobuf") == "protobuf"
        assert rw._resolve_pip_pkg("google.protobuf.descriptor") == "protobuf"
        assert rw._resolve_pip_pkg("Crypto.Cipher") == "pycryptodome"
        hook_dir = rw._ensure_site_hook_dir()
        assert hook_dir and (rw.Path(hook_dir) / "sitecustomize.py").is_file()
        py_compile.compile(str(rw.Path(hook_dir) / "sitecustomize.py"), doraise=True)

        # Verify AR_NO_AUTOPATH=1 prevents _AutoPipFinder registration
        res_guard = subprocess.run(
            [sys.executable, "-c", "import sys; print(any(getattr(f,'__name__','')=='_AutoPipFinder' for f in sys.meta_path))"],
            env={**os.environ, "PYTHONPATH": hook_dir, "AR_NO_AUTOPATH": "1"},
            capture_output=True, text=True, check=True,
        )
        assert res_guard.stdout.strip() == "False", f"Guard failed: {res_guard.stdout}"

        # Verify escaped-newline _make_module('thunderFF_pb2', ...) import scan triggers protobuf pip resolution
        pb_dir = rw.Path(tempfile.mkdtemp(prefix="rw_pb_scan_"))
        pb_main = pb_dir / "main.py"
        pb_main.write_text("_make_module('thunderFF_pb2', '# -*- coding: utf-8 -*-\\nfrom google.protobuf import descriptor\\n')", encoding="utf-8")
        pip_calls = []
        orig_run = rw.subprocess.run
        orig_find = rw.importlib.util.find_spec
        def _fake_find(name, *a, **kw):
            if name == "fakegooglepkg" or name.startswith("fakegooglepkg."):
                return None
            return orig_find(name, *a, **kw)
        pb_main.write_text("_make_module('thunderFF_pb2', '# -*- coding: utf-8 -*-\\nfrom fakegooglepkg.protobuf import descriptor\\n')", encoding="utf-8")
        def _fake_run(cmd, **kw):
            pip_calls.append(cmd)
            return types.SimpleNamespace(returncode=0, stdout="", stderr="")
        rw.subprocess.run = _fake_run
        rw.importlib.util.find_spec = _fake_find
        try:
            logs = []
            rw._ensure_script_imports(pb_main, pb_dir, logs.append)
        finally:
            rw.subprocess.run = orig_run
            rw.importlib.util.find_spec = orig_find
        assert any("fakegooglepkg" in c for c in pip_calls), f"Expected fakegooglepkg install call, got: {pip_calls}"

        # Verify _AutoPipFinder does not raise NameError on submodule imports with non-empty path
        sub_pkg_dir = pb_dir / "localpkg"
        sub_pkg_dir.mkdir(parents=True, exist_ok=True)
        (sub_pkg_dir / "__init__.py").write_text("", encoding="utf-8")
        (sub_pkg_dir / "sub.py").write_text("VAL = 42\n", encoding="utf-8")
        res_sub = subprocess.run(
            [sys.executable, "-c", "import localpkg.sub; print(localpkg.sub.VAL)\ntry:\n import nonexistent_subpkg.inner\nexcept ImportError:\n print('IMPORT_ERR_OK')"],
            cwd=str(pb_dir),
            env={**os.environ, "PYTHONPATH": f"{pb_dir}{os.pathsep}{hook_dir}", "ARIYAN_WORKSPACE_DIR": str(pb_dir)},
            capture_output=True, text=True, check=True,
        )
        assert "42" in res_sub.stdout and "IMPORT_ERR_OK" in res_sub.stdout, f"Submodule import test failed: {res_sub.stdout} {res_sub.stderr}"

        # 4. Verify _build_child_env sets C.UTF-8 locale, TZ=Asia/Dhaka, writable HOME, route proxies, and strips ARIYAN_BOOT_PY / RAILWAY_* secrets
        os.environ["ARIYAN_BOOT_PY"] = "secret_boot"
        os.environ["RAILWAY_RUNNER_SHARED_SECRET"] = "top_secret"
        tb = rw._TunnelBroker()
        tb.start()
        try:
            env_bd = rw._build_child_env(hook_dir, "DEVICE_BD_IP", "", tb, pb_dir)
            assert env_bd["TZ"] == "Asia/Dhaka"
            assert env_bd["LANG"] == "C.UTF-8"
            assert env_bd["LC_ALL"] == "C.UTF-8"
            assert env_bd["HOME"] not in ("/", "/tmp") or os.path.isdir(env_bd["HOME"])
            assert env_bd["HTTP_PROXY"] == f"http://127.0.0.1:{tb.http_port}"
            assert env_bd["ALL_PROXY"] == f"socks5h://127.0.0.1:{tb.socks_port}"
            assert "ARIYAN_BOOT_PY" not in env_bd
            assert "RAILWAY_RUNNER_SHARED_SECRET" not in env_bd

            # 5. Verify _TunnelBroker HTTP CONNECT & SOCKS5 relay loop end-to-end
            import socket as _sock, threading as _th
            stop_relay = _th.Event()
            def _phone_relay():
                while not stop_relay.is_set():
                    evs = tb.poll_events(100) or []
                    for ev in evs:
                        if ev["t"] == "open":
                            tb.push_from_device([{"t": "opened", "id": ev["id"], "ok": True}])
                        elif ev["t"] == "data":
                            raw = base64.b64decode(ev["d"])
                            tb.push_from_device([{"t": "data", "id": ev["id"], "d": base64.b64encode(b"ACK:" + raw).decode("ascii")}])
            t_rel = _th.Thread(target=_phone_relay, daemon=True)
            t_rel.start()

            try:
                s_http = _sock.create_connection(("127.0.0.1", tb.http_port), timeout=5)
                s_http.sendall(b"CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\n\r\n")
                resp_hdr = s_http.recv(1024)
                assert b"200 Connection Established" in resp_hdr, f"Bad CONNECT reply: {resp_hdr}"
                s_http.sendall(b"PING_BD")
                echo_http = s_http.recv(1024)
                assert echo_http == b"ACK:PING_BD", f"Bad HTTP relay data: {echo_http}"
                s_http.close()

                s_socks = _sock.create_connection(("127.0.0.1", tb.socks_port), timeout=5)
                s_socks.sendall(b"\x05\x01\x00")
                assert s_socks.recv(2) == b"\x05\x00"
                host_b = b"api.bd.test"
                s_socks.sendall(b"\x05\x01\x00\x03" + bytes([len(host_b)]) + host_b + b"\x01\xbb")
                assert s_socks.recv(10)[:2] == b"\x05\x00"
                s_socks.sendall(b"SOCKS_BD")
                echo_socks = s_socks.recv(1024)
                assert echo_socks == b"ACK:SOCKS_BD", f"Bad SOCKS5 relay data: {echo_socks}"
                s_socks.close()
            finally:
                stop_relay.set()
        finally:
            tb.stop()
            os.environ.pop("ARIYAN_BOOT_PY", None)
            os.environ.pop("RAILWAY_RUNNER_SHARED_SECRET", None)

        # 6. Verify session_stop() kills process group + removes ALL workspace files (including 0o444 .py,
        # accounts.json, state.dat, nested dirs, dotfiles) while preserving Python modules & sitecustomize hook.
        stale_dir = rw.Path(tempfile.gettempdir()) / f"ariyan_stale_{os.getpid()}"
        stale_dir.mkdir(parents=True, exist_ok=True)
        (stale_dir / "old.py").write_text("print('stale')", encoding="utf-8")
        os.chmod(stale_dir / "old.py", 0o444)

        import textwrap
        child_script = textwrap.dedent('''
            import os, pathlib, subprocess, sys, time
            pathlib.Path("accounts.json").write_text('{"acc": 1}', encoding="utf-8")
            pathlib.Path("state.dat").write_text("SHOULD_BE_REMOVED", encoding="utf-8")
            sub = pathlib.Path("cache/sub")
            sub.mkdir(parents=True, exist_ok=True)
            (sub / "session.db").write_bytes(b"SQLITE_TEMP")
            child = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(60)"])
            pathlib.Path("child.pid").write_text(str(child.pid), encoding="utf-8")
            print(f"SPAWNED_PID={child.pid}", flush=True)
            time.sleep(60)
        ''')
        import zipfile as _zf
        stop_buf = rw.io.BytesIO()
        with _zf.ZipFile(stop_buf, "w") as zout:
            zout.writestr("main.py", child_script)
            zout.writestr("bot.session", b"SESSION_DATA")
        stop_payload_b64 = base64.b64encode(stop_buf.getvalue()).decode("ascii")
        rw.request.get_json = lambda **kw: {
            "sessionId": "stop_pg_1",
            "payloadB64": stop_payload_b64,
            "appKeyB64": "",
            "shieldKeyB64": "",
            "secret": "",
            "nowEpochMs": int(time.time() * 1000),
            "payloadFileName": "stop_bundle.zip",
        }
        res_stop_start = rw.session_start()
        assert res_stop_start["ok"] is True
        with rw._SESSIONS_LOCK:
            stop_wd = rw._SESSIONS["stop_pg_1"]["workdir"]
        assert str(stop_wd) == str(rw.Path(persistent_ws))

        spawned_pid = None
        off2 = 0
        dl2 = time.monotonic() + 6.0
        while time.monotonic() < dl2:
            rw.request.args = {"sessionId": "stop_pg_1", "after": str(off2)}
            lp2 = rw.session_logs()
            for ln in lp2.get("lines", []):
                if "SPAWNED_PID=" in ln:
                    spawned_pid = int(ln.split("SPAWNED_PID=", 1)[1].strip())
            off2 = lp2["nextOffset"]
            if spawned_pid is not None:
                break
            time.sleep(0.05)
        assert spawned_pid is not None, "Child PID was not spawned in time"

        rw.request.get_json = lambda **kw: {"sessionId": "stop_pg_1"}
        stop_reply = rw.session_stop()
        assert stop_reply["ok"] is True and stop_reply["stopped"] is True
        assert stop_reply["cleaned"] is True and stop_reply["wiped"] is True and stop_reply["persisted"] is False
        assert stop_wd.exists(), f"Workspace root folder must still exist (empty): {stop_wd}"
        leftovers = list(stop_wd.iterdir())
        assert leftovers == [], f"Workspace must be completely empty after stop, found: {leftovers}"
        assert not stale_dir.exists(), f"Stale dir was not cleaned on stop: {stale_dir}"
        assert (rw.Path(hook_dir) / "sitecustomize.py").is_file(), "Python module hook must remain intact after stop"

        # Confirm next ON downloads & unpacks fresh into the clean workspace
        run2_script = textwrap.dedent('''
            import pathlib
            exists_old = pathlib.Path("state.dat").exists()
            print(f"FRESH_START={not exists_old}", flush=True)
        ''')
        starter_buf = rw.io.BytesIO()
        with _zf.ZipFile(starter_buf, "w") as zout:
            zout.writestr("main.py", run2_script)
            zout.writestr("accounts.json", '{"fresh": true}')
        rw.request.get_json = lambda **kw: {
            "sessionId": "persist_2",
            "payloadB64": base64.b64encode(starter_buf.getvalue()).decode("ascii"),
            "appKeyB64": "",
            "shieldKeyB64": "",
            "secret": "",
            "nowEpochMs": int(time.time() * 1000),
            "payloadFileName": "run2.zip",
        }
        assert rw.session_start()["ok"] is True
        lines2 = []
        off3 = 0
        dl3 = time.monotonic() + 6.0
        while time.monotonic() < dl3:
            rw.request.args = {"sessionId": "persist_2", "after": str(off3)}
            lp3 = rw.session_logs()
            lines2.extend(lp3.get("lines", []))
            off3 = lp3["nextOffset"]
            if not lp3["running"]:
                break
            time.sleep(0.05)
        assert "FRESH_START=True" in "\n".join(lines2), f"Old file leaked into next start: {lines2}"
        assert (stop_wd / "accounts.json").read_text(encoding="utf-8") == '{"fresh": true}'

        # Confirm session_logs keeps offset monotonic across baseOffset trimming
        with rw._SESSIONS_LOCK:
            rw._SESSIONS["persist_2"]["lines"] = ["trimmed_tail_1", "trimmed_tail_2"]
            rw._SESSIONS["persist_2"]["baseOffset"] = 4000
        rw.request.args = {"sessionId": "persist_2", "after": "4001"}
        lp_trim = rw.session_logs()
        assert lp_trim["lines"] == ["trimmed_tail_2"] and lp_trim["nextOffset"] == 4002

        # Confirm delete-accounts deletes accounts.json while leaving fresh main.py until stop
        rw.request.get_json = lambda **kw: {"sessionId": "persist_2"}
        del_reply = rw.session_delete_accounts()
        assert del_reply["ok"] is True and del_reply["count"] == 1
        assert not (stop_wd / "accounts.json").exists(), "accounts.json was not deleted by session_delete_accounts"
        assert (stop_wd / "main.py").exists(), "Non-account files remain until session_stop"

        # Confirm separate-session-group stray daemon in workspace is also killed by _kill_stray_workspace_procs on stop
        stray_proc = subprocess.Popen(
            [sys.executable, "-c", "import time; time.sleep(60)"],
            cwd=str(stop_wd),
            start_new_session=True,
        )
        time.sleep(0.1)

        # Now stop persist_2 and verify workspace is clean again & both child & stray daemon are killed
        rw.request.get_json = lambda **kw: {"sessionId": "persist_2"}
        stop_reply2 = rw.session_stop()
        assert stop_reply2["ok"] is True and stop_reply2["cleaned"] is True and stop_reply2["wiped"] is True
        assert list(stop_wd.iterdir()) == [], f"Workspace not clean after second stop: {list(stop_wd.iterdir())}"

        # Confirm spawned child process in the process group was killed
        time.sleep(0.15)
        child_alive = True
        try:
            os.kill(spawned_pid, 0)
        except ProcessLookupError:
            child_alive = False
        assert not child_alive, f"Orphan child PID {spawned_pid} survived session_stop()"

        try:
            stray_proc.wait(timeout=0.5)
            stray_alive = False
        except subprocess.TimeoutExpired:
            stray_alive = True
            stray_proc.kill()
        assert not stray_alive, f"Stray separate-session process {stray_proc.pid} survived session_stop()"

        # Confirm _compute_bind_args emits free candidate ports and skips occupied ports
        dummy_sock = _sock.socket(_sock.AF_INET, _sock.SOCK_STREAM)
        dummy_sock.bind(("127.0.0.1", 0))
        occ_port = dummy_sock.getsockname()[1]
        dummy_sock.listen(1)
        try:
            os.environ["PORT"] = str(occ_port)
            bind_args = rw._compute_bind_args()
            assert f"-b 0.0.0.0:{occ_port}" not in bind_args or "-b 0.0.0.0:8080" in bind_args
        finally:
            os.environ.pop("PORT", None)
            dummy_sock.close()

        # 7. Verify live /session/route hot-swap toggles DIRECT_ASIA -> DEVICE_BD_IP -> DIRECT_ASIA without restarting PID
        hotswap_script = textwrap.dedent('''
            import os, pathlib, sys, time, urllib.request
            print(f"HS_PID={os.getpid()}", flush=True)
            print(f"HS_INIT={urllib.request.getproxies().get('http', 'DIRECT')}", flush=True)
            while not pathlib.Path("trigger_bd.flag").exists():
                time.sleep(0.05)
            print(f"HS_BD={urllib.request.getproxies().get('http', 'DIRECT')}", flush=True)
            while not pathlib.Path("trigger_direct.flag").exists():
                time.sleep(0.05)
            print(f"HS_DIRECT={urllib.request.getproxies().get('http', 'DIRECT')}", flush=True)
        ''')
        hs_buf = rw.io.BytesIO()
        with _zf.ZipFile(hs_buf, "w") as zout:
            zout.writestr("main.py", hotswap_script)
        rw.request.get_json = lambda **kw: {
            "sessionId": "hs_1",
            "payloadB64": base64.b64encode(hs_buf.getvalue()).decode("ascii"),
            "appKeyB64": "",
            "shieldKeyB64": "",
            "secret": "",
            "routeMode": "DIRECT_ASIA",
            "proxyUrl": "",
            "nowEpochMs": int(time.time() * 1000),
            "payloadFileName": "hs.zip",
        }
        assert rw.session_start()["ok"] is True

        hs_lines = []
        hs_off = 0
        hs_dl = time.monotonic() + 8.0
        swapped_bd = False
        swapped_direct = False
        with rw._SESSIONS_LOCK:
            hs_wd = rw._SESSIONS["hs_1"]["workdir"]

        while time.monotonic() < hs_dl:
            rw.request.args = {"sessionId": "hs_1", "after": str(hs_off)}
            lp_hs = rw.session_logs()
            hs_lines.extend(lp_hs.get("lines", []))
            hs_off = lp_hs["nextOffset"]
            joined_hs = "\n".join(hs_lines)
            if not swapped_bd and "HS_INIT=DIRECT" in joined_hs:
                rw.request.get_json = lambda **kw: {"sessionId": "hs_1", "routeMode": "DEVICE_BD_IP", "proxyUrl": ""}
                r_bd = rw.session_route()
                assert r_bd["ok"] is True and r_bd["routeMode"] == "DEVICE_BD_IP" and r_bd["tunnelActive"] is True, f"Bad BD swap: {r_bd}"
                (hs_wd / "trigger_bd.flag").write_text("1", encoding="utf-8")
                swapped_bd = True
            if swapped_bd and not swapped_direct and "HS_BD=http://127.0.0.1:" in joined_hs:
                rw.request.get_json = lambda **kw: {"sessionId": "hs_1", "routeMode": "DIRECT_ASIA", "proxyUrl": ""}
                r_dir = rw.session_route()
                assert r_dir["ok"] is True and r_dir["routeMode"] == "DIRECT_ASIA" and r_dir["tunnelActive"] is False, f"Bad DIRECT swap: {r_dir}"
                (hs_wd / "trigger_direct.flag").write_text("1", encoding="utf-8")
                swapped_direct = True
            if not lp_hs["running"]:
                break
            time.sleep(0.05)

        joined_hs = "\n".join(hs_lines)
        assert "HS_INIT=DIRECT" in joined_hs, f"Missing init direct log: {joined_hs}"
        assert "HS_BD=http://127.0.0.1:" in joined_hs, f"Missing live BD proxy pickup: {joined_hs}"
        assert "HS_DIRECT=DIRECT" in joined_hs, f"Missing live fallback back to DIRECT: {joined_hs}"
        pids = [ln.split("=", 1)[1].strip() for ln in hs_lines if ln.startswith("HS_PID=")]
        assert len(pids) == 1 and pids[0].isdigit(), f"Script restarted unexpectedly: {hs_lines}"
        rw.request.get_json = lambda **kw: {"sessionId": "hs_1"}
        assert rw.session_stop()["ok"] is True

        print("PTY_HARNESS_OK")
      """.trimIndent()

      val harnessFile = File(tmpDir, "run_harness.py")
      harnessFile.writeText(harness, Charsets.UTF_8)
      val runProc = ProcessBuilder("python3", harnessFile.absolutePath)
        .redirectErrorStream(true)
        .start()
      assertTrue("Python PTY harness timed out", runProc.waitFor(15, TimeUnit.SECONDS))
      val runOut = runProc.inputStream.readBytes().toString(Charsets.UTF_8)
      assertEquals("PTY harness failed:\n$runOut", 0, runProc.exitValue())
      assertTrue("Expected PTY_HARNESS_OK in:\n$runOut", runOut.contains("PTY_HARNESS_OK"))
    } finally {
      tmpDir.deleteRecursively()
    }
  }

  @Test
  fun `network route parser normalizes proxies and blocks loopback or private SSRF targets`() {
    assertEquals("http://103.10.20.30:8080", NetworkRouteParser.normalizeProxyUrl("103.10.20.30:8080"))
    assertEquals(
      "http://bduser:bdpass@103.10.20.30:8080",
      NetworkRouteParser.normalizeProxyUrl("103.10.20.30:8080:bduser:bdpass"),
    )
    assertEquals(
      "socks5h://u1:p1@45.67.89.10:1080",
      NetworkRouteParser.normalizeProxyUrl("socks5://u1:p1@45.67.89.10:1080"),
    )
    assertEquals(
      "socks5h://u1:****@45.67.89.10:1080",
      NetworkRouteParser.maskProxyForUi("socks5://u1:p1@45.67.89.10:1080"),
    )
    assertEquals("", NetworkRouteParser.normalizeProxyUrl("http://127.0.0.1:8080"))
    assertEquals("", NetworkRouteParser.normalizeProxyUrl("http://192.168.1.10:3128"))
    assertEquals("", NetworkRouteParser.normalizeProxyUrl("socks5://localhost:1080"))
    assertEquals("", NetworkRouteParser.normalizeProxyUrl("http://10.0.0.5:8080"))
    assertEquals(NetworkRouteMode.DIRECT_ASIA, NetworkRouteSettings().mode)
    assertEquals(NetworkRouteMode.DIRECT_ASIA, NetworkRouteMode.fromWire(null))
  }

  @Test
  fun `railway logs page distinguishes transient errors from permanent session absence`() {
    val transientPage = com.example.network.RailwayLogsPage(
      ok = false,
      transientError = true,
      errorMessage = "Log poll HTTP 502",
    )
    assertTrue(transientPage.transientError)
    assertFalse(transientPage.sessionMissing)

    val endedPage = com.example.network.RailwayLogsPage(
      ok = false,
      running = false,
      sessionMissing = true,
      transientError = false,
    )
    assertTrue(endedPage.sessionMissing)
    assertFalse(endedPage.transientError)
  }

  @Test
  fun `railway a9x script supports lifetime validity zero and vercel gateway rev 4 includes group join and full config`() {
    val t0 = 1_780_000_000_000L
    val lifetimePy = PyLockCipher.encryptToRailwayA9xScript(
      sourceText = "print('LIFETIME_OK')\n",
      originalFileName = "main.py",
      validityDays = 0,
      nowEpochMs = t0,
      iterations = 2_000,
    )
    assertEquals(0L, PyLockCipher.extractRailwayA9xExpiryMs(lifetimePy))
    val unlocked = PyLockCipher.tryUnlockRailwayA9xScript(
      scriptText = lifetimePy,
      nowEpochMs = t0 + 400L * 86_400_000L,
    )
    assertTrue(unlocked is PyLockCipher.A9xUnlockResult.Success)
    val ok = unlocked as PyLockCipher.A9xUnlockResult.Success
    assertEquals(0, ok.validityDays)
    assertEquals(0L, ok.expiresAtMs)
    assertEquals("print('LIFETIME_OK')\n", String(ok.data.rawBytes, Charsets.UTF_8))

    val js = com.example.network.VercelApiGenerator.generateApiHandlerJs(
      firestoreProjectId = "demo-project",
      firestoreDatabaseId = "custom-db",
      hmacSecret = "a".repeat(64),
      requestPass = "ReqPass@V5",
      adminSecret = "AdmPass@V5",
      masterKey = "b".repeat(64),
    )
    assertEquals(4, com.example.network.VercelApiClient.REQUIRED_GATEWAY_REV)
    assertTrue(js.contains("const GATEWAY_REV = 5"))
    assertTrue(js.contains("resolveDeviceBlockStatus"))
    assertTrue(js.contains("remotePostOverride"))
    assertTrue(js.contains("groupJoinEnabled"))
    assertTrue(js.contains("groupJoinUrl"))
    assertTrue(js.contains("action === 'update-config'"))
    assertTrue(js.contains("action === 'publish-post'"))
    assertTrue(js.contains("op === 'push-config'"))
  }

  @Test
  fun `three-option file lock formats and vercel endpoint normalization work end to end`() {
    val masterKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
    val sourcePy = "print('THREE_OPTION_LOCK_OK')\n"
    val rawBytes = sourcePy.toByteArray(Charsets.UTF_8)

    val lockedKeyLen = PyLockCipher.withUnmaskedAppShieldPassword { it.length }
    assertEquals(96, lockedKeyLen)
    val stealthPy = PyLockCipher.encryptToRailwayA9xScript(
      sourceText = sourcePy,
      originalFileName = "demo.py",
      validityDays = 7,
      iterations = 2_000,
    )
    assertTrue(stealthPy.contains("_wipe()"))
    val stealthRes = PyLockCipher.tryUnlockRailwayA9xScript(stealthPy)
    assertTrue(stealthRes is PyLockCipher.A9xUnlockResult.Success)
    assertEquals(sourcePy, String((stealthRes as PyLockCipher.A9xUnlockResult.Success).data.rawBytes, Charsets.UTF_8))

    val a9xBytes = PyLockCipher.encryptA9xBytes(rawBytes, "demo.bin", masterKey, validityDays = 30)
    assertTrue(PyLockCipher.isA9xBytes(a9xBytes, masterKey))
    val a9xOut = PyLockCipher.tryUnlockA9xBytes(a9xBytes, masterKey)
    assertTrue(a9xOut != null && a9xOut.rawBytes.contentEquals(rawBytes))

    val a9xbdBytes = PyLockCipher.encryptA9xbdBytes(rawBytes, "demo.bin", masterKey)
    assertTrue(PyLockCipher.isA9xbdBytes(a9xbdBytes, masterKey))
    assertFalse(String(a9xbdBytes, Charsets.ISO_8859_1).contains("A9XBD_"))
    val a9xbdOut = PyLockCipher.tryUnlockA9xbdBytes(a9xbdBytes, masterKey)
    assertTrue(a9xbdOut != null && a9xbdOut.rawBytes.contentEquals(rawBytes))

    assertEquals("https://demo.vercel.app/api/v5", com.example.network.VercelApiClient.normalizeVercelEndpoint("https://demo.vercel.app"))
    assertEquals("https://demo.vercel.app/api/v5", com.example.network.VercelApiClient.normalizeVercelEndpoint("https://demo.vercel.app/api"))
    assertEquals("https://demo.vercel.app/api/v5", com.example.network.VercelApiClient.normalizeVercelEndpoint("https://demo.vercel.app/api/v5/"))
  }

  @Test
  fun `legacy app config payload stripper removes newer optional fields while preserving core vercel fields`() {
    val raw = mutableMapOf<String, Any>(
      "vercelApiUrl" to "https://ariyan-glory-pro-v7.vercel.app/api/v5",
      "vercelCertPins" to "sha256/abc",
      "notifEnabled" to true,
      "announcement" to "Hello",
      "groupJoinEnabled" to true,
      "groupJoinTitle" to "Group",
      "groupJoinMessage" to "Join",
      "groupJoinUrl" to "https://t.me/test",
      "railwayRunnerUrl" to "https://runner.up.railway.app",
      "railwayRunnerImage" to "ghcr.io/demo/img:latest",
      "railwayRunnerRepo" to "demo/repo",
      "opId" to "op_123",
    )
    val stripped = com.example.firebase.VipAndPresenceRepository.stripLegacyOptionalConfigKeys(raw)
    assertEquals("https://ariyan-glory-pro-v7.vercel.app/api/v5", stripped["vercelApiUrl"])
    assertEquals("sha256/abc", stripped["vercelCertPins"])
    assertEquals(true, stripped["notifEnabled"])
    assertEquals("Hello", stripped["announcement"])
    assertEquals("op_123", stripped["opId"])
    assertFalse(stripped.containsKey("groupJoinEnabled"))
    assertFalse(stripped.containsKey("groupJoinTitle"))
    assertFalse(stripped.containsKey("groupJoinMessage"))
    assertFalse(stripped.containsKey("groupJoinUrl"))
    assertFalse(stripped.containsKey("railwayRunnerUrl"))
    assertFalse(stripped.containsKey("railwayRunnerImage"))
    assertFalse(stripped.containsKey("railwayRunnerRepo"))
  }

  @Test
  fun `sound engine generates non-empty bounded PCM samples for button click and notification chime`() {
    val click = com.example.ui.AppSoundEngine.buildButtonClickSamples()
    val chime = com.example.ui.AppSoundEngine.buildNotificationChimeSamples()

    assertTrue(click.size > 200)
    assertTrue(chime.size > click.size * 5)
    assertTrue(click.maxOf { kotlin.math.abs(it.toInt()) } in 1000..Short.MAX_VALUE.toInt())
    assertTrue(chime.maxOf { kotlin.math.abs(it.toInt()) } in 1000..Short.MAX_VALUE.toInt())
  }

  @Test
  fun `railway server unmasks secretKeyB64, supports waitMs fast log wakeup, skips redundant pip, and enforces stopped session wipe`() {
    val pythonCheck = runCatching {
      ProcessBuilder("python3", "-c", "import Crypto, flask").start().waitFor()
    }.getOrDefault(-1)
    if (pythonCheck != 0) {
      return
    }

    val appKey = ByteArray(32) { idx -> ((idx * 17 + 5) and 0xFF).toByte() }
    val rawSecret = "Test_Masked_Secret#2026!"
    val digest = java.security.MessageDigest.getInstance("SHA-256").run {
      update(appKey)
      update("A9X_RW_ARCHIVE_PASS".toByteArray(Charsets.UTF_8))
      digest()
    }
    val rawBytes = rawSecret.toByteArray(Charsets.UTF_8)
    val xored = ByteArray(rawBytes.size) { i ->
      (rawBytes[i].toInt() xor digest[i % digest.size].toInt()).toByte()
    }
    val secretKeyB64 = RailwayServerGenerator.encodeBase64NoWrap(xored)
    val appKeyB64 = RailwayServerGenerator.encodeBase64NoWrap(appKey)

    val tmpDir = java.nio.file.Files.createTempDirectory("rw_fast_stop_test").toFile()
    try {
      val serverPy = File(tmpDir, "railway_server.py")
      serverPy.writeText(RailwayServerGenerator.generateServerPy(), Charsets.UTF_8)
      val workRoot = File(tmpDir, "ws").apply { mkdirs() }
      val scriptB64 = RailwayServerGenerator.encodeBase64NoWrap(
        "import time\nprint('FIRST_LINE_READY', flush=True)\ntime.sleep(0.08)\nprint('SECOND_LINE_WAKE', flush=True)\ntime.sleep(1.5)\n".toByteArray(Charsets.UTF_8),
      )

      val harness = """
        import base64, io, os, sys, threading, time, zipfile
        os.environ["ARIYAN_WORKSPACE_DIR"] = ${jsonQuote(workRoot.absolutePath)}
        os.environ["ARIYAN_RUN_AUTH_SECRET"] = "test_auth_token"
        sys.path.insert(0, ${jsonQuote(tmpDir.absolutePath)})
        import flask
        import railway_server as rw

        class _Req:
            headers = {"Authorization": "Bearer test_auth_token"}
            args = {}
            _json = {}
            def get_json(self, **kw):
                return self._json

        req_mock = _Req()
        rw.request = req_mock
        rw.jsonify = lambda obj: obj

        # 1. _unmask_archive_secret matches Kotlin A9X_RW_ARCHIVE_PASS XOR stream
        app_key = base64.b64decode(${jsonQuote(appKeyB64)})
        unmasked = rw._unmask_archive_secret(${jsonQuote(secretKeyB64)}, app_key)
        assert unmasked == ${jsonQuote(rawSecret)}, f"Unexpected unmasked secret: {unmasked!r}"

        # 2. _req_needs_install skips already-installed packages (flask>=3.0.0)
        req_file = os.path.join(${jsonQuote(tmpDir.absolutePath)}, "req_ok.txt")
        with open(req_file, "w", encoding="utf-8") as f:
            f.write("# comment\nflask>=3.0.0\n")
        assert rw._req_needs_install(rw.Path(req_file), rw.Path(${jsonQuote(workRoot.absolutePath)})) is False

        # 3. Pre-stopped sessionId cannot be started later (stop-before-start race)
        req_mock._json = {"sessionId": "pre_stopped_sid"}
        stop_res = rw.session_stop()
        assert stop_res["ok"] is True
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, "w") as zout:
            zout.writestr("main.py", "print('SHOULD_NOT_RUN')\n")
        req_mock._json = {
            "sessionId": "pre_stopped_sid",
            "payloadB64": base64.b64encode(buf.getvalue()).decode("ascii"),
            "appKeyB64": ${jsonQuote(appKeyB64)},
            "secretKeyB64": ${jsonQuote(secretKeyB64)},
            "payloadFileName": "race.zip",
            "nowEpochMs": int(time.time() * 1000),
        }
        race_start = rw.session_start()
        assert race_start["ok"] is False and race_start["status"] == "STOPPED", f"Expected STOPPED, got {race_start}"
        assert list(rw.Path(${jsonQuote(workRoot.absolutePath)}).iterdir()) == [], "Workspace must be empty after cancelled start"

        # 4. /session/logs waitMs=800 wakes up rapidly on new output & /session/stop wipes workspace
        buf2 = io.BytesIO()
        with zipfile.ZipFile(buf2, "w") as zout:
            zout.writestr("main.py", base64.b64decode(${jsonQuote(scriptB64)}).decode("utf-8"))
        req_mock._json = {
            "sessionId": "fast_wake_sid",
            "payloadB64": base64.b64encode(buf2.getvalue()).decode("ascii"),
            "appKeyB64": ${jsonQuote(appKeyB64)},
            "secretKeyB64": ${jsonQuote(secretKeyB64)},
            "payloadFileName": "wake.zip",
            "nowEpochMs": int(time.time() * 1000),
        }
        st_ok = rw.session_start()
        assert st_ok["ok"] is True, f"Start failed: {st_ok}"

        t_start = time.monotonic()
        req_mock.args = {"sessionId": "fast_wake_sid", "after": "0", "waitMs": "900"}
        lp1 = rw.session_logs()
        elapsed1 = time.monotonic() - t_start
        assert lp1["ok"] is True and lp1["nextOffset"] >= 1, f"Expected fast wakeup lines: {lp1}"
        assert elapsed1 < 0.75, f"Long-poll took too long: {elapsed1}"

        req_mock._json = {"sessionId": "fast_wake_sid"}
        stop2 = rw.session_stop()
        assert stop2["ok"] is True and stop2["cleaned"] is True, f"Stop cleanup failed: {stop2}"
        assert list(rw.Path(${jsonQuote(workRoot.absolutePath)}).iterdir()) == [], "Workspace must be completely empty after stop"

        print("FAST_STOP_AND_MASK_OK")
      """.trimIndent()

      val harnessFile = File(tmpDir, "run_fast_stop_test.py")
      harnessFile.writeText(harness, Charsets.UTF_8)
      val proc = ProcessBuilder("python3", harnessFile.absolutePath)
        .redirectErrorStream(true)
        .start()
      assertTrue("Fast-stop Python harness timed out", proc.waitFor(15, TimeUnit.SECONDS))
      val out = proc.inputStream.readBytes().toString(Charsets.UTF_8)
      assertEquals("Fast-stop Python harness failed:\n$out", 0, proc.exitValue())
      assertTrue("Expected FAST_STOP_AND_MASK_OK in:\n$out", out.contains("FAST_STOP_AND_MASK_OK"))
    } finally {
      tmpDir.deleteRecursively()
    }
  }

  @Test
  fun `vercel gateway rev 4 includes lockout endpoints, alert actions, remote vault override, and full config sync`() {
    val hmac = "c".repeat(64)
    val reqPass = "ReqPass@V5Only"
    val adminSecret = "AdmPass@V5Only"
    val masterKey = "d".repeat(64)
    val js = com.example.network.VercelApiGenerator.generateApiHandlerJs(
      firestoreProjectId = "demo-project",
      firestoreDatabaseId = "custom-db",
      hmacSecret = hmac,
      requestPass = reqPass,
      adminSecret = adminSecret,
      masterKey = masterKey,
    )
    assertEquals(4, com.example.network.VercelApiClient.REQUIRED_GATEWAY_REV)
    assertTrue(js.contains("const GATEWAY_REV = 5"))
    assertTrue(js.contains("resolveDeviceBlockStatus"))
    assertTrue(js.contains("syncedToFirestore"))
    assertTrue(js.contains("lockoutRegistry"))
    assertTrue(js.contains("tamperDismissedIds"))
    assertTrue(js.contains("tamperReadIds"))
    assertTrue(js.contains("remoteVaultOverride"))
    assertTrue(js.contains("op === 'check-lockout'"))
    assertTrue(js.contains("op === 'report-lockout'"))
    assertTrue(js.contains("action === 'mark-tamper-read'"))
    assertTrue(js.contains("action === 'delete-tamper-alert'"))
    assertTrue(js.contains("action === 'unlock-lockout'"))
    assertTrue(js.contains("freeVaultVersion"))
    assertTrue(js.contains("vipVaultVersion"))
    assertTrue(js.contains("minAppVersionCode"))
    assertFalse(js.contains(hmac))
    assertFalse(js.contains(reqPass))
    assertFalse(js.contains(adminSecret))
    assertFalse(js.contains(masterKey))
    assertTrue(js.contains("REMOTE_DOC_CACHE_TTL_MS = 15 * 60_000"))
    assertTrue(js.contains("USER_FS_SYNC_INTERVAL_MS = 12 * 3600_000"))
    assertTrue(js.contains("panelCollectionsCache"))
    assertTrue(js.contains("remoteVaultCache"))
    assertTrue(js.contains("cleanDeviceCache"))

    val nodeAvailable = runCatching {
      ProcessBuilder("node", "--version").start().waitFor() == 0
    }.getOrDefault(false)
    if (nodeAvailable) {
      val tmpJs = File.createTempFile("v5_gateway_", ".js")
      try {
        tmpJs.writeText(js, Charsets.UTF_8)
        val checkProc = ProcessBuilder("node", "--check", tmpJs.absolutePath)
          .redirectErrorStream(true)
          .start()
        assertTrue("node --check timed out", checkProc.waitFor(10, TimeUnit.SECONDS))
        val errOut = checkProc.inputStream.readBytes().toString(Charsets.UTF_8)
        assertEquals("Generated api/v5.js has syntax errors:\n$errOut", 0, checkProc.exitValue())
      } finally {
        tmpJs.delete()
      }
    }

    assertTrue(com.example.firebase.VipAndPresenceRepository.ALERT_ID_REGEX.matches("a".repeat(32)))
    assertTrue(com.example.firebase.VipAndPresenceRepository.ALERT_ID_REGEX.matches("0123456789abcdef".repeat(4)))
    assertTrue(com.example.firebase.VipAndPresenceRepository.ALERT_ID_REGEX.matches("alert_1234-ABCD"))
    assertFalse(com.example.firebase.VipAndPresenceRepository.ALERT_ID_REGEX.matches("short"))
    assertFalse(com.example.firebase.VipAndPresenceRepository.ALERT_ID_REGEX.matches("bad/id"))
  }

  @Test
  fun `railway server allows runtime file creation and input reads then wipes cleanly on stop and coalesces tunnel frames`() {
    val pythonCheck = runCatching {
      ProcessBuilder("python3", "-c", "import Crypto, flask").start().waitFor()
    }.getOrDefault(-1)
    if (pythonCheck != 0) {
      return
    }
    val tmpDir = java.nio.file.Files.createTempDirectory("rw_runtime_io_test").toFile()
    try {
      File(tmpDir, "railway_server.py").writeText(RailwayServerGenerator.generateServerPy(), Charsets.UTF_8)
      val workRoot = File(tmpDir, "ws").apply { mkdirs() }
      val script = """
        with open("gen_tokens.txt", "w", encoding="utf-8") as f:
            f.write("TOK_1\nTOK_2\n")
        with open("gen_tokens.txt", "r", encoding="utf-8") as f:
            rows = [ln.strip() for ln in f if ln.strip()]
        print(f"CREATED_ROWS={len(rows)}:{','.join(rows)}", flush=True)
      """.trimIndent() + "\n"
      val buf = ByteArrayOutputStream()
      ZipOutputStream(buf).use { zos ->
        zos.putNextEntry(ZipEntry("main.py"))
        zos.write(script.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
      }
      val payloadB64 = RailwayServerGenerator.encodeBase64NoWrap(buf.toByteArray())
      val harness = """
        import base64, os, sys, time
        os.environ["ARIYAN_WORKSPACE_DIR"] = ${jsonQuote(workRoot.absolutePath)}
        os.environ["RAILWAY_RUNNER_SHARED_SECRET"] = "test_secret_token_v19"
        sys.path.insert(0, ${jsonQuote(tmpDir.absolutePath)})
        import railway_server as rw

        class _Req:
            headers = {"Authorization": "Bearer test_secret_token_v19"}
            args = {}
            _json = {}
            def get_json(self, **kw):
                return self._json

        req = _Req()
        rw.request = req
        rw.jsonify = lambda obj, *a: obj

        # 1. Verify _TunnelBroker coalesces consecutive data frames per connId and preserves close boundary
        tb = rw._TunnelBroker()
        tb.conns[7] = {"id": 7}
        tb._push_data(7, b"HELLO_")
        tb._push_data(7, b"WORLD")
        tb.outbox.append(("close", 7, None))
        tb.conns[8] = {"id": 8}
        tb._push_data(8, b"SECOND")
        evs = tb.poll_events(10)
        assert len(evs) == 3, f"Expected 3 coalesced frames, got {evs}"
        assert evs[0]["t"] == "data" and evs[0]["id"] == 7 and base64.b64decode(evs[0]["d"]) == b"HELLO_WORLD"
        assert evs[1]["t"] == "close" and evs[1]["id"] == 7
        assert evs[2]["t"] == "data" and evs[2]["id"] == 8 and base64.b64decode(evs[2]["d"]) == b"SECOND"

        # 2. Verify runtime file creation + subsequent read + complete workspace wipe on stop
        req._json = {
            "sessionId": "rt_io_1",
            "payloadB64": ${jsonQuote(payloadB64)},
            "payloadFileName": "rt.zip",
            "nowEpochMs": int(time.time() * 1000),
        }
        st = rw.session_start()
        assert st["ok"] is True, f"Start failed: {st}"
        lines = []
        after = 0
        for _ in range(30):
            req.args = {"sessionId": "rt_io_1", "after": str(after), "waitMs": "500"}
            lp = rw.session_logs()
            lines.extend(lp.get("lines") or [])
            after = lp.get("nextOffset", after)
            if any("CREATED_ROWS=2:TOK_1,TOK_2" in x for x in lines):
                break
        assert any("CREATED_ROWS=2:TOK_1,TOK_2" in x for x in lines), f"Runtime file I/O failed: {lines}"
        assert os.path.isfile(os.path.join(${jsonQuote(workRoot.absolutePath)}, "gen_tokens.txt"))

        req._json = {"sessionId": "rt_io_1"}
        sp = rw.session_stop()
        assert sp["ok"] is True and sp["cleaned"] is True
        assert list(rw.Path(${jsonQuote(workRoot.absolutePath)}).iterdir()) == [], "Stop must wipe runtime-created files too"
        print("RUNTIME_FILE_IO_AND_COALESCE_OK")
      """.trimIndent()
      val hf = File(tmpDir, "run_rt_test.py")
      hf.writeText(harness, Charsets.UTF_8)
      val proc = ProcessBuilder("python3", hf.absolutePath).redirectErrorStream(true).start()
      assertTrue("Runtime file I/O harness timed out", proc.waitFor(15, TimeUnit.SECONDS))
      val out = proc.inputStream.readBytes().toString(Charsets.UTF_8)
      assertEquals("Runtime file I/O harness failed:\n$out", 0, proc.exitValue())
      assertTrue(out.contains("RUNTIME_FILE_IO_AND_COALESCE_OK"))
    } finally {
      tmpDir.deleteRecursively()
    }
  }

  @Test
  fun `hardened stealth py lock adds integrity checksum and strips cipher globals without exposing keys`() {
    val locked = PyLockCipher.encryptToRailwayA9xScript(
      sourceText = "print('HARDENED_LOCK_OK')\n",
      originalFileName = "bot.py",
      validityDays = 1,
      iterations = 2_000,
    )
    assertTrue(PyLockCipher.isRailwayA9xScript(locked))
    assertTrue(locked.contains("_CK='"))
    assertTrue(locked.contains("_sy.gettrace() is not None"))
    assertTrue(locked.contains("PYTHONINSPECT"))
    assertTrue(locked.contains("_gl.pop(_k, None)"))
    val res = PyLockCipher.tryUnlockRailwayA9xScript(locked)
    assertTrue(res is PyLockCipher.A9xUnlockResult.Success)
  }

  private fun jsonQuote(value: String): String {
    val escaped = value
      .replace("\\", "\\\\")
      .replace("\"", "\\\"")
      .replace("\n", "\\n")
      .replace("\r", "\\r")
    return "\"$escaped\""
  }
}
