#!/usr/bin/env python3
"""
Minimal Minecraft headless client for E2E testing - 1.21.4 protocol (769).
Handles compression + configuration phase properly.
"""

import socket
import struct
import time
import sys
import json
import zlib
import traceback


class MCClient:
    def __init__(self, host="127.0.0.1", port=25599, username="E2E_TestBot"):
        self.host = host
        self.port = port
        self.username = username
        self.sock = None
        self.connected = False
        self.logged_in = False
        self.compression_threshold = -1

    def connect(self):
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.sock.settimeout(15)
        self.sock.connect((self.host, self.port))
        self.connected = True

    def close(self):
        if self.sock:
            try:
                self.sock.close()
            except:
                pass
        self.connected = False

    # ==================== VarInt ====================

    def write_varint(self, value):
        result = b""
        v = value
        while True:
            byte = v & 0x7F
            v >>= 7
            if v != 0:
                byte |= 0x80
            result += struct.pack("B", byte)
            if v == 0:
                break
        return result

    def read_varint(self):
        result = 0
        shift = 0
        while True:
            byte_data = self._recv(1)
            byte = struct.unpack("B", byte_data)[0]
            result |= (byte & 0x7F) << shift
            shift += 7
            if not (byte & 0x80):
                break
        return result

    def read_varint_from_data(self, data, idx=0):
        result = 0
        shift = 0
        while True:
            byte = data[idx]
            idx += 1
            result |= (byte & 0x7F) << shift
            shift += 7
            if not (byte & 0x80):
                break
        return result, idx

    def write_string(self, s):
        encoded = s.encode("utf-8")
        return self.write_varint(len(encoded)) + encoded

    def _recv(self, n):
        data = b""
        while len(data) < n:
            chunk = self.sock.recv(n - len(data))
            if not chunk:
                raise ConnectionError("Connection closed by peer")
            data += chunk
        return data

    # ==================== Packet I/O ====================

    def send_packet(self, packet_id, payload=b""):
        id_bytes = self.write_varint(packet_id)
        inner = id_bytes + payload

        if self.compression_threshold >= 0:
            if len(inner) >= self.compression_threshold:
                compressed = zlib.compress(inner)
                data = self.write_varint(len(inner)) + compressed
            else:
                data = self.write_varint(0) + inner
        else:
            data = inner

        self.sock.sendall(self.write_varint(len(data)) + data)

    def recv_packet(self):
        packet_length = self.read_varint()
        print(f"[WIRE] packet_length={packet_length}", file=sys.stderr)

        if self.compression_threshold >= 0:
            data_length = self.read_varint()
            vi_len = len(self.write_varint(data_length))
            remaining = packet_length - vi_len
            print(f"[WIRE] data_length={data_length}, vi_len={vi_len}, remaining={remaining}", file=sys.stderr)
            raw_data = self._recv(remaining)

            if data_length > 0:
                data = zlib.decompress(raw_data)
            else:
                data = raw_data
        else:
            data = self._recv(packet_length)

        pkt_id, idx = self.read_varint_from_data(data, 0)
        print(f"[WIRE] pkt_id=0x{pkt_id:02x}, payload={len(data)-idx} bytes", file=sys.stderr)
        return pkt_id, data[idx:]

    # ==================== Protocol ====================

    def handshake(self):
        protocol = 769  # 1.21.4
        payload = self.write_varint(protocol)
        payload += self.write_string(self.host)
        payload += struct.pack(">H", self.port)
        payload += self.write_varint(2)  # next state = login
        self.send_packet(0x00, payload)

    def login(self):
        """Send Login Start and handle Login sequence."""
        payload = self.write_string(self.username)
        payload += struct.pack(">QQ", 0, 0)  # UUID offline
        self.send_packet(0x00, payload)

        deadline = time.time() + 60
        while time.time() < deadline:
            try:
                pkt_id, data = self.recv_packet()

                if pkt_id == 0x03:  # Set Compression
                    threshold, _ = self.read_varint_from_data(data, 0)
                    self.compression_threshold = threshold
                    print(f"[CLIENT] Compression enabled: threshold={threshold}")
                    continue

                if pkt_id == 0x02:  # Login Success
                    uuid_bytes = data[:16]
                    uuid_hex = uuid_bytes.hex()
                    name_len, idx = self.read_varint_from_data(data, 16)
                    name = data[idx:idx+name_len].decode("utf-8")
                    print(f"[CLIENT] Login success: {name} ({uuid_hex})")
                    self.logged_in = True
                    return True

                if pkt_id == 0x00:  # Disconnect
                    try:
                        reason_len, ridx = self.read_varint_from_data(data, 0)
                        reason = data[ridx:ridx+reason_len].decode("utf-8")
                        print(f"[CLIENT] Disconnected: {reason}")
                    except:
                        print(f"[CLIENT] Disconnected (could not parse reason)")
                    return False

                print(f"[CLIENT] Login: unexpected packet 0x{pkt_id:02x}")

            except socket.timeout:
                continue
        print("[CLIENT] Login timeout")
        return False

    def handle_configuration(self):
        """Handle configuration phase for 1.21.4 (protocol 769).

        Server -> Client config packets (1.21.4):
          0x00 = Cookie Request
          0x01 = Plugin Message (brand, etc.)
          0x02 = Disconnect
          0x03 = Finish Configuration
          0x04 = Keep Alive
          0x05 = Ping
          0x06 = Registry Data (codec tags)
          0x07 = Remove Resource Pack
          0x08 = Add Resource Pack
          0x09 = Feature Flags
          0x0A = Tags
          0x0B = Custom Report Details
          0x0C = Server Links
          0x0D = Clear Dialog
          0x0E = Known Packs (MC 1.21.4 specific)

        Client -> Server config packets:
          0x00 = Client Information
          0x01 = Cookie Response
          0x02 = Plugin Message
          0x03 = Finish Configuration (ACK)
          0x04 = Keep Alive
          0x05 = Pong
          0x06 = Resource Pack Response
          0x07 = Known Packs
          0x08 = Custom Report Details
          0x09 = Server Links
        """
        print("[CLIENT] Handling configuration phase...")
        start = time.time()
        packet_count = 0

        while time.time() - start < 60:
            try:
                self.sock.settimeout(10)
                pkt_id, data = self.recv_packet()
                packet_count += 1

                if packet_count <= 30:
                    print(f"[CLIENT] Config #{packet_count}: 0x{pkt_id:02x} ({len(data)} bytes)")

                if pkt_id == 0x02:  # Disconnect
                    try:
                        reason_len, ridx = self.read_varint_from_data(data, 0)
                        reason = data[ridx:ridx+reason_len].decode("utf-8")
                        print(f"[CLIENT] Config disconnect: {reason}")
                    except:
                        pass
                    return False

                elif pkt_id == 0x03:  # Finish Configuration
                    print(f"[CLIENT] Server sent Finish Configuration (after {packet_count} packets)")
                    self.send_packet(0x03)  # ACK
                    return True

                elif pkt_id == 0x0E:  # Known Packs (1.21.4 server->client)
                    # Respond with empty known packs (client->server 0x07)
                    self.send_packet(0x07, self.write_varint(0))
                    if packet_count <= 30:
                        print("[CLIENT] Sent Known Packs response")

                elif pkt_id == 0x04:  # Keep Alive
                    # Echo back the keep alive
                    self.send_packet(0x04, data)
                    if packet_count <= 30:
                        print("[CLIENT] Responded to Keep Alive")

                elif pkt_id == 0x05:  # Ping
                    self.send_packet(0x05, data)
                    if packet_count <= 30:
                        print("[CLIENT] Responded to Ping")

                # All other packets consumed silently
                if packet_count % 100 == 0:
                    print(f"[CLIENT] Config: {packet_count} packets processed...")

            except socket.timeout:
                continue
            except ConnectionError as e:
                print(f"[CLIENT] Connection lost during configuration: {e}")
                return False
            except Exception as e:
                print(f"[CLIENT] Error during config: {e}")
                traceback.print_exc()
                return False

        print(f"[CLIENT] Configuration timeout ({packet_count} packets)")
        return False

    def handle_initial_play(self):
        """Handle the initial play phase packets after config."""
        print("[CLIENT] Handling initial play packets...")
        start = time.time()
        packet_count = 0

        while time.time() - start < 30:
            try:
                self.sock.settimeout(5)
                pkt_id, data = self.recv_packet()
                packet_count += 1

                if packet_count <= 5:
                    print(f"[CLIENT] Play packet 0x{pkt_id:02x} ({len(data)} bytes)")

                # Respond to keep alive in play phase
                if pkt_id == 0x26:  # Keep Alive (server->client, 1.21.4)
                    self.send_packet(0x18, data)  # Keep Alive response
                    if packet_count <= 5:
                        print("[CLIENT] Responded to Play Keep Alive")

                if packet_count > 10:
                    break

            except socket.timeout:
                if packet_count > 0:
                    break
                continue
            except ConnectionError:
                print("[CLIENT] Connection lost during play init")
                return False

        print(f"[CLIENT] Received {packet_count} play packets")
        return True

    def send_chat(self, message):
        """Send chat message (1.21.4: 0x06)."""
        payload = self.write_string(message)
        payload += struct.pack(">Q", int(time.time() * 1000))
        payload += struct.pack(">Q", 0)
        payload += struct.pack(">B", 0)
        payload += self.write_varint(0)
        payload += struct.pack(">B", 0)
        self.send_packet(0x06, payload)

    def send_command(self, command):
        if not command.startswith("/"):
            command = "/" + command
        self.send_chat(command)

    def listen_for_messages(self, duration=5):
        """Listen for chat/system messages."""
        messages = []
        deadline = time.time() + duration
        while time.time() < deadline:
            try:
                self.sock.settimeout(max(0.5, deadline - time.time()))
                pkt_id, data = self.recv_packet()

                # Respond to keep alive
                if pkt_id == 0x26:  # Keep Alive (1.21.4)
                    self.send_packet(0x18, data)
                    continue

                # System chat message (1.21.4: 0x67)
                # Disguised chat (1.21.4: 0x69)
                if pkt_id in (0x67, 0x69):
                    try:
                        str_len, idx = self.read_varint_from_data(data, 0)
                        if 0 < str_len < 1000 and idx + str_len <= len(data):
                            text = data[idx:idx+str_len].decode("utf-8")
                            if "{" in text:
                                try:
                                    obj = json.loads(text)
                                    text = self._extract_text(obj)
                                except:
                                    pass
                            if text and len(text) > 1:
                                messages.append(text)
                                print(f"  [MSG] {text}")
                    except:
                        pass

                # Check for disconnect
                if pkt_id == 0x1C:  # Disconnect (play 1.21.4)
                    try:
                        reason_len, ridx = self.read_varint_from_data(data, 0)
                        reason = data[ridx:ridx+reason_len].decode("utf-8")
                        print(f"  [DISCONNECT] {reason}")
                        self.connected = False
                    except:
                        pass
                    break

            except socket.timeout:
                continue
            except ConnectionError:
                self.connected = False
                break
            except Exception as e:
                if "timed out" not in str(e).lower():
                    print(f"  [ERR] {e}")
                break
        return messages

    def _extract_text(self, obj):
        if isinstance(obj, str):
            return obj
        if isinstance(obj, dict):
            text = obj.get("text", "")
            for extra in obj.get("extra", []):
                text += self._extract_text(extra)
            if "translate" in obj:
                text = obj["translate"]
            return text
        if isinstance(obj, list):
            return "".join(self._extract_text(item) for item in obj)
        return str(obj)


def main():
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 25599
    print(f"[E2E] Connecting to 127.0.0.1:{port}...")

    client = MCClient(port=port)
    results = {}

    try:
        client.connect()
        print("[E2E] Connected. Performing handshake...")
        client.handshake()

        print("[E2E] Logging in...")
        if not client.login():
            results["login"] = False
            print("[E2E] LOGIN FAILED")
        else:
            results["login"] = True

            if not client.handle_configuration():
                results["configuration"] = False
                print("[E2E] CONFIGURATION FAILED")
            else:
                results["configuration"] = True
                print("[E2E] Configuration complete!")

                client.handle_initial_play()
                time.sleep(2)

                # Test 1: dominion menu
                print("\n[E2E] === Test 1: /dominion menu ===")
                client.send_command("dominion menu")
                msgs = client.listen_for_messages(5)
                results["menu_open"] = client.connected
                print(f"  Connected: {client.connected}")

                # Test 2: dominion list
                if client.connected:
                    print("\n[E2E] === Test 2: /dominion list ===")
                    client.send_command("dominion list")
                    msgs = client.listen_for_messages(5)
                    results["list_open"] = client.connected
                    print(f"  Connected: {client.connected}")

                # Test 3: Stress test
                if client.connected:
                    print("\n[E2E] === Test 3: Stress test (5 cycles) ===")
                    for i in range(5):
                        client.send_command("dominion menu")
                        time.sleep(2)
                        if not client.connected:
                            break
                        client.send_command("dominion list")
                        time.sleep(2)
                        if not client.connected:
                            break
                    results["stress_5_cycles"] = client.connected
                    print(f"  Connected: {client.connected}")

                # Test 4: E2E plugin commands
                if client.connected:
                    print("\n[E2E] === Test 4: /test-packet-ui ===")
                    client.send_command("test-packet-ui 3")
                    msgs = client.listen_for_messages(30)
                    results["e2e_plugin_ui"] = client.connected
                    print(f"  Connected: {client.connected}")

                    if client.connected:
                        print("\n[E2E] === Test 5: /test-packet-list ===")
                        client.send_command("test-packet-list")
                        msgs = client.listen_for_messages(10)
                        results["e2e_plugin_list"] = client.connected
                        print(f"  Connected: {client.connected}")

                results["still_connected"] = client.connected

    except Exception as e:
        print(f"[E2E] ERROR: {e}")
        traceback.print_exc()
        results["error"] = str(e)
    finally:
        client.close()

    print("\n[E2E] === Results ===")
    for k, v in results.items():
        status = "PASS" if v else "FAIL"
        print(f"  {k}: {status}")

    bool_results = [v for k, v in results.items() if isinstance(v, bool)]
    all_pass = all(bool_results) if bool_results else False
    print(f"\n[E2E] Overall: {'ALL PASS' if all_pass else 'SOME FAILED'}")
    return 0 if all_pass else 1


if __name__ == "__main__":
    sys.exit(main())
