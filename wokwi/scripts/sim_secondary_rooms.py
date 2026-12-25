"""
Lightweight MQTT Simulator for the 4 secondary Smart Office rooms:
  - ESP32-HRSales   (Room-5-HRSales)
  - ESP32-Director  (Room-6-Director)
  - ESP32-Private   (Room-7-Private)
  - ESP32-Pantry    (Room-8-Pantry)

Reads access tokens from D:\\Thingsboard\\wokwi\\tokens.json and connects to ThingsBoard MQTT (localhost:1883).
"""
import json
import os
import random
import signal
import sys
import time
import paho.mqtt.client as mqtt

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
TOKENS_PATH = os.path.join(os.path.dirname(SCRIPT_DIR), "tokens.json")
MQTT_HOST = os.environ.get("TB_MQTT_HOST", "127.0.0.1")
MQTT_PORT = int(os.environ.get("TB_MQTT_PORT", "1883"))

PRIMARY_DEVICES = [
    ("ESP32-Reception", {"base_temp": 24.2, "base_hum": 52.0, "base_lux": 520, "pir_prob": 0.90}),
    ("ESP32-Meeting",   {"base_temp": 23.6, "base_hum": 50.0, "base_lux": 460, "pir_prob": 0.60}),
    ("ESP32-Server",    {"base_temp": 20.8, "base_hum": 44.0, "base_lux": 220, "pir_prob": 0.10}),
    ("ESP32-Workspace", {"base_temp": 25.0, "base_hum": 55.0, "base_lux": 540, "pir_prob": 0.95}),
]

SECONDARY_DEVICES = [
    ("ESP32-HRSales",  {"base_temp": 24.8, "base_hum": 54.0, "base_lux": 480, "pir_prob": 0.85}),
    ("ESP32-Director", {"base_temp": 23.2, "base_hum": 50.0, "base_lux": 420, "pir_prob": 0.45}),
    ("ESP32-Private",  {"base_temp": 24.0, "base_hum": 53.0, "base_lux": 350, "pir_prob": 0.30}),
    ("ESP32-Pantry",   {"base_temp": 25.4, "base_hum": 58.0, "base_lux": 600, "pir_prob": 0.65}),
]


class RoomSimulator:
    def __init__(self, device_name: str, cfg: dict, profile: dict):
        self.device_name = device_name
        self.room_code = cfg["roomCode"]
        self.token = cfg["accessToken"]
        self.profile = profile
        self.state = {
            "light_pwm_pct": 75,
            "fan_on": False,
            "door_locked": True,
            "scene": "NORMAL",
            "manual_override": False,
            "fan_runtime_sec": 120,
            "light_runtime_sec": 340,
        }
        self.client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, client_id=f"sim-{device_name}")
        self.client.username_pw_set(self.token)
        self.client.on_connect = self.on_connect
        self.client.on_message = self.on_message

    def on_connect(self, client, userdata, flags, reason_code, properties=None):
        print(f"[{self.device_name} | {self.room_code}] Connected (rc={reason_code})")
        client.subscribe("v1/devices/me/rpc/request/+")
        client.subscribe("v1/devices/me/attributes")

    def on_message(self, client, userdata, msg):
        topic = msg.topic
        if not topic.startswith("v1/devices/me/rpc/request/"):
            return
        req_id = topic.split("/")[-1]
        try:
            rpc = json.loads(msg.payload.decode("utf-8"))
        except Exception:
            return
        method = rpc.get("method", "")
        params = rpc.get("params") or {}
        resp = {"ok": True}

        if method == "setLight":
            state = bool(params.get("state", False))
            self.state["light_pwm_pct"] = int(params.get("brightness", 80 if state else 0)) if state else 0
            resp["light_pwm_pct"] = self.state["light_pwm_pct"]
        elif method == "setFan":
            self.state["fan_on"] = bool(params.get("state", False))
            resp["fan_on"] = self.state["fan_on"]
        elif method == "setManualOverride":
            self.state["manual_override"] = bool(params.get("enabled", False))
            resp["manual_override"] = self.state["manual_override"]
        elif method == "unlockDoor":
            self.state["door_locked"] = False
            resp["door_locked"] = False
        elif method == "setDoorLock":
            self.state["door_locked"] = bool(params.get("locked", True))
            resp["door_locked"] = self.state["door_locked"]
        elif method == "emergencyUnlock":
            self.state["door_locked"] = False
            resp["emergency_lockdown"] = True
        elif method == "setScene":
            scene = params.get("scene", "NORMAL")
            self.state["scene"] = scene
            if scene == "PRESENTATION":
                self.state["light_pwm_pct"] = 20
                self.state["fan_on"] = True
            elif scene == "PRIVACY":
                self.state["door_locked"] = True
            resp["scene"] = scene

        print(f"[{self.device_name}] RPC {method} -> {resp}")
        client.publish(f"v1/devices/me/rpc/response/{req_id}", json.dumps(resp))

    def start(self):
        self.client.connect(MQTT_HOST, MQTT_PORT, keepalive=60)
        self.client.loop_start()

    def publish_telemetry(self):
        pir = 1 if random.random() < self.profile["pir_prob"] else 0
        if self.state["light_pwm_pct"] > 0:
            self.state["light_runtime_sec"] += 3
        if self.state["fan_on"]:
            self.state["fan_runtime_sec"] += 3

        payload = {
            "room_code": self.room_code,
            "temp": round(self.profile["base_temp"] + random.uniform(-0.8, 0.9), 1),
            "hum": round(self.profile["base_hum"] + random.uniform(-2.5, 2.5), 1),
            "lux": int(self.profile["base_lux"] + random.randint(-60, 80)),
            "gas": random.randint(140, 210),
            "pir": pir,
            "light_pwm_pct": self.state["light_pwm_pct"],
            "fan_on": self.state["fan_on"],
            "door_locked": self.state["door_locked"],
            "scene": self.state["scene"],
            "fan_runtime_sec": self.state["fan_runtime_sec"],
            "light_runtime_sec": self.state["light_runtime_sec"],
        }
        self.client.publish("v1/devices/me/telemetry", json.dumps(payload))

    def stop(self):
        self.client.loop_stop()
        self.client.disconnect()


def main():
    if not os.path.exists(TOKENS_PATH):
        print(f"ERROR: {TOKENS_PATH} not found. Run wokwi/scripts/provision_thingsboard.ps1 first.")
        sys.exit(1)

    with open(TOKENS_PATH, "r", encoding="utf-8-sig") as f:
        tokens = json.load(f)

    run_all = "--all" in sys.argv
    target_devices = (PRIMARY_DEVICES + SECONDARY_DEVICES) if run_all else SECONDARY_DEVICES

    sims = []
    for dev_name, profile in target_devices:
        if dev_name not in tokens:
            print(f"WARNING: {dev_name} missing in tokens.json, skipping.")
            continue
        sim = RoomSimulator(dev_name, tokens[dev_name], profile)
        sim.start()
        sims.append(sim)

    if not sims:
        print("No rooms started.")
        sys.exit(1)

    running = True

    def handle_sig(sig, frame):
        nonlocal running
        running = False

    signal.signal(signal.SIGINT, handle_sig)
    signal.signal(signal.SIGTERM, handle_sig)

    mode_label = "ALL 8" if run_all else f"{len(sims)} secondary"
    print(f"Simulating {mode_label} rooms -> {MQTT_HOST}:{MQTT_PORT} (Ctrl+C to stop)")
    try:
        while running:
            for sim in sims:
                sim.publish_telemetry()
            time.sleep(3)
    finally:
        for sim in sims:
            sim.stop()
        print("All secondary room simulators stopped.")


if __name__ == "__main__":
    main()
