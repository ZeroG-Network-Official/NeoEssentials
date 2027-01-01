"""Offline test player that can run commands, click menu slots, and right/left click blocks (1.21.1 and 26.x)."""
import io, struct, threading, time, zlib
from bot import Bot, read_varint, varint

def position(x, y, z):
    return struct.pack(">Q", ((x & 0x3FFFFFF) << 38) | ((z & 0x3FFFFFF) << 12) | (y & 0xFFF))


class Player(Bot):
    def __init__(self, name):
        super().__init__(name)
        self.container = None
        self.state_id = 0
        self.screens = 0
        self.seq = 0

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
                elif pid == p["c_open_screen"]:
                    self.container = read_varint(io.BytesIO(data))
                    self.screens += 1
                elif pid == p["c_container_set_content"]:
                    s = io.BytesIO(data)
                    cid = read_varint(s)
                    if cid == self.container:
                        self.state_id = read_varint(s)
                elif pid == p["c_system_chat"]:
                    self.chat.append("".join(ch for ch in data.decode("utf-8", "replace") if ch.isprintable()))
                elif pid == p["c_disconnect"]:
                    print(self.name, "was disconnected:", data.decode("utf-8", "replace"))
                    self.alive = False
        except (ConnectionError, OSError, zlib.error) as e:
            if self.alive:
                print(self.name, "connection ended:", e)
            self.alive = False

    def click(self, slot, button=0, mode=0):
        # No changed slots, and an empty carried item (same bytes on 1.21.1 and 26.x).
        payload = varint(self.container or 0) + varint(self.state_id) + struct.pack(">hb", slot, button) + varint(mode)
        payload += varint(0) + varint(0)
        self.send(self.p["s_container_click"], payload)

    def close(self):
        self.send(self.p["s_container_close"], varint(self.container or 0))

    def use(self, x, y, z, face=1):
        """Right click on a block (Use Item On)."""
        self.seq += 1
        flags = b"\x00\x00" if self.p["new_layout"] else b"\x00"  # inside, and on 26.x world border
        self.send(self.p["s_use_item_on"], varint(0) + position(x, y, z) + varint(face) + struct.pack(">fff", 0.5, 0.5, 0.5) + flags + varint(self.seq))

    def hit(self, x, y, z, face=1):
        """Left click on a block (start digging), then cancel, as a quick tap does."""
        self.seq += 1
        self.send(self.p["s_player_action"], varint(0) + position(x, y, z) + bytes([face]) + varint(self.seq))
        self.seq += 1
        self.send(self.p["s_player_action"], varint(1) + position(x, y, z) + bytes([face]) + varint(self.seq))

    def said(self, text):
        return [c for c in self.chat if text in c]


def online(name):
    p = Player(name)
    p.join()
    threading.Thread(target=p.loop, daemon=True).start()
    return p


def wait_screen(p, before, timeout=5):
    end = time.time() + timeout
    while p.screens == before and time.time() < end:
        time.sleep(0.05)
    time.sleep(0.3)
    return p.screens > before
