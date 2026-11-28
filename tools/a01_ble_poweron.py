#!/usr/bin/env python3
"""OLYMPUS AIR A01 を BLE で電源オンする検証スクリプト。

OlympusCameraKit (olycamerakit.jar) と OA.Central の逆コンパイル結果から再構成した手順:
  1. サービス 0391D26E-... をアドバタイズしているデバイスをスキャン
  2. GATT 接続し、3つのキャラクタリスティックの通知を有効化
  3. ExecPwon (CID=15) を送信。Denied ならパスコード認証 (CID=12, OID=2) して再送
  4. 切断。A01 が起動し Wi-Fi アクセスポイントが立ち上がる

使い方:
  pip install bleak
  python3 a01_ble_poweron.py --scan
  python3 a01_ble_poweron.py [--name AIR-A01] [--address XX:XX:...] [--passcode 123456] [--prepare]
"""
import argparse
import asyncio
import sys

from bleak import BleakClient, BleakScanner

SERVICE_UUID = "0391d26e-625b-4736-b4da-3bb0910ecec5"
CMD_CHAR = "d15464da-de00-41d4-bec8-7c2b2cc8b2ee"   # コマンド書き込み / ACK 通知
RESP_CHAR = "59168c27-b5cd-40c7-9ee0-f5ec2e927346"  # 詳細レスポンス通知 / ACK 書き込み
PUSH_CHAR = "5f5248ff-d66b-40b8-a8cc-833bbf3226c3"  # カメラからのプッシュ通知 / ACK 書き込み

CID_SET_PASSWORD = 12   # OID=1: パスコード設定, OID=2: パスコード認証
CID_EXEC_PWON = 15      # パラメータ 1: 撮影準備して起動, 2: 通常起動
CID_GET_PASSWORD_ENABLE = 27

STATUS_NAMES = {0: "OK", 1: "OK(1)", 2: "Denied"}


def build_packet(seq: int, cid: int, oid: int, param: bytes = b"") -> bytes:
    """[01][seq][len][cid][01][oid][param...][sum][00]  sum = cid+1+oid+param の下位8bit"""
    app = bytes([cid, 1, oid]) + param
    return bytes([1, seq & 0xFF, len(app)]) + app + bytes([sum(app) & 0xFF, 0])


class A01Ble:
    def __init__(self, client: BleakClient, verbose: bool):
        self.c = client
        self.v = verbose
        self.seq = 1
        self.cmd_ack = asyncio.Queue()
        self.resp = asyncio.Queue()

    def log(self, *a):
        if self.v:
            print(*a)

    async def start(self):
        await self.c.start_notify(CMD_CHAR, lambda _, d: self.cmd_ack.put_nowait(bytes(d)))
        await self.c.start_notify(RESP_CHAR, lambda _, d: self.resp.put_nowait(bytes(d)))
        await self.c.start_notify(PUSH_CHAR, self._on_push)

    def _on_push(self, _, data: bytearray):
        data = bytes(data)
        self.log("push <-", data.hex(" "))
        if len(data) >= 2:
            asyncio.get_event_loop().create_task(
                self.c.write_gatt_char(PUSH_CHAR, bytes([2, data[1], 0, 0, 0]), response=True))

    async def request(self, cid: int, oid: int, param: bytes = b"", timeout: float = 15.0) -> bytes:
        seq = self.seq
        self.seq = (self.seq + 1) & 0xFF
        pkt = build_packet(seq, cid, oid, param)
        self.log("cmd  ->", pkt.hex(" "))
        await self.c.write_gatt_char(CMD_CHAR, pkt, response=True)
        ack = await asyncio.wait_for(self.cmd_ack.get(), 2.0)
        self.log("ack  <-", ack.hex(" "))
        if len(ack) < 2 or ack[0] != 5 or ack[1] != seq:
            raise RuntimeError(f"ACK が想定外です: {ack.hex(' ')}")
        resp = await asyncio.wait_for(self.resp.get(), timeout)
        self.log("resp <-", resp.hex(" "))
        n = resp[2] if len(resp) > 2 else 0
        ok = (len(resp) >= 4 + n and resp[0] == 4 and resp[3] == cid
              and resp[5] == oid and (sum(resp[3:3 + n]) & 0xFF) == resp[3 + n])
        await self.c.write_gatt_char(RESP_CHAR, bytes([2 if ok else 3, resp[1], 0, 0, 0]), response=True)
        if not ok:
            raise RuntimeError(f"レスポンスが壊れています: {resp.hex(' ')}")
        return resp  # resp[6] がステータス、resp[7:3+n] が内容


async def find_device(args):
    if args.address:
        return await BleakScanner.find_device_by_address(args.address, timeout=10)
    devices = await BleakScanner.discover(timeout=8, service_uuids=[SERVICE_UUID], return_adv=True)
    for dev, adv in devices.values():
        name = adv.local_name or dev.name or ""
        if args.scan:
            print(f"{dev.address}  name={name!r}  rssi={adv.rssi}")
        elif not args.name or args.name in name:
            return dev
    return None


async def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--scan", action="store_true", help="A01 を探して一覧表示するだけ")
    ap.add_argument("--name", help="BLE 名の一部 (OA.Central で設定した名前)")
    ap.add_argument("--address", help="BLE アドレス (macOS では UUID)")
    ap.add_argument("--passcode", help="6文字のパスコード (OA.Central で設定したもの)")
    ap.add_argument("--prepare", action="store_true", help="撮影準備モードで起動 (mode=1)")
    ap.add_argument("-v", "--verbose", action="store_true")
    args = ap.parse_args()

    dev = await find_device(args)
    if args.scan:
        return
    if dev is None:
        sys.exit("A01 が見つかりませんでした。電源オフ状態でも BLE は待ち受けているはずなので、距離や Bluetooth 設定を確認してください。")
    print(f"接続: {dev.address} {dev.name}")

    async with BleakClient(dev) as client:
        cam = A01Ble(client, args.verbose)
        await cam.start()
        try:
            r = await cam.request(CID_GET_PASSWORD_ENABLE, 1, timeout=10)
            print("パスコード保護:", "ON" if len(r) > 7 and r[7] == 1 else "OFF")
        except Exception as e:  # 取得できなくても電源オンは試す
            print("パスコード状態の取得に失敗:", e)

        mode = bytes([1 if args.prepare else 2])
        r = await cam.request(CID_EXEC_PWON, 1, mode)
        status = STATUS_NAMES.get(r[6], f"不明({r[6]})")
        if status == "Denied":
            if not args.passcode:
                sys.exit("パスコードが必要です。--passcode で指定してください。")
            r = await cam.request(CID_SET_PASSWORD, 2, args.passcode.encode())
            if r[6] != 0:
                sys.exit(f"パスコード認証に失敗しました (status={r[6]})")
            r = await cam.request(CID_EXEC_PWON, 1, mode)
            status = STATUS_NAMES.get(r[6], f"不明({r[6]})")
        print("電源オン結果:", status)


if __name__ == "__main__":
    asyncio.run(main())
