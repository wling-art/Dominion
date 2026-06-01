#!/usr/bin/env python3
"""
Headless Minecraft client E2E test for 1.21.6 (protocol 771).
Based on PrismarineJS/minecraft-data packet ID mapping.

Key 1.21.6 protocol changes from 1.21.4 (protocol 769):
- Login: requires Login Acknowledged (0x03) after Login Success
- Play serverbound: chat_message 0x06→0x08, keep_alive 0x18→0x1b
- Play clientbound: system_chat 0x67→0x72
- Play chat_message: added acknowledged(buffer[3]) + checksum(u8) fields
- Config: ClientInformation needs particle_status field (1.21.5+)
- Config: KnownPacks is at 0x0e (clientbound), 0x07 (serverbound)
"""
import socket, struct, time, sys, json, zlib, traceback

# === 1.21.6 Protocol 771 Packet IDs ===
# Login phase
LOGIN_C_DISCONNECT = 0x00
LOGIN_C_SUCCESS = 0x02
LOGIN_C_COMPRESS = 0x03
LOGIN_C_PLUGIN_REQ = 0x04
LOGIN_C_COOKIE_REQ = 0x05
LOGIN_S_START = 0x00
LOGIN_S_ACK = 0x03
LOGIN_S_PLUGIN_RESP = 0x02

# Configuration phase
CFG_C_COOKIE_REQ = 0x00
CFG_C_PAYLOAD = 0x01
CFG_C_DISCONNECT = 0x02
CFG_C_FINISH = 0x03
CFG_C_KEEPALIVE = 0x04
CFG_C_PING = 0x05
CFG_C_REGISTRY = 0x07
CFG_C_KNOWNPACKS = 0x0e
CFG_S_SETTINGS = 0x00
CFG_S_FINISH = 0x03
CFG_S_KEEPALIVE = 0x04
CFG_S_PONG = 0x05
CFG_S_KNOWNPACKS = 0x07

# Play phase
PLAY_S_CHAT_MSG = 0x08
PLAY_S_KEEPALIVE = 0x1b
PLAY_C_KEEPALIVE = 0x26
PLAY_C_KICK = 0x1c
PLAY_C_SYS_CHAT = 0x72
PLAY_C_LOGIN = 0x2b


class MCClient:
    def __init__(self, host="127.0.0.1", port=25651, username="E2E_TestBot"):
        self.host = host; self.port = port; self.username = username
        self.sock = None; self.connected = False; self.compression_threshold = -1

    def connect(self):
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.sock.settimeout(15)
        self.sock.connect((self.host, self.port))
        self.connected = True

    def close(self):
        if self.sock:
            try: self.sock.close()
            except: pass
        self.connected = False

    def write_varint(self, value):
        result = b""; v = value
        while True:
            byte = v & 0x7F; v >>= 7
            if v != 0: byte |= 0x80
            result += struct.pack("B", byte)
            if v == 0: break
        return result

    def read_varint(self):
        result = shift = 0
        while True:
            byte = struct.unpack("B", self._recv(1))[0]
            result |= (byte & 0x7F) << shift; shift += 7
            if not (byte & 0x80): break
        return result

    def read_varint_from_data(self, data, idx=0):
        result = shift = 0
        while True:
            if idx >= len(data): break
            byte = data[idx]; idx += 1
            result |= (byte & 0x7F) << shift; shift += 7
            if not (byte & 0x80): break
        return result, idx

    def write_string(self, s):
        encoded = s.encode("utf-8")
        return self.write_varint(len(encoded)) + encoded

    def _recv(self, n):
        data = b""
        while len(data) < n:
            chunk = self.sock.recv(n - len(data))
            if not chunk: raise ConnectionError("closed")
            data += chunk
        return data

    def send_packet(self, packet_id, payload=b""):
        inner = self.write_varint(packet_id) + payload
        if self.compression_threshold >= 0:
            if len(inner) >= self.compression_threshold:
                data = self.write_varint(len(inner)) + zlib.compress(inner)
            else:
                data = self.write_varint(0) + inner
        else:
            data = inner
        self.sock.sendall(self.write_varint(len(data)) + data)

    def recv_packet(self):
        plen = self.read_varint()
        if self.compression_threshold >= 0:
            dlen = self.read_varint()
            vilen = len(self.write_varint(dlen))
            raw = self._recv(plen - vilen)
            data = zlib.decompress(raw) if dlen > 0 else raw
        else:
            data = self._recv(plen)
        pid, idx = self.read_varint_from_data(data, 0)
        return pid, data[idx:]

    def handshake(self):
        p = self.write_varint(771) + self.write_string(self.host) + struct.pack(">H", self.port) + self.write_varint(2)
        self.send_packet(0x00, p)

    def login(self):
        self.send_packet(LOGIN_S_START, self.write_string(self.username) + struct.pack(">QQ", 0, 0))
        deadline = time.time() + 60
        while time.time() < deadline:
            try:
                pid, data = self.recv_packet()
                if pid == LOGIN_C_COMPRESS:
                    t, _ = self.read_varint_from_data(data, 0)
                    self.compression_threshold = t
                    print(f"[LOGIN] Compression: {t}")
                elif pid == LOGIN_C_SUCCESS:
                    print(f"[LOGIN] Success")
                    self.send_packet(LOGIN_S_ACK)  # Login Acknowledged (required 1.20.2+)
                    return True
                elif pid == LOGIN_C_DISCONNECT:
                    print(f"[LOGIN] Disconnected")
                    return False
                elif pid == LOGIN_C_COOKIE_REQ:
                    pass  # Ignore cookie requests
                elif pid == LOGIN_C_PLUGIN_REQ:
                    msg_id, idx = self.read_varint_from_data(data, 0)
                    self.send_packet(LOGIN_S_PLUGIN_RESP, self.write_varint(msg_id) + struct.pack(">B", 0))
                else:
                    print(f"[LOGIN] Unknown 0x{pid:02x}")
            except socket.timeout: continue
        return False

    def handle_configuration(self):
        print("[CONFIG] Starting...")
        start = time.time(); cnt = 0; sent_ci = False; sent_kp = False
        while time.time() - start < 90:
            try:
                self.sock.settimeout(15)
                pid, data = self.recv_packet()
                cnt += 1

                if pid == CFG_C_DISCONNECT:
                    try:
                        rlen, ri = self.read_varint_from_data(data, 0)
                        reason = data[ri:ri+rlen].decode("utf-8")
                        print(f"[CONFIG] Disconnect: {reason}")
                    except: pass
                    return False

                # Send ClientInformation once
                if not sent_ci:
                    p = self.write_string("en_us")     # locale
                    p += struct.pack(">b", 12)          # view distance
                    p += self.write_varint(0)            # chat mode
                    p += struct.pack(">B", 1)            # chat colors
                    p += struct.pack(">B", 0x7F)         # skin parts
                    p += self.write_varint(1)            # main hand
                    p += struct.pack(">B", 0)            # text filtering
                    p += struct.pack(">B", 1)            # allows listing
                    p += self.write_varint(0)            # particle status (1.21.5+)
                    self.send_packet(CFG_S_SETTINGS, p)
                    sent_ci = True
                    print("[CONFIG] Sent ClientInformation")

                # Finish Configuration
                if pid == CFG_C_FINISH:
                    print(f"[CONFIG] Finish (after {cnt} pkts)")
                    self.send_packet(CFG_S_FINISH)
                    return True

                # KnownPacks (0x0e in 1.21.6)
                if not sent_kp and pid == CFG_C_KNOWNPACKS:
                    self.send_packet(CFG_S_KNOWNPACKS, self.write_varint(0))
                    sent_kp = True
                    print("[CONFIG] Sent KnownPacks response")

                # Keep Alive / Ping
                if pid == CFG_C_KEEPALIVE:
                    self.send_packet(CFG_S_KEEPALIVE, data)
                if pid == CFG_C_PING:
                    self.send_packet(CFG_S_PONG, data)

            except socket.timeout:
                print(f"[CONFIG] Timeout at {cnt} pkts")
                continue
            except ConnectionError as e:
                print(f"[CONFIG] Lost: {e}")
                return False
            except Exception as e:
                print(f"[CONFIG] Error: {e}")
                traceback.print_exc()
                return False

        print(f"[CONFIG] 90s timeout")
        return False

    def handle_play(self):
        print("[PLAY] Handling initial packets...")
        cnt = 0; start = time.time()
        while time.time() - start < 30:
            try:
                self.sock.settimeout(5)
                pid, data = self.recv_packet()
                cnt += 1
                if cnt <= 5:
                    print(f"[PLAY] 0x{pid:02x} ({len(data)}B)")
                # Keep Alive (server->client 0x26, respond with 0x1b)
                if pid == PLAY_C_KEEPALIVE:
                    self.send_packet(PLAY_S_KEEPALIVE, data)
                if cnt > 15: break
            except socket.timeout:
                if cnt > 0: break
                continue
            except ConnectionError: return False
        print(f"[PLAY] {cnt} packets")
        return True

    def send_chat(self, msg):
        # 1.21.6 chat_message format:
        # message(String), timestamp(i64), salt(i64), signature(option buffer[256]),
        # offset(VarInt), acknowledged(buffer[3]), checksum(u8)
        p = self.write_string(msg)                     # message
        p += struct.pack(">q", int(time.time()*1000))  # timestamp (i64)
        p += struct.pack(">q", 0)                      # salt (i64)
        p += struct.pack(">B", 0)                      # signature absent (Boolean=0)
        p += self.write_varint(0)                      # offset
        p += b'\x00' * 3                               # acknowledged (3 bytes)
        p += struct.pack(">B", 0)                      # checksum
        self.send_packet(PLAY_S_CHAT_MSG, p)

    def send_command(self, cmd):
        if not cmd.startswith("/"): cmd = "/" + cmd
        self.send_chat(cmd)

    def listen(self, duration=5):
        msgs = []; deadline = time.time() + duration
        while time.time() < deadline:
            try:
                self.sock.settimeout(max(0.5, deadline - time.time()))
                pid, data = self.recv_packet()
                # Keep Alive
                if pid == PLAY_C_KEEPALIVE:
                    self.send_packet(PLAY_S_KEEPALIVE, data); continue
                # System chat (0x72 in 1.21.6)
                if pid == PLAY_C_SYS_CHAT:
                    try:
                        slen, si = self.read_varint_from_data(data, 0)
                        if 0 < slen < 5000 and si+slen <= len(data):
                            text = data[si:si+slen].decode("utf-8")
                            if "{" in text:
                                try: text = self._extract_text(json.loads(text))
                                except: pass
                            if text and len(text) > 1:
                                msgs.append(text); print(f"  [MSG] {text}")
                    except: pass
                # Disconnect
                if pid == PLAY_C_KICK:
                    self.connected = False; break
            except socket.timeout: continue
            except ConnectionError: self.connected = False; break
            except: break
        return msgs

    def _extract_text(self, obj):
        if isinstance(obj, str): return obj
        if isinstance(obj, dict):
            t = obj.get("text", "")
            for e in obj.get("extra", []): t += self._extract_text(e)
            if "translate" in obj: t = obj["translate"]
            return t
        if isinstance(obj, list): return "".join(self._extract_text(i) for i in obj)
        return str(obj)


def main():
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 25651
    print(f"[E2E] Connecting to 127.0.0.1:{port}...")
    client = MCClient(port=port); results = {}
    try:
        client.connect(); client.handshake()
        if not client.login():
            results["login"] = False
        else:
            results["login"] = True
            if not client.handle_configuration():
                results["configuration"] = False
            else:
                results["configuration"] = True
                client.handle_play(); time.sleep(2)

                print("\n[E2E] Test 1: /dominion menu")
                client.send_command("dominion menu")
                msgs = client.listen(5)
                results["menu"] = client.connected

                if client.connected:
                    print("\n[E2E] Test 2: /dominion list")
                    client.send_command("dominion list")
                    msgs = client.listen(5)
                    results["list"] = client.connected

                if client.connected:
                    print("\n[E2E] Test 3: Stress (10x menu+list)")
                    for i in range(10):
                        if not client.connected: break
                        client.send_command("dominion menu"); time.sleep(1.5)
                        if not client.connected: break
                        client.send_command("dominion list"); time.sleep(1.5)
                        print(f"  Cycle {i+1}/10: connected={client.connected}")
                    results["stress_10x"] = client.connected

                if client.connected:
                    print("\n[E2E] Test 4: E2E plugin /test-packet-ui")
                    client.send_command("test-packet-ui 3")
                    msgs = client.listen(30)
                    results["e2e_ui"] = client.connected

                if client.connected:
                    print("\n[E2E] Test 5: E2E plugin /test-packet-list")
                    client.send_command("test-packet-list")
                    msgs = client.listen(10)
                    results["e2e_list"] = client.connected

                results["connected"] = client.connected
    except Exception as e:
        print(f"[E2E] ERROR: {e}"); traceback.print_exc(); results["error"] = str(e)
    finally:
        client.close()

    print("\n[E2E] === Results ===")
    for k, v in results.items(): print(f"  {k}: {'PASS' if v else 'FAIL'}")
    bv = [v for k,v in results.items() if isinstance(v, bool)]
    ok = all(bv) if bv else False
    print(f"\n[E2E] Overall: {'ALL PASS' if ok else 'SOME FAILED'}")
    return 0 if ok else 1

if __name__ == "__main__": sys.exit(main())
