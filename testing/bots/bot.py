"""A tiny offline-mode Minecraft client (1.21.1 and 26.x) that joins the test server and runs commands.

Usage: python bot.py NAME [--stay SECONDS] [--repeat N] [--gap SECONDS] "command" ...
Commands are sent as the player, without the slash. It answers keep-alives and teleport
confirmations so the server keeps it online, and prints system chat lines it receives as JSON-ish text.
Only what the test needs; not a general client.
The server is at 127.0.0.1:25667 unless NE_PORT says otherwise. The version is asked from the server;
the packet numbers per version are in protocols.py.
"""
import argparse
import io
import socket
import struct
import threading
import time
import uuid
import zlib
import hashlib
import json
import os

from protocols import PROFILES

PORT = int(os.environ.get("NE_PORT", "25667"))


def varint(n):
    out = b""
    n &= 0xFFFFFFFF
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out += bytes([b | 0x80])
        else:
            return out + bytes([b])


def read_varint(stream):
    n = shift = 0
    while True:
        b = stream.read(1)
        if not b:
            raise ConnectionError("closed")
        b = b[0]
        n |= (b & 0x7F) << shift
        if not b & 0x80:
            break
        shift += 7
    if n & 0x80000000:
        n -= 1 << 32
    return n


def string(s):
    data = s.encode("utf-8")
    return varint(len(data)) + data


def offline_uuid(name):
    h = bytearray(hashlib.md5(("OfflinePlayer:" + name).encode()).digest())
    h[6] = (h[6] & 0x0F) | 0x30
    h[8] = (h[8] & 0x3F) | 0x80
    return uuid.UUID(bytes=bytes(h))


class SockReader:
    def __init__(self, sock):
        self.sock = sock

    def read(self, n):
        buf = b""
        while len(buf) < n:
            chunk = self.sock.recv(n - len(buf))
            if not chunk:
                return buf
            buf += chunk
        return buf


def server_protocol(host, port):
    """Ask the server which protocol it speaks (a status ping), unless NE_PROTOCOL is set."""
    if os.environ.get("NE_PROTOCOL"):
        return int(os.environ["NE_PROTOCOL"])
    with socket.create_connection((host, port), timeout=10) as s:
        def packet(pid, payload=b""):
            data = varint(pid) + payload
            s.sendall(varint(len(data)) + data)
        packet(0x00, varint(-1) + string(host) + struct.pack(">H", port) + varint(1))
        packet(0x00)
        r = SockReader(s)
        body = io.BytesIO(r.read(read_varint(r)))
        read_varint(body)
        text = body.read(read_varint(body)).decode("utf-8")
    return json.loads(text)["version"]["protocol"]


class Bot:
    def __init__(self, name, host="127.0.0.1", port=None):
        self.name = name
        self.host, self.port = host, port or PORT
        self.protocol = server_protocol(self.host, self.port)
        if self.protocol not in PROFILES:
            raise SystemExit(f"{name}: no packet numbers for protocol {self.protocol}; add them to protocols.py")
        self.p = PROFILES[self.protocol]
        self.sock = socket.create_connection((self.host, self.port), timeout=60)
        self.reader = SockReader(self.sock)
        self.threshold = -1
        self.state = "login"
        self.lock = threading.Lock()
        self.pos = [0.0, 0.0, 0.0]   # where the server last put the player
        self.rot = [0.0, 0.0]        # yaw, pitch
        self.alive = True
        self.chat = []

    def send(self, packet_id, payload=b""):
        data = varint(packet_id) + payload
        if self.threshold >= 0:
            if len(data) >= self.threshold:
                body = varint(len(data)) + zlib.compress(data)
            else:
                body = varint(0) + data
        else:
            body = data
        with self.lock:
            self.sock.sendall(varint(len(body)) + body)

    def receive(self):
        length = read_varint(self.reader)
        body = self.reader.read(length)
        stream = io.BytesIO(body)
        if self.threshold >= 0:
            data_length = read_varint(stream)
            rest = stream.read()
            data = zlib.decompress(rest) if data_length else rest
            stream = io.BytesIO(data)
        packet_id = read_varint(stream)
        return packet_id, stream.read()

    def join(self):
        p = self.p
        self.send(0x00, varint(self.protocol) + string(self.host) + struct.pack(">H", self.port) + varint(2))
        self.send(p["hello"], string(self.name) + offline_uuid(self.name).bytes)
        while True:
            pid, data = self.receive()
            if self.state == "login":
                if pid == p["login_compression"]:
                    self.threshold = read_varint(io.BytesIO(data))
                elif pid == p["login_finished"]:
                    self.send(p["login_acknowledged"])
                    self.state = "config"
                elif pid == p["custom_query"]:
                    msg_id = read_varint(io.BytesIO(data))
                    self.send(p["custom_query_answer"], varint(msg_id) + b"\x00")
                elif pid == p["login_disconnect"]:
                    raise SystemExit(self.name + " refused at login: " + data.decode("utf-8", "replace"))
            elif self.state == "config":
                if pid == p["c_select_known_packs"]:
                    # Known packs: echo back what the server offered.
                    self.send(p["s_select_known_packs"], data)
                elif pid == p["c_cfg_keep_alive"]:
                    self.send(p["s_cfg_keep_alive"], data)
                elif pid == p["c_ping"]:
                    self.send(p["s_pong"], data)
                elif p["c_code_of_conduct"] is not None and pid == p["c_code_of_conduct"]:
                    self.send(p["s_accept_code_of_conduct"])
                elif pid == p["c_finish_configuration"]:
                    self.send(p["s_finish_configuration"])
                    self.state = "play"
                    if p["s_player_loaded"] is not None:
                        self.send(p["s_player_loaded"])
                    return
                elif pid == p["c_cfg_disconnect"]:
                    raise SystemExit(self.name + " disconnected in configuration: " + data.decode("utf-8", "replace"))

    def confirm_teleport(self, data):
        """Answer a position sync; the teleport id is first on 26.x and last on 1.21.1.

        26.x: id, position (3 doubles), movement (3 doubles), yaw, pitch, then the relative flags
        (bit 0-2 x y z, bit 3 yaw, bit 4 pitch). 1.21.1: x y z, yaw, pitch, flags (byte), id.
        """
        s = io.BytesIO(data)
        if self.p["new_layout"]:
            teleport_id = read_varint(s)
            x, y, z, _, _, _ = struct.unpack(">dddddd", s.read(48))
            yaw, pitch, flags = struct.unpack(">ffi", s.read(12))
        else:
            x, y, z, yaw, pitch, flags = struct.unpack(">dddffb", s.read(33))
            teleport_id = read_varint(s)
        new = [x, y, z, yaw, pitch]
        old = self.pos + self.rot
        for i in range(5):
            if flags & (1 << i):
                new[i] += old[i]
        self.pos, self.rot = new[:3], new[3:]
        payload = varint(teleport_id)
        if self.p.get("accept_with_position"):
            payload += struct.pack(">dddff", *self.pos, *self.rot)
        self.send(self.p["s_accept_teleportation"], payload)

    def respawn_if_dead(self, data):
        """set_health starts with the health; at 0 or less, press Respawn."""
        if len(data) >= 4 and struct.unpack(">f", data[:4])[0] <= 0:
            self.send(self.p["s_client_command"], varint(0))

    def loop(self):
        try:
            while self.alive:
                pid, data = self.receive()
                p = self.p
                if pid == p["c_keep_alive"] and len(data) == 8:
                    self.send(p["s_keep_alive"], data)
                elif pid == p["c_player_position"]:
                    self.confirm_teleport(data)
                elif pid == p["c_set_health"]:
                    self.respawn_if_dead(data)
                elif pid == p["c_disconnect"]:
                    print(self.name + " was disconnected: " + data.decode("utf-8", "replace"))
                    self.alive = False
                elif pid == p["c_system_chat"]:
                    text = data.decode("utf-8", "replace")
                    self.chat.append(text)
        except (ConnectionError, OSError, zlib.error) as e:
            if self.alive:
                print(self.name + " connection ended: " + str(e))
            self.alive = False

    def command(self, text):
        self.send(self.p["s_chat_command"], string(text))

    def quit(self):
        self.alive = False
        try:
            self.sock.close()
        except OSError:
            pass


def main():
    p = argparse.ArgumentParser()
    p.add_argument("name")
    p.add_argument("commands", nargs="*")
    p.add_argument("--stay", type=float, default=3)
    p.add_argument("--repeat", type=int, default=1)
    p.add_argument("--gap", type=float, default=0.3)
    p.add_argument("--wait", type=float, default=2, help="seconds online before the first command")
    a = p.parse_args()
    bot = Bot(a.name)
    bot.join()
    threading.Thread(target=bot.loop, daemon=True).start()
    print(a.name + " joined")
    time.sleep(a.wait)
    for _ in range(a.repeat):
        for c in a.commands:
            if not bot.alive:
                break
            bot.command(c)
            time.sleep(a.gap)
    time.sleep(a.stay)
    for line in bot.chat:
        print(a.name + " got: " + line)
    bot.quit()


if __name__ == "__main__":
    main()
