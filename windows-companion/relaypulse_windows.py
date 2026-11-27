"""
RelayPulse Windows Companion — Dark Telemetry Console & WebSocket Relay Server
==============================================================================
Automatically starts a local WebSocket server on launch, broadcasts a LAN UDP
wake beacon (port 8766), sends START_PIPELINE to RelayPulse on Android as soon
as it connects, and streams every forwarded message in real time.
"""

from __future__ import annotations

import asyncio
import datetime
import json
import os
import queue
import socket
import sys
import threading
import time
import tkinter as tk
from pathlib import Path
from tkinter import messagebox, ttk
from typing import Any, Optional

try:
    import winsound
except ImportError:
    winsound = None

try:
    import websockets
except ImportError:
    print("Missing dependency 'websockets'. Run: pip install -r requirements.txt")
    sys.exit(1)

if getattr(sys, "frozen", False):
    APP_DIR = Path(sys.executable).resolve().parent
else:
    APP_DIR = Path(__file__).resolve().parent
CONFIG_PATH = APP_DIR / "config.json"
LOG_JSONL_PATH = APP_DIR / "received_messages.jsonl"
UDP_BEACON_PORT = 8766
WS_PATH = "/ws/mobile"

# Obsidian Slate Dark Telemetry Palette (matches RelayPulse Android)
BG_OBSIDIAN = "#0B0F14"
BG_CARBON = "#121821"
BG_ELEVATED = "#1A222E"
BORDER_SLATE = "#263244"
FG_INK = "#F1F5F9"
FG_MUTED = "#94A3B8"
EMERALD = "#10B981"
EMERALD_DARK = "#064E3B"
CYAN = "#38BDF8"
AMBER = "#F59E0B"
CORAL = "#EF4444"


def detect_local_ip() -> str:
    """Detects the primary LAN IPv4 address of this Windows machine."""
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("8.8.8.8", 80))
            return s.getsockname()[0]
    except OSError:
        try:
            return socket.gethostbyname(socket.gethostname())
        except OSError:
            return "127.0.0.1"


def load_config() -> dict[str, Any]:
    defaults = {
        "port": 8765,
        "auth_token": "",
        "sound_enabled": True,
        "auto_start_pipeline": True,
    }
    if CONFIG_PATH.exists():
        try:
            data = json.loads(CONFIG_PATH.read_text(encoding="utf-8"))
            defaults.update(data)
        except Exception:
            pass
    return defaults


def save_config(cfg: dict[str, Any]) -> None:
    try:
        CONFIG_PATH.write_text(json.dumps(cfg, indent=2), encoding="utf-8")
    except Exception:
        pass


def send_udp_startup_beacon(host_name: str, ws_port: int) -> None:
    """Broadcasts a lightweight UDP wake packet so Android exits backoff immediately."""
    payload = json.dumps(
        {
            "type": "windows_startup",
            "action": "START_PIPELINE",
            "host": host_name,
            "port": ws_port,
            "timestamp": int(time.time() * 1000),
        }
    ).encode("utf-8")

    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
            sock.settimeout(1.0)
            sock.sendto(payload, ("255.255.255.255", UDP_BEACON_PORT))
    except OSError:
        pass


class RelayWebSocketServer:
    """Background asyncio WebSocket server that auto-starts the mobile pipeline."""

    def __init__(self, ui_queue: "queue.Queue[tuple[str, Any]]") -> None:
        self.ui_queue = ui_queue
        self.host_name = socket.gethostname()
        self.loop: Optional[asyncio.AbstractEventLoop] = None
        self.thread: Optional[threading.Thread] = None
        self.server: Any = None
        self.clients: set[Any] = set()
        self.port: int = 8765
        self.auth_token: str = ""
        self.auto_start_pipeline: bool = True
        self._stop_event: Optional[asyncio.Event] = None

    def start(self, port: int, auth_token: str, auto_start_pipeline: bool = True) -> None:
        self.stop()
        self.port = port
        self.auth_token = auth_token.strip()
        self.auto_start_pipeline = auto_start_pipeline
        self.thread = threading.Thread(target=self._run_loop, daemon=True)
        self.thread.start()

    def stop(self) -> None:
        if self.loop and self.loop.is_running():
            fut = asyncio.run_coroutine_threadsafe(self._graceful_shutdown(), self.loop)
            try:
                fut.result(timeout=3.0)
            except Exception:
                pass
        if self.thread and self.thread.is_alive():
            self.thread.join(timeout=2.0)
        self.thread = None
        self.loop = None

    def send_command(self, action: str) -> None:
        if self.loop and self.loop.is_running():
            asyncio.run_coroutine_threadsafe(self._broadcast_command(action), self.loop)

    def broadcast_wake_beacon(self) -> None:
        threading.Thread(
            target=send_udp_startup_beacon,
            args=(self.host_name, self.port),
            daemon=True,
        ).start()
        self.ui_queue.put(("system", f"Sent LAN wake beacon (UDP :{UDP_BEACON_PORT})"))

    def _run_loop(self) -> None:
        self.loop = asyncio.new_event_loop()
        asyncio.set_event_loop(self.loop)
        self._stop_event = asyncio.Event()
        try:
            self.loop.run_until_complete(self._serve())
        except Exception as exc:
            self.ui_queue.put(("error", f"Server error: {exc}"))
        finally:
            self.loop.close()

    async def _serve(self) -> None:
        try:
            self.server = await websockets.serve(
                self._handle_client,
                "0.0.0.0",
                self.port,
                ping_interval=30,
                ping_timeout=20,
            )
        except Exception as exc:
            self.ui_queue.put(("error", f"Failed to bind port {self.port}: {exc}"))
            return

        self.ui_queue.put(("server_started", self.port))
        # Wake Android phone immediately on Windows startup
        self.broadcast_wake_beacon()

        assert self._stop_event is not None
        await self._stop_event.wait()

        self.server.close()
        await self.server.wait_closed()
        self.ui_queue.put(("server_stopped", None))

    async def _graceful_shutdown(self) -> None:
        await self._broadcast_command("STOP_PIPELINE")
        for ws in list(self.clients):
            try:
                await ws.close(code=1000, reason="Windows companion closing")
            except Exception:
                pass
        self.clients.clear()
        if self._stop_event:
            self._stop_event.set()

    async def _broadcast_command(self, action: str) -> None:
        frame = json.dumps(
            {
                "type": "command",
                "action": action,
                "host": self.host_name,
                "timestamp": int(time.time() * 1000),
            }
        )
        dead = []
        for ws in list(self.clients):
            try:
                await ws.send(frame)
            except Exception:
                dead.append(ws)
        for ws in dead:
            self.clients.discard(ws)

        if self.clients:
            self.ui_queue.put(("system", f"Dispatched {action} to {len(self.clients)} mobile client(s)"))

    def _extract_headers_and_path(self, websocket: Any, legacy_path: Optional[str]) -> tuple[Any, str]:
        request = getattr(websocket, "request", None)
        if request is not None:
            return request.headers, request.path
        headers = getattr(websocket, "request_headers", {})
        path = legacy_path or getattr(websocket, "path", "/")
        return headers, path

    async def _handle_client(self, websocket: Any, path: Optional[str] = None) -> None:
        headers, req_path = self._extract_headers_and_path(websocket, path)
        remote = getattr(websocket, "remote_address", ("unknown", 0))
        remote_ip = remote[0] if isinstance(remote, tuple) and remote else str(remote)

        if req_path and req_path != WS_PATH and not req_path.startswith(WS_PATH + "?"):
            self.ui_queue.put(("system", f"Rejected {remote_ip}: unexpected path {req_path}"))
            await websocket.close(code=1008, reason=f"Use {WS_PATH}")
            return

        if self.auth_token:
            auth_header = headers.get("Authorization", "") if hasattr(headers, "get") else ""
            expected = f"Bearer {self.auth_token}"
            if auth_header != expected:
                self.ui_queue.put(("error", f"Unauthorized connection attempt from {remote_ip}"))
                await websocket.close(code=1008, reason="Invalid Bearer token")
                return

        self.clients.add(websocket)
        self.ui_queue.put(("client_connected", {"ip": remote_ip, "count": len(self.clients)}))

        # Immediately send START_PIPELINE so mobile begins streaming right away
        if self.auto_start_pipeline:
            start_cmd = json.dumps(
                {
                    "type": "command",
                    "action": "START_PIPELINE",
                    "host": self.host_name,
                    "timestamp": int(time.time() * 1000),
                }
            )
            try:
                await websocket.send(start_cmd)
                self.ui_queue.put(("system", f"Sent START_PIPELINE to {remote_ip}"))
            except Exception:
                pass

        try:
            async for raw_message in websocket:
                if not isinstance(raw_message, str):
                    continue
                self._process_incoming_frame(raw_message, remote_ip)
        except Exception:
            pass
        finally:
            self.clients.discard(websocket)
            self.ui_queue.put(("client_disconnected", {"ip": remote_ip, "count": len(self.clients)}))

    def _process_incoming_frame(self, raw_message: str, remote_ip: str) -> None:
        try:
            data = json.loads(raw_message)
        except json.JSONDecodeError:
            self.ui_queue.put(("system", f"Non-JSON frame from {remote_ip}: {raw_message[:120]}"))
            return

        frame_type = data.get("type")
        if frame_type == "ack":
            action = data.get("action", "ACK")
            device = data.get("device", remote_ip)
            self.ui_queue.put(("ack", {"action": action, "device": device, "ip": remote_ip}))
            return

        # Standard forwarded message payload: {"app", "sender", "message", "timestamp"}
        entry = {
            "app": str(data.get("app", "Unknown")),
            "sender": str(data.get("sender", "Unknown")),
            "message": str(data.get("message", "")),
            "timestamp": int(data.get("timestamp", int(time.time() * 1000))),
            "raw": raw_message,
            "source_ip": remote_ip,
        }
        try:
            with LOG_JSONL_PATH.open("a", encoding="utf-8") as fh:
                fh.write(json.dumps(entry, ensure_ascii=False) + "\n")
        except OSError:
            pass
        self.ui_queue.put(("message", entry))


class RelayPulseWindowsApp:
    """Dark Telemetry Console GUI for Windows."""

    def __init__(self, root: tk.Tk) -> None:
        self.root = root
        self.config = load_config()
        self.local_ip = detect_local_ip()
        self.ui_queue: "queue.Queue[tuple[str, Any]]" = queue.Queue()
        self.server = RelayWebSocketServer(self.ui_queue)
        self.message_count = 0
        self.connected_device = "Waiting for mobile..."

        self.port_var = tk.StringVar(value=str(self.config.get("port", 8765)))
        self.token_var = tk.StringVar(value=str(self.config.get("auth_token", "")))
        self.sound_var = tk.BooleanVar(value=bool(self.config.get("sound_enabled", True)))
        self.url_var = tk.StringVar()

        self._configure_window()
        self._build_ui()
        self._update_endpoint_url()

        # Automatically start server + send START_PIPELINE on Windows app launch
        self._start_server()
        self.root.after(100, self._poll_queue)

    def _configure_window(self) -> None:
        self.root.title("RelayPulse — Windows Telemetry Receiver")
        self.root.geometry("860x640")
        self.root.minsize(720, 520)
        self.root.configure(bg=BG_OBSIDIAN)
        self.root.protocol("WM_DELETE_WINDOW", self._on_close)

        style = ttk.Style()
        try:
            style.theme_use("clam")
        except tk.TclError:
            pass
        style.configure("Dark.TFrame", background=BG_OBSIDIAN)
        style.configure("Card.TFrame", background=BG_CARBON)

    def _build_ui(self) -> None:
        container = tk.Frame(self.root, bg=BG_OBSIDIAN, padx=18, pady=14)
        container.pack(fill=tk.BOTH, expand=True)

        # Header Row
        header = tk.Frame(container, bg=BG_OBSIDIAN)
        header.pack(fill=tk.X, pady=(0, 12))

        title_col = tk.Frame(header, bg=BG_OBSIDIAN)
        title_col.pack(side=tk.LEFT)
        tk.Label(
            title_col,
            text="RelayPulse Desktop",
            font=("Segoe UI", 18, "bold"),
            fg=FG_INK,
            bg=BG_OBSIDIAN,
        ).pack(anchor="w")
        tk.Label(
            title_col,
            text="Auto-start WebSocket pipeline receiver for Android RelayPulse",
            font=("Consolas", 9),
            fg=FG_MUTED,
            bg=BG_OBSIDIAN,
        ).pack(anchor="w")

        self.status_badge = tk.Label(
            header,
            text="STARTING...",
            font=("Consolas", 10, "bold"),
            fg=BG_OBSIDIAN,
            bg=AMBER,
            padx=12,
            pady=5,
        )
        self.status_badge.pack(side=tk.RIGHT, anchor="center")

        # Endpoint & Pipeline Status Card
        status_card = tk.Frame(
            container,
            bg=BG_CARBON,
            highlightbackground=BORDER_SLATE,
            highlightthickness=1,
            padx=14,
            pady=12,
        )
        status_card.pack(fill=tk.X, pady=(0, 12))

        url_row = tk.Frame(status_card, bg=BG_CARBON)
        url_row.pack(fill=tk.X, pady=(0, 10))
        tk.Label(
            url_row,
            text="MOBILE ENDPOINT URL",
            font=("Consolas", 9, "bold"),
            fg=FG_MUTED,
            bg=BG_CARBON,
        ).pack(side=tk.LEFT)
        self.device_label = tk.Label(
            url_row,
            text="No mobile connected",
            font=("Consolas", 9),
            fg=CYAN,
            bg=BG_CARBON,
        )
        self.device_label.pack(side=tk.RIGHT)

        endpoint_bar = tk.Frame(status_card, bg=BG_CARBON)
        endpoint_bar.pack(fill=tk.X, pady=(0, 10))
        url_entry = tk.Entry(
            endpoint_bar,
            textvariable=self.url_var,
            state="readonly",
            readonlybackground=BG_OBSIDIAN,
            fg=EMERALD,
            font=("Consolas", 12, "bold"),
            relief=tk.FLAT,
            highlightbackground=BORDER_SLATE,
            highlightthickness=1,
        )
        url_entry.pack(side=tk.LEFT, fill=tk.X, expand=True, ipady=6, padx=(0, 8))

        tk.Button(
            endpoint_bar,
            text="Copy URL",
            command=self._copy_url,
            bg=BG_ELEVATED,
            fg=FG_INK,
            activebackground=BORDER_SLATE,
            activeforeground=FG_INK,
            font=("Segoe UI", 9, "bold"),
            relief=tk.FLAT,
            padx=14,
            pady=6,
            cursor="hand2",
        ).pack(side=tk.RIGHT)

        # Config Row (Port + Bearer Token + Restart)
        cfg_row = tk.Frame(status_card, bg=BG_CARBON)
        cfg_row.pack(fill=tk.X, pady=(0, 10))

        tk.Label(cfg_row, text="Port:", font=("Segoe UI", 9), fg=FG_MUTED, bg=BG_CARBON).pack(
            side=tk.LEFT, padx=(0, 6)
        )
        tk.Entry(
            cfg_row,
            textvariable=self.port_var,
            width=7,
            bg=BG_OBSIDIAN,
            fg=FG_INK,
            insertbackground=EMERALD,
            font=("Consolas", 10),
            relief=tk.FLAT,
            highlightbackground=BORDER_SLATE,
            highlightthickness=1,
        ).pack(side=tk.LEFT, ipady=4, padx=(0, 14))

        tk.Label(
            cfg_row, text="Bearer Token:", font=("Segoe UI", 9), fg=FG_MUTED, bg=BG_CARBON
        ).pack(side=tk.LEFT, padx=(0, 6))
        tk.Entry(
            cfg_row,
            textvariable=self.token_var,
            show="*",
            bg=BG_OBSIDIAN,
            fg=FG_INK,
            insertbackground=EMERALD,
            font=("Consolas", 10),
            relief=tk.FLAT,
            highlightbackground=BORDER_SLATE,
            highlightthickness=1,
        ).pack(side=tk.LEFT, fill=tk.X, expand=True, ipady=4, padx=(0, 10))

        tk.Button(
            cfg_row,
            text="Apply & Restart",
            command=self._apply_and_restart,
            bg=EMERALD,
            fg=BG_OBSIDIAN,
            activebackground="#059669",
            activeforeground=BG_OBSIDIAN,
            font=("Segoe UI", 9, "bold"),
            relief=tk.FLAT,
            padx=12,
            pady=5,
            cursor="hand2",
        ).pack(side=tk.RIGHT)

        # Pipeline Action Controls
        controls = tk.Frame(status_card, bg=BG_CARBON)
        controls.pack(fill=tk.X)

        self._make_action_btn(
            controls, "Send START Pipeline", lambda: self.server.send_command("START_PIPELINE"), EMERALD_DARK, EMERALD
        ).pack(side=tk.LEFT, padx=(0, 8))

        self._make_action_btn(
            controls, "Pause Pipeline", lambda: self.server.send_command("STOP_PIPELINE"), BG_ELEVATED, AMBER
        ).pack(side=tk.LEFT, padx=(0, 8))

        self._make_action_btn(
            controls, "Wake Mobile (LAN)", self.server.broadcast_wake_beacon, BG_ELEVATED, CYAN
        ).pack(side=tk.LEFT, padx=(0, 8))

        self._make_action_btn(
            controls, "Ping", lambda: self.server.send_command("PING"), BG_ELEVATED, FG_INK
        ).pack(side=tk.LEFT, padx=(0, 8))

        tk.Checkbutton(
            controls,
            text="Alert Beep",
            variable=self.sound_var,
            command=self._save_current_config,
            bg=BG_CARBON,
            fg=FG_MUTED,
            selectcolor=BG_OBSIDIAN,
            activebackground=BG_CARBON,
            activeforeground=FG_INK,
            font=("Segoe UI", 9),
        ).pack(side=tk.RIGHT)

        # Live Messages Feed Card
        feed_card = tk.Frame(
            container,
            bg=BG_CARBON,
            highlightbackground=BORDER_SLATE,
            highlightthickness=1,
            padx=14,
            pady=12,
        )
        feed_card.pack(fill=tk.BOTH, expand=True)

        feed_header = tk.Frame(feed_card, bg=BG_CARBON)
        feed_header.pack(fill=tk.X, pady=(0, 8))

        self.feed_title = tk.Label(
            feed_header,
            text="LIVE SHARED MESSAGES (0)",
            font=("Consolas", 10, "bold"),
            fg=FG_INK,
            bg=BG_CARBON,
        )
        self.feed_title.pack(side=tk.LEFT)

        tk.Button(
            feed_header,
            text="Clear Feed",
            command=self._clear_feed,
            bg=BG_ELEVATED,
            fg=FG_MUTED,
            activebackground=BORDER_SLATE,
            activeforeground=FG_INK,
            font=("Segoe UI", 8, "bold"),
            relief=tk.FLAT,
            padx=10,
            pady=3,
            cursor="hand2",
        ).pack(side=tk.RIGHT)

        text_frame = tk.Frame(feed_card, bg=BG_OBSIDIAN)
        text_frame.pack(fill=tk.BOTH, expand=True)

        scrollbar = tk.Scrollbar(text_frame)
        scrollbar.pack(side=tk.RIGHT, fill=tk.Y)

        self.log_text = tk.Text(
            text_frame,
            bg=BG_OBSIDIAN,
            fg=FG_INK,
            font=("Consolas", 10),
            wrap=tk.WORD,
            relief=tk.FLAT,
            padx=10,
            pady=8,
            yscrollcommand=scrollbar.set,
            state=tk.DISABLED,
        )
        self.log_text.pack(side=tk.LEFT, fill=tk.BOTH, expand=True)
        scrollbar.config(command=self.log_text.yview)

        self.log_text.tag_config("time", foreground=FG_MUTED)
        self.log_text.tag_config("app", foreground=CYAN, font=("Consolas", 10, "bold"))
        self.log_text.tag_config("sender", foreground=EMERALD, font=("Consolas", 10, "bold"))
        self.log_text.tag_config("msg", foreground=FG_INK)
        self.log_text.tag_config("sys", foreground=AMBER)
        self.log_text.tag_config("err", foreground=CORAL)

        # Footer
        tk.Label(
            container,
            text=f"Messages auto-saved to: {LOG_JSONL_PATH.name}   |   Protocol: {WS_PATH} + UDP :{UDP_BEACON_PORT}",
            font=("Consolas", 8),
            fg=FG_MUTED,
            bg=BG_OBSIDIAN,
        ).pack(anchor="w", pady=(8, 0))

    def _make_action_btn(
        self, parent: tk.Widget, text: str, cmd: Any, bg: str, fg: str
    ) -> tk.Button:
        return tk.Button(
            parent,
            text=text,
            command=cmd,
            bg=bg,
            fg=fg,
            activebackground=BORDER_SLATE,
            activeforeground=fg,
            font=("Segoe UI", 9, "bold"),
            relief=tk.FLAT,
            padx=10,
            pady=5,
            cursor="hand2",
        )

    def _update_endpoint_url(self) -> None:
        port = self.port_var.get().strip() or "8765"
        self.url_var.set(f"ws://{self.local_ip}:{port}{WS_PATH}")

    def _copy_url(self) -> None:
        self.root.clipboard_clear()
        self.root.clipboard_append(self.url_var.get())
        self._append_system(f"Copied {self.url_var.get()} to clipboard")

    def _save_current_config(self) -> int:
        try:
            port = int(self.port_var.get().strip())
            if not (1 <= port <= 65535):
                raise ValueError
        except ValueError:
            messagebox.showerror("Invalid Port", "Please enter a valid port number (1-65535).")
            port = 8765
            self.port_var.set("8765")

        self.config["port"] = port
        self.config["auth_token"] = self.token_var.get().strip()
        self.config["sound_enabled"] = self.sound_var.get()
        save_config(self.config)
        self._update_endpoint_url()
        return port

    def _start_server(self) -> None:
        port = self._save_current_config()
        self.server.start(
            port=port,
            auth_token=self.token_var.get().strip(),
            auto_start_pipeline=True,
        )

    def _apply_and_restart(self) -> None:
        self._append_system("Restarting WebSocket relay server with updated settings...")
        self._start_server()

    def _clear_feed(self) -> None:
        self.log_text.config(state=tk.NORMAL)
        self.log_text.delete("1.0", tk.END)
        self.log_text.config(state=tk.DISABLED)

    def _append_system(self, text: str, tag: str = "sys") -> None:
        now = datetime.datetime.now().strftime("%H:%M:%S")
        self.log_text.config(state=tk.NORMAL)
        self.log_text.insert(tk.END, f"[{now}] ", "time")
        self.log_text.insert(tk.END, f"{text}\n", tag)
        self.log_text.see(tk.END)
        self.log_text.config(state=tk.DISABLED)

    def _append_message(self, entry: dict[str, Any]) -> None:
        self.message_count += 1
        self.feed_title.config(text=f"LIVE SHARED MESSAGES ({self.message_count})")

        ts_sec = entry["timestamp"] / 1000.0
        ts_str = datetime.datetime.fromtimestamp(ts_sec).strftime("%H:%M:%S")

        self.log_text.config(state=tk.NORMAL)
        self.log_text.insert(tk.END, f"[{ts_str}] ", "time")
        self.log_text.insert(tk.END, f"[{entry['app']}] ", "app")
        self.log_text.insert(tk.END, f"{entry['sender']}: ", "sender")
        self.log_text.insert(tk.END, f"{entry['message']}\n", "msg")
        self.log_text.see(tk.END)
        self.log_text.config(state=tk.DISABLED)

        if self.sound_var.get() and winsound is not None:
            try:
                winsound.MessageBeep(winsound.MB_OK)
            except Exception:
                pass

    def _poll_queue(self) -> None:
        try:
            while True:
                event, payload = self.ui_queue.get_nowait()
                if event == "server_started":
                    self.status_badge.config(text="LISTENING", bg=CYAN, fg=BG_OBSIDIAN)
                    self._append_system(
                        f"Server ready on {self.url_var.get()} · Auto-START pipeline enabled"
                    )
                elif event == "server_stopped":
                    self.status_badge.config(text="STOPPED", bg=CORAL, fg=FG_INK)
                elif event == "client_connected":
                    self.status_badge.config(text="PIPELINE ACTIVE", bg=EMERALD, fg=BG_OBSIDIAN)
                    self.device_label.config(
                        text=f"Connected: {payload['ip']} ({payload['count']} active)", fg=EMERALD
                    )
                    self._append_system(f"Mobile connected from {payload['ip']}")
                elif event == "client_disconnected":
                    if payload["count"] == 0:
                        self.status_badge.config(text="LISTENING", bg=CYAN, fg=BG_OBSIDIAN)
                        self.device_label.config(text="No mobile connected", fg=FG_MUTED)
                    self._append_system(f"Mobile disconnected ({payload['ip']})")
                elif event == "ack":
                    action = payload["action"]
                    device = payload["device"]
                    if action == "PIPELINE_STARTED":
                        self.status_badge.config(text="PIPELINE ACTIVE", bg=EMERALD, fg=BG_OBSIDIAN)
                        self.device_label.config(text=f"Streaming: {device}", fg=EMERALD)
                    elif action == "PIPELINE_STOPPED":
                        self.status_badge.config(text="PAUSED", bg=AMBER, fg=BG_OBSIDIAN)
                        self.device_label.config(text=f"Paused: {device}", fg=AMBER)
                    self._append_system(f"Mobile ACK ({device}): {action}")
                elif event == "message":
                    self._append_message(payload)
                elif event == "system":
                    self._append_system(str(payload))
                elif event == "error":
                    self.status_badge.config(text="ERROR", bg=CORAL, fg=FG_INK)
                    self._append_system(str(payload), tag="err")
        except queue.Empty:
            pass

        self.root.after(100, self._poll_queue)

    def _on_close(self) -> None:
        self.server.stop()
        self.root.destroy()


def main() -> None:
    root = tk.Tk()
    RelayPulseWindowsApp(root)
    root.mainloop()


if __name__ == "__main__":
    main()
