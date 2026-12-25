#include <Arduino.h>
#include <WiFi.h>
#include <PubSubClient.h>
#include <ArduinoJson.h>
#include <DHT.h>
#include "room_config.h"

#if HAS_KEYPAD
#include <Keypad.h>
#endif

#if HAS_SERVO
#include <ESP32Servo.h>
#endif

#if HAS_LCD
#include <LiquidCrystal_I2C.h>
#endif

// ===================== NETWORK & MQTT =====================
constexpr char WIFI_SSID[] = "Wokwi-GUEST";
constexpr char WIFI_PASS[] = "";
constexpr char TB_MQTT_HOST[] = "host.wokwi.internal";
constexpr uint16_t TB_MQTT_PORT = 1883;

// ===================== COMMON HARDWARE PINS =====================
constexpr int PIN_DHT = 4;
constexpr int PIN_PIR = 27;
constexpr int PIN_LED_LIGHT = 2;
constexpr int PIN_LED_FAN = 16;

// ===================== OPTIONAL HARDWARE PINS =====================
#if HAS_DAYLIGHT_PWM
constexpr int PIN_LDR = 34;
constexpr int PWM_FREQ = 5000;
constexpr int PWM_RES_BITS = 8;
#endif

#if HAS_MQ2
constexpr int PIN_MQ2 = 35;
constexpr int GAS_DANGER_THRESHOLD = 2000;
#endif

#if HAS_SERVO
constexpr int PIN_SERVO = 13;
#endif

#if HAS_BUZZER
constexpr int PIN_BUZZER = 15;
#endif

#if HAS_KEYPAD
const byte ROWS = 4;
const byte COLS = 4;
char keys[ROWS][COLS] = {
    {'1', '2', '3', 'A'},
    {'4', '5', '6', 'B'},
    {'7', '8', '9', 'C'},
    {'*', '0', '#', 'D'}};
byte rowPins[ROWS] = {32, 33, 25, 26};
byte colPins[COLS] = {14, 18, 19, 23};
Keypad keypad = Keypad(makeKeymap(keys), rowPins, colPins, ROWS, COLS);
String pinBuffer = "";
#endif

// ===================== GLOBALS =====================
WiFiClient wifiClient;
PubSubClient mqtt(wifiClient);
DHT dht(PIN_DHT, DHT22);

#if HAS_SERVO
Servo doorServo;
bool doorLocked = true;
unsigned long doorAutoLockAt = 0;
#endif

#if HAS_LCD
LiquidCrystal_I2C lcd(0x27, 20, 4);
#endif

bool lightOn = false;
int lightPwmPct = 0;
bool fanOn = false;
bool manualOverride = false;
unsigned long manualOverrideUntil = 0;
bool nightMode = false;
bool emergencyLockdown = false;
bool privacyMode = false;
String sceneMode = "NORMAL";

float tempThreshold = TEMP_THRESHOLD;
unsigned long fanRuntimeSec = 0;
unsigned long lightRuntimeSec = 0;

// Non-blocking timers
unsigned long lastEdgeTickMs = 0;
unsigned long lastTelemetryTickMs = 0;
unsigned long lastRuntimeTickMs = 0;
unsigned long lastReconnectAttemptMs = 0;
unsigned long lastPirActiveMs = 0;
constexpr unsigned long INACTIVITY_SHUTOFF_MS = 600000UL; // 10 min

#if HAS_KEYPAD
unsigned long lastKeypadTickMs = 0;
unsigned long clientRpcCounter = 1;
#endif

#if HAS_BUZZER
unsigned long buzzerOffAt = 0;
#endif

bool wifiBeginCalled = false;
int lastPir = 0;
int lastLux = 0;
int lastGas = 0;
float lastTemp = 24.5f;
float lastHum = 55.0f;

// ===================== HELPERS =====================
void lcdPrintLine(int row, const String &text)
{
#if HAS_LCD
  lcd.setCursor(0, row);
  String padded = text;
  while (padded.length() < 20)
    padded += ' ';
  lcd.print(padded.substring(0, 20));
#else
  (void)row;
  (void)text;
#endif
}

void startBuzzer(int freq, unsigned long durationMs)
{
#if HAS_BUZZER
  tone(PIN_BUZZER, freq);
  buzzerOffAt = millis() + durationMs;
#else
  (void)freq;
  (void)durationMs;
#endif
}

#if HAS_DAYLIGHT_PWM
int computeDaylightPwmPct(int ldrRaw)
{
  int clamped = constrain(ldrRaw, 0, 4095);
  return map(clamped, 0, 4095, 100, 10);
}
#endif

void applyOutputs()
{
#if HAS_DAYLIGHT_PWM
  int effectivePct = lightOn ? constrain(lightPwmPct, 0, 100) : 0;
  ledcWrite(PIN_LED_LIGHT, map(effectivePct, 0, 100, 0, 255));
#else
  digitalWrite(PIN_LED_LIGHT, lightOn ? HIGH : LOW);
#endif

  digitalWrite(PIN_LED_FAN, fanOn ? HIGH : LOW);

#if HAS_SERVO
  doorServo.write((doorLocked && !emergencyLockdown) ? 90 : 0);
#endif
}

void publishClientAttributes()
{
  if (!mqtt.connected())
    return;
  JsonDocument doc;
  doc["room_code"] = ROOM_CODE;
  doc["light_on"] = lightOn;
  doc["light_pwm_pct"] = lightOn ? lightPwmPct : 0;
  doc["fan_on"] = fanOn;
  doc["manual_override"] = manualOverride;
  doc["critical_zone_247"] = IS_CRITICAL_247;
  doc["scene"] = sceneMode;
#if HAS_SERVO
  doc["door_locked"] = doorLocked && !emergencyLockdown;
  doc["emergency_lockdown"] = emergencyLockdown;
#endif
#if HAS_PRIVACY_SCENE
  doc["privacy_mode"] = privacyMode;
#endif
  doc["fw_version"] = "3.0.0-modular";

  String out;
  serializeJson(doc, out);
  mqtt.publish("v1/devices/me/attributes", out.c_str());
}

void publishTelemetryNow()
{
  if (!mqtt.connected())
    return;
  JsonDocument doc;
  doc["room_code"] = ROOM_CODE;
  doc["temp"] = round(lastTemp * 10.0f) / 10.0f;
  doc["hum"] = round(lastHum * 10.0f) / 10.0f;
  doc["pir"] = lastPir;
  doc["light_on"] = lightOn;
  doc["fan_on"] = fanOn;
  doc["fan_runtime_sec"] = fanRuntimeSec;
  doc["light_runtime_sec"] = lightRuntimeSec;

#if HAS_DAYLIGHT_PWM
  doc["lux"] = lastLux;
  doc["light_pwm_pct"] = lightOn ? lightPwmPct : 0;
#endif
#if HAS_MQ2
  doc["gas"] = lastGas;
#endif
#if HAS_SERVO
  doc["door_locked"] = doorLocked && !emergencyLockdown;
#endif
#if HAS_PRESENTATION_SCENE || HAS_PRIVACY_SCENE
  doc["scene"] = sceneMode;
#endif

  String out;
  serializeJson(doc, out);
  mqtt.publish("v1/devices/me/telemetry", out.c_str());
}

// ===================== RPC HANDLERS =====================
void handleServerRpc(const String &requestId, const JsonDocument &doc)
{
  String method = doc["method"] | "";
  JsonVariantConst params = doc["params"];
  JsonDocument resp;

#if HAS_PRIVACY_SCENE
  String callerRole = params["role"] | "ADMIN";
  if (privacyMode && method != "setScene" && (callerRole == "STAFF" || callerRole == "GUEST"))
  {
    resp["ok"] = false;
    resp["error"] = "Director privacy mode active";
    String respStr;
    serializeJson(resp, respStr);
    mqtt.publish(("v1/devices/me/rpc/response/" + requestId).c_str(), respStr.c_str());
    return;
  }
#endif

  if (method == "setLight")
  {
    lightOn = params["state"] | false;
#if HAS_DAYLIGHT_PWM
    if (params["brightness"].is<int>())
    {
      lightPwmPct = constrain(params["brightness"].as<int>(), 0, 100);
    }
    else
    {
      lightPwmPct = lightOn ? computeDaylightPwmPct(lastLux) : 0;
    }
#else
    lightPwmPct = lightOn ? 100 : 0;
#endif
    applyOutputs();
    publishClientAttributes();
    resp["light_on"] = lightOn;
    resp["light_pwm_pct"] = lightOn ? lightPwmPct : 0;
    resp["ok"] = true;
  }
  else if (method == "setFan")
  {
    fanOn = params["state"] | false;
    applyOutputs();
    publishClientAttributes();
    resp["fan_on"] = fanOn;
    resp["ok"] = true;
  }
  else if (method == "setManualOverride")
  {
    manualOverride = params["enabled"] | false;
    unsigned long durationSec = params["durationSec"] | 3600;
    manualOverrideUntil = manualOverride ? (millis() + durationSec * 1000UL) : 0;
    publishClientAttributes();
    lcdPrintLine(0, String(ROOM_CODE).substring(0, 14) + (manualOverride ? " [OVR]" : ""));
    resp["manual_override"] = manualOverride;
    resp["ok"] = true;
  }
#if HAS_SERVO
  else if (method == "setDoorLock")
  {
    doorLocked = params["locked"] | true;
    String reason = params["reason"] | "MANUAL";
    int autoLockSec = params["autoLockSec"] | 0;
    if (!doorLocked && reason == "FAIL_SAFE_EMERGENCY")
    {
      emergencyLockdown = true;
      doorAutoLockAt = 0;
      startBuzzer(2200, 1200);
      lcdPrintLine(2, "EMERGENCY UNLOCK!");
      lcdPrintLine(3, "EVACUATE NOW");
    }
    else
    {
      if (doorLocked)
        emergencyLockdown = false;
      doorAutoLockAt = (!doorLocked && autoLockSec > 0) ? (millis() + (unsigned long)autoLockSec * 1000UL) : 0;
      lcdPrintLine(3, doorLocked ? "Door: LOCKED" : "Door: UNLOCKED");
    }
    applyOutputs();
    publishClientAttributes();
    resp["door_locked"] = doorLocked && !emergencyLockdown;
    resp["ok"] = true;
  }
  else if (method == "unlockDoor")
  {
    int unlockSec = params["unlockSec"] | 5;
    doorLocked = false;
    doorAutoLockAt = millis() + (unsigned long)unlockSec * 1000UL;
    applyOutputs();
    publishClientAttributes();
    lcdPrintLine(3, "Door: UNLOCKED");
    resp["door_locked"] = false;
    resp["ok"] = true;
  }
  else if (method == "emergencyUnlock")
  {
    emergencyLockdown = params["active"] | true;
    doorLocked = !emergencyLockdown;
    doorAutoLockAt = 0;
    if (emergencyLockdown)
    {
      startBuzzer(2200, 1200);
      lcdPrintLine(2, "EMERGENCY UNLOCK!");
      lcdPrintLine(3, "EVACUATE NOW");
    }
    else
    {
      lcdPrintLine(3, "Door: LOCKED");
    }
    applyOutputs();
    publishClientAttributes();
    resp["emergency_lockdown"] = emergencyLockdown;
    resp["ok"] = true;
  }
#endif
  else if (method == "setScene")
  {
    sceneMode = params["scene"] | "NORMAL";
#if HAS_PRESENTATION_SCENE
    if (sceneMode == "PRESENTATION")
    {
      lightOn = true;
      lightPwmPct = 20;
      fanOn = true;
      lcdPrintLine(2, "DANG HOP -");
      lcdPrintLine(3, "KHONG LAM PHIEN");
    }
    else
#endif
#if HAS_PRIVACY_SCENE
    if (sceneMode == "PRIVACY")
    {
      privacyMode = true;
#if HAS_SERVO
      doorLocked = true;
      doorAutoLockAt = 0;
#endif
      lcdPrintLine(2, "CHE DO RIENG TU");
      lcdPrintLine(3, "Door: LOCKED");
    }
    else
#endif
    {
      sceneMode = "NORMAL";
      privacyMode = false;
      lcdPrintLine(2, "Scene: NORMAL");
#if HAS_SERVO
      lcdPrintLine(3, doorLocked ? "Door: LOCKED" : "Door: UNLOCKED");
#endif
    }
    applyOutputs();
    publishClientAttributes();
    resp["scene"] = sceneMode;
    resp["ok"] = true;
  }
  else
  {
    resp["error"] = "Unknown or unsupported method";
  }

  String respStr;
  serializeJson(resp, respStr);
  mqtt.publish(("v1/devices/me/rpc/response/" + requestId).c_str(), respStr.c_str());
}

#if HAS_KEYPAD
void handleClientRpcResponse(const JsonDocument &doc)
{
  bool granted = doc["granted"] | false;
  int unlockSec = doc["unlockSec"] | 5;
  String line3 = doc["lcdLine3"] | (granted ? "ACCESS GRANTED" : "ACCESS DENIED");
  String line4 = doc["lcdLine4"] | (granted ? "Welcome!" : "Security Alert");

  lcdPrintLine(2, line3);
  lcdPrintLine(3, line4);

  if (granted)
  {
#if HAS_SERVO
    doorLocked = false;
    doorAutoLockAt = millis() + (unsigned long)unlockSec * 1000UL;
#else
    (void)unlockSec;
#endif
    startBuzzer(1500, 160);
  }
  else
  {
    startBuzzer(380, 600);
  }
  applyOutputs();
  publishClientAttributes();
}

void sendValidatePinRpc(const String &pin)
{
  JsonDocument doc;
  doc["method"] = "validatePin";
  JsonObject params = doc["params"].to<JsonObject>();
  params["pin"] = pin;
  params["room"] = ROOM_CODE;

  String out;
  serializeJson(doc, out);
  mqtt.publish(("v1/devices/me/rpc/request/" + String(clientRpcCounter++)).c_str(), out.c_str());
  lcdPrintLine(2, "Checking PIN...");
}
#endif

void onMqttMessage(char *topic, byte *payload, unsigned int length)
{
  String topicStr(topic);
  JsonDocument doc;
  if (deserializeJson(doc, payload, length))
    return;

  if (topicStr.startsWith("v1/devices/me/rpc/request/"))
  {
    handleServerRpc(topicStr.substring(strlen("v1/devices/me/rpc/request/")), doc);
  }
#if HAS_KEYPAD
  else if (topicStr.startsWith("v1/devices/me/rpc/response/"))
  {
    handleClientRpcResponse(doc);
  }
#endif
  else if (topicStr == "v1/devices/me/attributes")
  {
    if (doc["manual_override"].is<bool>())
      manualOverride = doc["manual_override"];
    if (doc["temp_threshold"].is<float>())
      tempThreshold = doc["temp_threshold"];
    if (doc["night_mode"].is<bool>())
      nightMode = doc["night_mode"];
  }
}

void handleNonBlockingConnectivity(unsigned long now)
{
  if (WiFi.status() != WL_CONNECTED)
  {
    if (!wifiBeginCalled)
    {
      WiFi.begin(WIFI_SSID, WIFI_PASS);
      wifiBeginCalled = true;
    }
    return;
  }

  if (!mqtt.connected() && (now - lastReconnectAttemptMs >= 3000))
  {
    lastReconnectAttemptMs = now;
    String clientId = String("wokwi-") + ROOM_CODE;
    if (mqtt.connect(clientId.c_str(), TB_ACCESS_TOKEN, nullptr))
    {
      mqtt.subscribe("v1/devices/me/rpc/request/+");
#if HAS_KEYPAD
      mqtt.subscribe("v1/devices/me/rpc/response/+");
#endif
      mqtt.subscribe("v1/devices/me/attributes");
      mqtt.publish("v1/devices/me/attributes/request/1", "{\"sharedKeys\":\"manual_override,temp_threshold,night_mode\"}");
      publishClientAttributes();
      lcdPrintLine(0, String(ROOM_CODE).substring(0, 16) + " OK");
    }
  }
}

// ===================== SETUP & NON-BLOCKING LOOP =====================
void setup()
{
  Serial.begin(115200);
  pinMode(PIN_PIR, INPUT);
  pinMode(PIN_LED_FAN, OUTPUT);

#if HAS_DAYLIGHT_PWM
  ledcAttach(PIN_LED_LIGHT, PWM_FREQ, PWM_RES_BITS);
#else
  pinMode(PIN_LED_LIGHT, OUTPUT);
#endif

#if HAS_BUZZER
  pinMode(PIN_BUZZER, OUTPUT);
#endif

#if HAS_SERVO
  doorServo.attach(PIN_SERVO);
#endif

  dht.begin();
  applyOutputs();

#if HAS_LCD
  lcd.init();
  lcd.backlight();
  lcdPrintLine(0, ROOM_CODE);
  lcdPrintLine(1, ROOM_LABEL);
  lcdPrintLine(2, "Connecting...");
#if HAS_SERVO
  lcdPrintLine(3, "Door: LOCKED");
#endif
#endif

  mqtt.setServer(TB_MQTT_HOST, TB_MQTT_PORT);
  mqtt.setKeepAlive(15);
  mqtt.setBufferSize(2048);
  mqtt.setCallback(onMqttMessage);

  unsigned long now = millis();
  lastEdgeTickMs = now;
  lastTelemetryTickMs = now;
  lastRuntimeTickMs = now;
  lastPirActiveMs = now;
#if HAS_KEYPAD
  lastKeypadTickMs = now;
#endif
}

void loop()
{
  unsigned long now = millis();

  handleNonBlockingConnectivity(now);
  mqtt.loop();

#if HAS_BUZZER
  if (buzzerOffAt > 0 && now >= buzzerOffAt)
  {
    noTone(PIN_BUZZER);
    buzzerOffAt = 0;
  }
#endif

  // Predictive Maintenance counters (1000ms)
  if (now - lastRuntimeTickMs >= 1000)
  {
    unsigned long sec = (now - lastRuntimeTickMs) / 1000;
    lastRuntimeTickMs += sec * 1000;
    if (fanOn)
      fanRuntimeSec += sec;
    if (lightOn)
      lightRuntimeSec += sec;
  }

  // Manual override expiry
  if (manualOverride && manualOverrideUntil > 0 && now >= manualOverrideUntil)
  {
    manualOverride = false;
    manualOverrideUntil = 0;
    publishClientAttributes();
  }

#if HAS_KEYPAD
  // 1. Keypad & Door Lock State Machine (10ms tick)
  if (now - lastKeypadTickMs >= 10)
  {
    lastKeypadTickMs = now;
#if HAS_SERVO
    if (!doorLocked && !emergencyLockdown && doorAutoLockAt > 0 && now >= doorAutoLockAt)
    {
      doorLocked = true;
      doorAutoLockAt = 0;
      applyOutputs();
      publishClientAttributes();
      lcdPrintLine(3, "Door: LOCKED");
    }
#endif
    char key = keypad.getKey();
    if (key)
    {
      startBuzzer(1000, 35);
      if (key == '*')
      {
        pinBuffer = "";
        lcdPrintLine(2, "PIN cleared");
      }
      else if (key == '#')
      {
        if (pinBuffer.length() >= 4)
        {
          sendValidatePinRpc(pinBuffer);
        }
        else
        {
          lcdPrintLine(2, "PIN min 4 digits");
        }
        pinBuffer = "";
      }
      else if (pinBuffer.length() < 10)
      {
        pinBuffer += key;
        String masked = "PIN: ";
        for (size_t i = 0; i < pinBuffer.length(); i++)
          masked += '*';
        lcdPrintLine(2, masked);
      }
    }
  }
#elif HAS_SERVO
  if (!doorLocked && !emergencyLockdown && doorAutoLockAt > 0 && now >= doorAutoLockAt)
  {
    doorLocked = true;
    doorAutoLockAt = 0;
    applyOutputs();
    publishClientAttributes();
    lcdPrintLine(3, "Door: LOCKED");
  }
#endif

  // 2. Edge Fail-Safe, Night Mode & Daylight Harvesting (200ms tick)
  if (now - lastEdgeTickMs >= 200)
  {
    lastEdgeTickMs = now;
    lastPir = digitalRead(PIN_PIR);
    if (lastPir == 1)
    {
      lastPirActiveMs = now;
#if IS_CRITICAL_247
      if (nightMode)
      {
        startBuzzer(2000, 400);
        lcdPrintLine(2, "INTRUSION ALERT!");
      }
#endif
    }

#if HAS_MQ2
    lastGas = analogRead(PIN_MQ2);
    bool gasDanger = lastGas >= GAS_DANGER_THRESHOLD;
    if (gasDanger && !emergencyLockdown)
    {
      emergencyLockdown = true;
#if HAS_SERVO
      doorLocked = false;
      doorAutoLockAt = 0;
#endif
      fanOn = true;
      startBuzzer(2400, 1000);
      lcdPrintLine(2, "GAS DANGER! UNLOCK");
      lcdPrintLine(3, "EVACUATE NOW");
      applyOutputs();
      publishTelemetryNow();
      publishClientAttributes();
    }
    else if (!gasDanger && emergencyLockdown)
    {
      emergencyLockdown = false;
      applyOutputs();
      publishClientAttributes();
    }
#endif

#if HAS_DAYLIGHT_PWM
    lastLux = analogRead(PIN_LDR);
    if (!manualOverride && sceneMode != "PRESENTATION")
    {
      if (lastPir == 1)
      {
        lightOn = true;
        lightPwmPct = computeDaylightPwmPct(lastLux);
      }
      else if (!IS_CRITICAL_247 && (now - lastPirActiveMs >= INACTIVITY_SHUTOFF_MS))
      {
        lightOn = false;
        lightPwmPct = 0;
      }
      applyOutputs();
    }
#else
    if (!IS_CRITICAL_247 && !manualOverride && lastPir == 0 && (now - lastPirActiveMs >= INACTIVITY_SHUTOFF_MS))
    {
      lightOn = false;
      lightPwmPct = 0;
      fanOn = false;
      applyOutputs();
    }
#endif
  }

  // 3. Telemetry & Temperature Threshold Check (3000ms tick)
  if (now - lastTelemetryTickMs >= 3000)
  {
    lastTelemetryTickMs = now;
    float t = dht.readTemperature();
    float h = dht.readHumidity();
    if (!isnan(t))
      lastTemp = t;
    if (!isnan(h))
      lastHum = h;

    if (!manualOverride && sceneMode != "PRESENTATION" && lastTemp > tempThreshold)
    {
      fanOn = true;
      applyOutputs();
    }

    publishTelemetryNow();
    lcdPrintLine(1, "T:" + String(lastTemp, 1) + "C H:" + String(lastHum, 0) + "% PIR:" + String(lastPir));
  }
}
