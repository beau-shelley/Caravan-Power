# Protocol reference

All clients use the same JSON messages:
- the touchscreen, over RS485;
- the local web page, over a WebSocket on port 81 or `POST /api/cmd`;
- the cloud dashboard, over MQTT `caravan/<id>/cmd`.

## Transport details

**RS485** (115200 8N1) carries one JSON document per line, followed by `*HH\n`, where `HH` is the XOR of the JSON bytes. The hub is bus master:
- every 1 s it sends a `state` frame;
- every 100 ms it sends `{"t":"p"}` (a poll), or a level reading (`{"t":"lvl"}`) while the level sensor is online.

The display transmits only immediately after a hub frame ends, so the half-duplex bus never collides.

**Local WebSocket:** the browser first fetches `GET /api/token` (behind HTTP Basic auth), then sends `{"c":"auth","tok":"…"}`.

**MQTT:** add `"rid":"x"` to a command and the reply on `resp` echoes it.

## State (`{"t":"state", …}`)

| Key | Meaning |
|---|---|
| `ts`, `tz` | unix time, local UTC offset (s) |
| `bat` | `on`, `src` (1 shunt, 2 BMPRO), `v`, `a` (+charge), `soc`, `ttg` (min, -1 idle), `sa` solar A, `ca` BMPRO charger A (its solar + DC-DC), `aca` mains chargers A (inferred, 0 unless bulk), `acon` mains bulk charging detected (debounced), `chg` total charge A incl. mains, `load` load A |
| `sol[2]` | `on`, `pv` V (-1 when not available, i.e. over Bluetooth), `w` W, `bv`, `ba`, `cs` (VE.Direct charge state), `err`, `yt` kWh today, `mx` peak W today, `ytot` |
| `tmp[3]` | inside, outside, fridge: `on`, `c`, `lo`, `hi` (today), `b` sensor battery % (Bluetooth, if reported) |
| `tank[3]` | `on`, `p` % |
| `pump[2]` | `on`, `sn` sensed, `lk` dry-run lockout, `rt` run seconds |
| `inv` | `on`, `ac` (240 V present) |
| `ac` | `on`, `pre` preset index |
| `htr` | diesel heater, only present once one is set up: `ln` link (1 Bluetooth, 2 433 MHz), `on` status heard recently, `ph` phase (0 off, 1 heating up, 2 running, 3 cooling down), `md` mode (0 thermostat, 1 power level), `st` set °C (8-36), `lv` power level (1-10). Bluetooth only, while `on`: `cab` cabin °C, `hx` heat exchanger °C, `v` supply V, `err` (0 none, 1-10 = E-01..E-10) |
| `alerts[]` | `id`, `sev` (0 info, 1 warn, 2 alarm), `ack`, `since`, `val`, `msg` |
| `lvl` | `on`, `z` (level set), `f` (front learned), `p` pitch ° (+ front high), `r` roll ° (+ left high), `tr` track mm, `jk` axle-to-jockey mm. Also sent alone as `{"t":"lvl",…}` 4×/s on RS485 |
| `sec` | Secure mode: `m` 0 off / 1 arming / 2 armed / 3 alarm, `c` cause (1 tilt, 2 turned, 3 shaking, 4 sensor lost), `sn` sensitivity, `ok` level sensor working, `al` seconds until armed, `since` unix time of the last change, live `ti` tilt ° vs `tl` limit, `tu` turned ° vs `ul`, `sh` shaking seconds in the last minute vs `sl`. The alarm itself is the `theft` rule metric (Critical), so it is pushed like any alert |
| `wx` | `ok`, `up` fetched (unix), `src` (1 GPS, 2 phone, 3 manual), `pl` place, `t` °C, `c` WMO code, `day`, `w`/`g` wind/gust km/h, `d[4]` = `[code, weekday 0=Sun, max, min, rain %, rain mm, gust, sun MJ/m² (-1 none)]` |
| `sf` | Solar learning (hub, only once it has a sun forecast): `m` safe-to-drain-to % tonight, `td` 1 = the next sun is today (after midnight), `fc` forecast sun MJ/m², `e` expected harvest Wh (forecast × ratio × 85 %), `l` usual daytime load Wh, `r` learned Wh per MJ/m², `n` good days learned from, `g` 1 = still the rough guess (< 3 days), `h` harvest so far today Wh. See `SolarLearn.h` |
| `net` | `wifi`, `cloud`, `ip` |

## Commands (`{"c": …}`)

| Command | Fields | Notes |
|---|---|---|
| `state`, `hello`, `rules_get`, `ping` | | read-only; `hello` returns meta + rules |
| `restart` | | replies `{"t":"restarting"}`, then the hub restarts 1 s later. The touchscreen sends it from More → Restart system, then restarts itself |
| `pump` | `i`, `on` | refused if locked out; with the relay fallback, also if the BMPRO turned it on |
| `inverter` | `on` | |
| `aircon` | `preset` or `off:true` | |
| `heater` | any of `on` (bool), `mode` (`"temp"`/`"level"`), `temp` (8-36), `level` (1-10) | diesel heater; a set point for the other mode switches mode first. Errors: none set up, not connected, still cooling down (simulated) |
| `heater_set` | `link` (0 none, 1 Bluetooth, 2 433 MHz), `addr`, `pass` (4-digit app passkey, default 1234) | saved in the hub config as `htr` |
| `sf_log` | | read-only: the solar learning log, oldest first, up to 30 days: `{"t":"sf_log","d":[[day (days since 1970, local), forecast MJ/m² ×10, harvest Wh, daytime load Wh, % at sunrise, % at dusk (255 = none), flags (1 full early, 2 shore power, 4 part day)]]}` |
| `heater_seen`, `heater_log` | | read-only: Bluetooth heaters nearby (`{"t":"heater_seen","list":[{addr,name,rssi,age}]}`), and the recent raw frames (`{"t":"heater_log","log":"..."}`) for checking the protocol |
| `ack` | | acknowledge all alerts (silences buzzer) |
| `rule_set` | `rule:{id,en,name,m,cmp,thr,hys,dly,sev,ntf,act}` | `id:0` creates a new rule |
| `rule_del` | `id` | |
| `rules_reset` | | restore defaults |
| `ac_learn` | `slot` (-1 = OFF, n = new), `name` | then poll `ac_learn_status` |
| `ac_del` | `slot` | |
| `tank_cal` | `i`, `point` (`empty`/`full`), optional `mv` | omit `mv` to use the current reading |
| `soc_set` | `soc` | sets the hub's battery % (e.g. 100 when you know it's full) |
| `battery_set` | `cap` (Ah, 20-2000) | battery bank size; the hub counts amps in and out against it for `bat.soc` and `bat.ttg`, on any source (the BMPRO's own % tops out at 600 Ah, so it isn't used). Replies with the new `meta` |
| `sensors` / `sensor_assign` | `addr`, `role` | wired DS18B20 role mapping |
| `location_set` | `lat`, `lon`, `name`, `src` (2 phone, 3 manual) | weather location (refused while a GPS has a fix) |
| `location_search` | `q` | town search via the hub (used by the touchscreen); reply `{"t":"loc_results","list":[{name,area,lat,lon}]}` |
| `weather_refresh` | | fetch the forecast now |
| `secure` | `arm` true/false, and/or `sens` 0 low / 1 medium / 2 high | Secure mode (anti-theft). Arming from the display starts a 60 s exit delay; from the phone or web page it arms at once (the first 5 s also measure the gyro bias). Arming is allowed from the cloud even with remote control off; disarming follows that setting. Fails without the level sensor |
| `level_zero` | | "Set level": averages 2 s and saves the mounting angle |
| `level_front` | | "Learn front": with the front lifted 2-3 cm |
| `level_reset`, `level_status` | | forget calibration / last calibration result |
| `level_dims` | `track`, `jockey` (mm) | wheel spacing, axle-to-jockey distance |
| `ble_sensors` | | Bluetooth thermometers in range (temp, battery, signal, assigned role) |
| `temp_set` | `role`, `src` (0 wired, 1 Bluetooth), `addr` | assign a Bluetooth thermometer to inside/outside/fridge |
| `remote_control` | `on` | **not accepted from the cloud** |
| `display_set` | `sleep` (seconds, 0 = never, max 14400) | idle time before the touchscreen dims right down (the first touch only wakes it); kept on the hub and sent to the display in `meta.ss` |
| `config_set` | `cfg:{…}` | partial config merge (see `HubConfig::toJson`) |
| `victron_set` | `i`, `key` (32 hex), optional `addr`, `src` (0 Bluetooth, 1 VE.Direct, 2 off) | add/replace a SmartSolar's Instant Readout key |
| `victron_seen` | | Victron devices in Bluetooth range and which are decoding |
| `bmpro_devices`, `bmpro_log` | | Bluetooth devices seen / OdysseyLink log |
| `bmpro_connect` | `addr` | set + remember the OdysseyLink address |
| `bmpro_write` | `uuid`, `hex`, `resp` | raw write, for replaying captured Odyssey app commands |
| `reboot` | | |

When remote control is off, every command except the read-only ones is refused from MQTT.

Rule metric keys: `bat_v bat_soc bat_a load_a charge_a solar_a solar1_a solar2_a temp_in temp_out temp_fridge tank1 tank2 tank3 wx_gust wx_rain gas theft target` (`wx_*` are today's forecast max gust and rain chance; `target` = battery % above tonight's target charge from `sf`, only after sunset, 100 in the day or when the target is 100 %; the default "Target charge reached" rule is `target < 1`, 3 % hysteresis, 1 min delay, Warning). Solar rules are in amps; older `solar_w`/`solar1_w`/`solar2_w` rules load as amps with thresholds divided by 13.5 V. `temp_fridge` rules compare against a 1 h average of the fridge reading (food temperature), so a door left open while packing does not trip them; screens still show the raw reading.
Actions: `none aircon_off inverter_off pumps_off`.

## Setting up from a phone or app

All setup is done from the phone (the web dashboard's **Alerts & rules** and **Setup** tabs, or an app); the touchscreen only shows the rules and points to the phone. An app talks to the hub exactly like the web page:

1. `GET /api/token` (HTTP Basic auth) → `{tok, wsPort}`, then open `ws://<hub>:<wsPort>/` and send `{"c":"auth","tok":…}`. Without a WebSocket, `POST /api/cmd` with one command per request works too, and the reply is the response body.
2. Send `{"c":"hello"}`. The reply has `meta` (names, `rc`, `ss`, `tcal`, weather location) and `rules`.
3. Change things with the commands above: `rule_set` / `rule_del` / `rules_reset` reply with the whole new rule list (`{"t":"rules",…}`); `display_set`, `battery_set` and `remote_control` reply with the new `meta`. Every change is saved on the hub and pushed to the display.

`meta` keys: `sol`, `tmp`, `tank`, `pump` (names), `acp` (aircon preset names), `cap` battery Ah, `rc` remote control allowed, `tcal` tanks need calibrating here, `ls`/`ln` weather location source/name, `ss` screen dim timeout in seconds, `fw`.

Rule JSON: `{id, en, name, m, cmp ("<" or ">"), thr, hys, dly, sev, ntf, act, lv?}`. Severity: 0 info, 1 warning, 2 alarm, 3 critical.
Optional `lv` adds up to 2 deeper steps to one rule, e.g. charge `thr:30, sev:1, lv:[{"thr":15,"sev":2},{"thr":5,"sev":3}]`.
Each step must be strictly deeper than the one before (lower for `<`, higher for `>`); others are dropped.
Each step fires once (an alert with that step's severity, unacknowledged again, pushed again). Moving around inside a step never re-fires it.
A step re-arms when the value recovers past its threshold ± `hys`, and the alert drops back to the step above without a push. It clears when the value recovers past `thr` ± `hys`.
The rule's `act` runs when it reaches its deepest step (the only step for a rule without `lv`). `dly` applies to every step.

## Hub config (`GET/POST /api/config`)

`meta` (names, aircon presets, `rc`), `rules`, and the following:
- `bat`: `src` (2 BMPRO = default, 1 INA226 shunt), `cap` Ah, `eff`, `fullV`, `tailA`, `shunt` Ω, `chg`, `chgShunt`, `vCal`
- `tanks[]`: `empty`, `full` mV, `ch`, `en`
- `pumps[]`: `mode` (3 BMPRO over Bluetooth = default, 0 relay latch, 1 relay pulse, 2 disabled), `pulse` ms, `maxRun` min, `dryTank`, `dryPct`, `sense`
- `vic[]`: `src` (0 Bluetooth = default, 1 VE.Direct, 2 off), `addr`, `key`
- `tankSrc`: 0 BMPRO (default), 1 ADS1115 taps, 2 none
- `bmproAddr`: OdysseyLink Bluetooth address
- `inv`: `mode`, `pulse`, `sense`
- `loc`: `src`, `lat`, `lon`, `name` (weather location)
- `htr`: `link` (0 none = default, 1 Bluetooth, 2 433 MHz), `addr`, `pass` (diesel heater, see docs/HEATER.md)
- `tsrc[]` (0 wired, 1 Bluetooth per role), `tble[]` (Bluetooth address per role)
- `tempAddr[]`, `cloudInt` s, `buzzer`, `bmproExplorer` (verbose Bluetooth logging)

## Bluetooth level service (hub as peripheral, used by `web/level.html`)

| UUID | Access | Content |
|---|---|---|
| `8d5c0001-6b0e-4e4f-9c6a-2f1c7a4e0001` | service | advertised by `caravan-hub` |
| `8d5c0002-…-2f1c7a4e0001` | read / notify (5 Hz) | 9 bytes LE: int16 pitch×100, int16 roll×100, uint8 flags (1 sensor ok, 2 level set, 4 front learned, 8 calibrating), uint16 track mm, uint16 jockey mm |
| `8d5c0003-…-2f1c7a4e0001` | write | text: `zero`, `front`, `reset`, `dims:<track>,<jockey>`, `loc:<lat>,<lon>[,<name>]` (weather location) |

