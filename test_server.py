import socket
import sys
import time

# --- CONFIGURATION (Must match your server start arguments) ---
SERVER_IP = '127.0.0.1'
SERVER_PORT = 8888
BOARD_WIDTH = 100
BOARD_HEIGHT = 100
NOTE_WIDTH = 10
NOTE_HEIGHT = 10
VALID_COLORS = ["red", "blue", "yellow"]

# ANSI Colors for output
GREEN = '\033[92m'
RED = '\033[91m'
RESET = '\033[0m'

def run_test():
    print(f"Connecting to {SERVER_IP}:{SERVER_PORT}...")
    
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        s.connect((SERVER_IP, SERVER_PORT))
        
        # Make socket stream file-like for easier reading line-by-line
        f = s.makefile('r', encoding='utf-8')
        
        # --- 1. TEST HANDSHAKE ---
        handshake = f.readline().strip()
        print(f"Server Handshake: {handshake}")
        
        expected_handshake_start = f"{BOARD_WIDTH} {BOARD_HEIGHT} {NOTE_WIDTH} {NOTE_HEIGHT}"
        if handshake.startswith(expected_handshake_start):
            print(f"[{GREEN}PASS{RESET}] Handshake Received")
        else:
            print(f"[{RED}FAIL{RESET}] Handshake mismatch. Expected start: '{expected_handshake_start}'")
            return

        # --- HELPER: Send & Receive ---
        def send_cmd(cmd):
            # print(f"Sending: {cmd}")
            s.sendall((cmd + "\n").encode('utf-8'))
            return f.readline().strip()

        # --- 2. TEST SETUP (CLEAR BOARD) ---
        resp = send_cmd("CLEAR")
        if resp == "OK":
            print(f"[{GREEN}PASS{RESET}] CLEAR command")
        else:
            print(f"[{RED}FAIL{RESET}] CLEAR failed: {resp}")

        # --- 3. TEST POST (Valid) ---
        # Post a Red note at 10,10
        resp = send_cmd(f"POST 10 10 red Hello World")
        if resp == "OK":
            print(f"[{GREEN}PASS{RESET}] POST valid note")
        else:
            print(f"[{RED}FAIL{RESET}] POST valid note failed: {resp}")

        # --- 4. TEST POST (Errors) ---
        # A. Out of Bounds (Negative)
        resp = send_cmd(f"POST -5 10 red Bad Coords")
        if "ERROR OUT_OF_BOUNDS" in resp:
            print(f"[{GREEN}PASS{RESET}] POST catch negative coords")
        else:
            print(f"[{RED}FAIL{RESET}] POST negative coords. Got: {resp}")

        # B. Bad Color
        resp = send_cmd(f"POST 20 20 purple Invalid Color")
        if "ERROR COLOR_NOT_SUPPORTED" in resp:
            print(f"[{GREEN}PASS{RESET}] POST catch bad color")
        else:
            print(f"[{RED}FAIL{RESET}] POST bad color. Got: {resp}")

        # --- 5. TEST PINNING ---
        # Pin the note at 10,10 (Valid)
        resp = send_cmd(f"PIN 15 15") # 15,15 is inside the 10,10 note (size 10x10 => 10-20 range)
        if resp == "OK":
            print(f"[{GREEN}PASS{RESET}] PIN valid note")
        else:
            print(f"[{RED}FAIL{RESET}] PIN valid note failed: {resp}")

        # Pin empty space (Invalid)
        resp = send_cmd(f"PIN 80 80")
        if "ERROR NOTE_NOT_FOUND" in resp:
            print(f"[{GREEN}PASS{RESET}] PIN empty space handled")
        else:
            print(f"[{RED}FAIL{RESET}] PIN empty space. Got: {resp}")

        # --- 6. TEST GET PINS ---
        s.sendall(b"GET PINS\n")
        header = f.readline().strip() # Should be PIN_COUNT <n>
        if "PIN_COUNT 1" in header:
             # Consume the pin line
            pin_line = f.readline().strip()
            print(f"[{GREEN}PASS{RESET}] GET PINS returned correct count")
        else:
            print(f"[{RED}FAIL{RESET}] GET PINS. Got header: {header}")

        # --- 7. TEST SHAKE (Keep Pinned) ---
        # Post unpinned note at 50,50
        send_cmd(f"POST 50 50 blue I will be shaken")
        
        # Shake board
        send_cmd("SHAKE")
        
        # Check if 50,50 is gone but 10,10 remains
        # We verify this by trying to PIN 50,50. If gone, it should error.
        resp = send_cmd("PIN 55 55")
        if "ERROR NOTE_NOT_FOUND" in resp:
             print(f"[{GREEN}PASS{RESET}] SHAKE removed unpinned note")
        else:
             print(f"[{RED}FAIL{RESET}] SHAKE failed. Unpinned note still exists.")

        # --- 8. DISCONNECT ---
        resp = send_cmd("DISCONNECT")
        if resp == "OK":
            print(f"[{GREEN}PASS{RESET}] DISCONNECT")
        else:
             print(f"[{RED}FAIL{RESET}] DISCONNECT failed: {resp}")

        s.close()

    except ConnectionRefusedError:
        print(f"[{RED}ERROR{RESET}] Could not connect. Is the server running?")
    except Exception as e:
        print(f"[{RED}ERROR{RESET}] Script crashed: {e}")

if __name__ == "__main__":
    run_test()
