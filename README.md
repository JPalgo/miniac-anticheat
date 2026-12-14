# MiniAC

[![CI](https://github.com/JPalgo/miniac-anticheat/actions/workflows/ci.yml/badge.svg)](https://github.com/JPalgo/miniac-anticheat/actions/workflows/ci.yml)

Small server-side anti-cheat plugin for Paper 1.21.11. I wrote it to learn how movement and combat
validation works, so treat it as an experiment, not something to protect a real server with. It never
bans anyone, the worst it does is kick.

The core logic is unit-tested, but the plugin part (Netty handler, Bukkit listeners) has not been
load-tested in its current refactored form.

## How it works

Two ideas:

1. Predict movement from vanilla rules. In mid-air vertical speed follows `v(t+1) = (v(t) - 0.08) * 0.98`,
   horizontal speed decays with friction unless keys are held, cobwebs scale movement by fixed factors.
   Movement that breaks these rules gets flagged.
2. Judge packets per client tick. A vanilla client sends the packets of one tick in a fixed order (slot
   change before an attack, swing after an attack, ...). `PacketGuard` is a Netty pipeline handler that holds
   risky packets (slot change, attack, placement, item use, inventory click) until the client's tick-end packet,
   runs `PacketSequenceAnalyzer` over the whole tick and drops impossible sequences before the server handles
   them. Ticks without a risky packet pass straight through. There is a 250 ms safety valve on the hold.

Each check has its own violation level (VL) that decays over time. A flag can teleport the player back to the
last legit position (setback), and the player is kicked only when the VL reaches the configured threshold.

Clients older than 1.21.2 (via ViaVersion) don't send a tick-end packet, so for them a tick is guessed from
packet timing, which is less precise.

## Checks

- `fly` - vertical delta vs. the gravity prediction (rising too long, jumping too high, ignoring gravity). Exempt near liquids, ladders, slime/beds, with velocity, levitation or slow falling.
- `hover` - same height in mid-air for 30 ticks (configurable).
- `speed` - average horizontal speed over 1 s windows, limit scales with the speed attribute; relaxed after ice, head-bumps and knockback.
- `groundspoof` - client says `onGround` but a server-side collision query finds no block below (3-hit buffer).
- `reach` - eye-to-hitbox distance above the interaction range plus a lag tolerance.
- `hitbox` - the view ray misses the (slightly enlarged) hitbox of the target (3-hit buffer).
- `autoclicker` - CPS limit per 1 s window, digging swings ignored. There is also an interval deviation rule, off by default.
- `killaura` - hits through walls (27 visibility rays), hitting while using a shield/bow, several targets in one tick, attack without a swing, attack in the tick the shield was lowered.
- `shieldbreaker` - axe selected only for one hit (silent switch) or swapped in from the inventory.
- `autototem` - offhand inventory click while walking or fighting, or several pickup clicks within a few ms.
- `scaffold` / `autotrap` - placements with the click point off the block, out of reach or outside the crosshair, several blocks in one tick, silent switch to blocks. `autotrap` is the same rules when the blocks go around another player.
- `inventorymove` - walking, attacking, using items or clicking with an inventory open.
- `antiweb` - per-tick movement limits inside a cobweb plus a one-second timer (walking on a web also ends up here).
- `silentswitch` - hotbar slot change after an action in the same tick that no other check claimed.

## Build

Gradle has to run on JDK 21+ (paperweight needs it). The Java 21 toolchain is downloaded automatically if missing.

```bash
./gradlew :core:test   # unit tests
./gradlew build        # tests + plugin/build/libs/MiniAC-1.0.0.jar
```

The first build downloads the Paper dev bundle and sets up the server sources, which takes a while (cached after that).
I use `paperweight-userdev` instead of plain `paper-api` because reading packets needs `net.minecraft.*` classes.
Because of that the jar only works on the Paper version it was built against (1.21.11).

## Usage

Drop the jar into `plugins/` of a Paper 1.21.11 server. ViaVersion is an optional soft dependency.

- Commands (`miniac.admin`): `/mac alerts`, `/mac vl [player]`, `/mac reset [player]`, `/mac toggle <check>`, `/mac reload`
- Permissions: `miniac.alerts` (get alerts), `miniac.bypass` (not checked)

Every check can be turned on/off and has its own kick threshold and tolerances in
[`config.yml`](plugin/src/main/resources/config.yml). `/mac reload` re-reads the file and restarts the VL decay timer.

## Tests

75 JUnit 5 tests in `core/src/test`. They feed synthetic input into the core logic: a normal jump must never
flag while constant rise / no gravity / too-high jumps must, click windows with human jitter vs. a perfectly
even rhythm, ray/box geometry, block placement, cobweb limits, and the packet order rules (silent slot switch,
missing swing, multi-target attack, click bursts, tick grouping for older clients).

## Structure

- `core/` - all decision logic in plain Java, no Bukkit/Paper/Netty imports, so it can be tested on any JVM
- `plugin/` - the Paper plugin: listeners (`MovementChecks`, `CombatChecks`, `WebChecks`), `PacketGuard`,
  world collision queries, commands. It converts real packets into the `TickPacket` model and applies what core decides.
- `.github/workflows/` - CI (tests + jar artifact) and a release build on `v*` tags

## Limitations

- Not tested against many real cheat clients, and I have no detection-rate or false-positive numbers.
- Tied to Paper 1.21.11 internals, a new Minecraft version will most likely need code changes.
- Buffers, tolerances and exemptions reduce false positives but a careful cheater can abuse them. Laggy players or
  unusual setups can still get false flags.
- Swing events are seen on the main thread, so click timing is tick-quantized. That's why the rhythm rule is off by default.
- The Netty/Bukkit glue is only checked by compiling it, there are no tests for it.
- VLs live in memory and are lost on restart.

## TODO

- replay recorded packet traces from a real client in tests (lag spikes, ViaVersion)
- tune thresholds from data instead of by hand
- support more than one Paper version

## License

MIT
