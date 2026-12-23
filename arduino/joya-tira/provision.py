#!/usr/bin/env python3
"""Flash the ESP32-S3 on the USB and name it "Joya Bike NN".

    python provision.py --registry joya-bikes.csv --factory factory-4mb.bin

Needs pyserial and `pio run -e tira-s3` done first. A MAC already in the
registry keeps its number and its saved settings (only the app is written). A
new board gets the next number, and is only written if it holds the known
factory program; otherwise back it up and pass --overwrite.
"""
import argparse
import csv
import datetime
import glob
import os
import pathlib
import re
import subprocess
import sys
import time

import serial

HERE = pathlib.Path(__file__).resolve().parent
BUILD = HERE / ".pio/build/tira-s3"
BOOT_APP0 = pathlib.Path.home() / (
    ".platformio/packages/framework-arduinoespressif32/tools/partitions/boot_app0.bin")
FIELDS = ["number", "name", "mac", "firmware", "date"]
APP_START, APP_END = 0x10000, 0x150000  # the factory program, in the dump

ap = argparse.ArgumentParser()
ap.add_argument("--registry", required=True)
ap.add_argument("--factory", help="4MB dump of a board as it came")
ap.add_argument("--port")
ap.add_argument("--number", type=int, help="use this number for a new board")
ap.add_argument("--overwrite", action="store_true", help="flash whatever the board holds")
ap.add_argument("--check", action="store_true", help="only say what would be done")
ap.add_argument("--esptool", default=(sorted(glob.glob(os.path.expanduser(
    "~/Library/Arduino15/packages/esp32/tools/esptool_py/*/esptool"))) or ["esptool"])[-1])
args = ap.parse_args()

if not args.port:
    ports = glob.glob("/dev/cu.usbmodem*")
    if len(ports) != 1:
        sys.exit(f"Expected one board on the USB, found {ports or 'none'}")
    args.port = ports[0]


def esptool(*cmd, check=True):
    r = subprocess.run([args.esptool, "--chip", "esp32s3", "--port", args.port, *map(str, cmd)],
                       capture_output=True, text=True)
    if check and r.returncode:
        sys.exit(r.stdout[-800:] + r.stderr[-800:])
    return r


mac = re.search(r"MAC:\s+([0-9a-f:]{17})", esptool("read-mac").stdout).group(1)
reg = pathlib.Path(args.registry)
rows = list(csv.DictReader(reg.open())) if reg.exists() else []
row = next((r for r in rows if r["mac"] == mac), None)
known = row is not None
if known:
    number = int(row["number"])
else:
    used = {int(r["number"]) for r in rows}
    number = args.number or max(used, default=0) + 1
    if number in used:
        sys.exit(f"Number {number:02d} is taken")
name = f"Joya Bike {number:02d}"
print(f"{mac} -> {name} ({'known board, app only' if known else 'new board'})")

if not known and not args.overwrite:
    if not args.factory:
        sys.exit("New board: pass --factory, or back it up and pass --overwrite")
    part = pathlib.Path(args.factory).read_bytes()[APP_START:APP_END]
    tmp = reg.parent / ".factory-app.bin"
    tmp.write_bytes(part)
    same = esptool("verify-flash", hex(APP_START), tmp, check=False).returncode == 0
    tmp.unlink()
    if not same:
        sys.exit("The board does not hold the factory program: back it up first")
    print("Holds the factory program")
if args.check:
    sys.exit(0)

images = ["0x10000", BUILD / "firmware.bin"]
if not known:
    esptool("erase-region", "0x9000", "0x5000")  # settings of the previous program
    images = ["0x0", BUILD / "bootloader.bin", "0x8000", BUILD / "partitions.bin",
              "0xe000", BOOT_APP0] + images
out = esptool("write-flash", *images).stdout
if "Hash of data verified" not in out:
    sys.exit(out[-800:])
print("Flashed and verified")


def listen(seconds, until, send=None):
    """Read the serial port, riding out the USB port dropping on a reset."""
    text, end, port = "", time.time() + seconds, None
    while time.time() < end and until not in text:
        try:
            if port is None:
                port = serial.Serial(args.port, 115200, timeout=0.3)
                if send:
                    time.sleep(1)
                    port.write(send)
            text += port.read(512).decode(errors="replace")
        except (serial.SerialException, OSError):
            port = None
            time.sleep(0.3)
    if port:
        port.close()
    return text


time.sleep(2)
text = listen(15, f'Name is: "{name}"', f"\nname={name}\n".encode())
if f'Name is: "{name}"' not in text:
    sys.exit("The board did not take the name:\n" + text)
time.sleep(1)
esptool("run", check=False)  # reset: the name must come back from flash
text = listen(12, f'Remote: join "{name}"')
if f'Remote: join "{name}"' not in text:
    sys.exit("The name did not survive a reset:\n" + text)
print(f'Restarted as "{name}"')

commit = subprocess.run(["git", "-C", str(HERE), "describe", "--always", "--dirty"],
                        capture_output=True, text=True).stdout.strip()
entry = dict(number=f"{number:02d}", name=name, mac=mac, firmware=commit,
             date=datetime.date.today().isoformat())
rows = sorted([r for r in rows if r["mac"] != mac] + [entry], key=lambda r: int(r["number"]))
with reg.open("w", newline="") as f:
    w = csv.DictWriter(f, FIELDS)
    w.writeheader()
    w.writerows(rows)
print(f"Recorded in {reg}")
