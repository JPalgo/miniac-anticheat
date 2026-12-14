<p align="center">
  <img src="docs/banner.svg" alt="MiniAC - packets are judged per client tick, impossible ones never reach the server" width="100%">
</p>

# MiniAC

**An experimental server-side anti-cheat for Paper 1.21, built to learn movement and combat validation.**

[![CI](https://github.com/JPalgo/miniac-anticheat/actions/workflows/ci.yml/badge.svg)](https://github.com/JPalgo/miniac-anticheat/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-4FD8EB.svg)](LICENSE)
![Java 21](https://img.shields.io/badge/Java-21-E9A23B)
![Paper 1.21.11](https://img.shields.io/badge/Paper-1.21.11-0B1220)
![Gradle](https://img.shields.io/badge/build-Gradle%20Kotlin%20DSL-111C2E)

> **Status: experimental** - unit-tested core; plugin glue not yet load-tested in this refactored form.
>
> This is a learning project, not a drop-in replacement for a production anti-cheat. It exists to show how
> far you can get by reasoning about vanilla physics and vanilla packet order on the server side, and
> where that approach stops working (see [Limitations](#limitations)). It never bans anybody - the worst it does is kick.

## Overview

MiniAC combines two ideas:

1. **Prediction from vanilla rules.** A player in mid-air follows `v(t+1) = (v(t) - 0.08) * 0.98`. Horizontal speed
   decays with friction unless movement keys are held. Cobwebs scale movement by fixed factors. Anything that
   violates these rules is suspicious, no matter how the client got there.
2. **Judging packets per tick before the server runs them.** A vanilla client sends the packets of one tick in a fixed
   order (slot change *before* an attack, a swing *after* an attack, ...). `PacketGuard`, a Netty pipeline handler,
   buffers the risky packets until the client's tick-end packet, lets a pure-Java rule set judge the whole tick, and
   **drops impossible sequences before the server executes them**. The effect never happens, so there is nothing to undo on the server.

Violations are counted per check with a **violation level (VL)** that decays over time, optionally trigger a
**setback** to the last legitimate position, and kick only when a configurable threshold is reached.

## Features

| Check | How it works |
|---|---|
| `fly` | Compares each tick's vertical delta with the vanilla gravity prediction; flags ascending too long, too-high jumps and ignoring gravity. Exempt near liquids, ladders, slime/beds, velocity, levitation, slow falling. |
| `hover` | Same height in mid-air for N consecutive ticks (default 30). |
| `speed` | Average horizontal speed over one-second windows vs. a limit that scales with the speed attribute; relaxed after ice, head-bumps and knockback. |
| `groundspoof` | The client claims `onGround` but a server-side collision query finds no block below (3-hit buffer). |
| `reach` | Eye-to-hitbox distance greater than the interaction range plus a lag tolerance. |
| `hitbox` | The view ray (yaw/pitch) misses the slightly enlarged hitbox of the target (3-hit buffer). |
| `autoclicker` | Swings per one-second window above a CPS limit (digging swings ignored). Optional, off by default: interval deviation of the clicks. |
| `killaura` | Hit through a wall (27 visibility rays), hit while a shield/bow is in use, several targets in one tick, attack without a main-hand swing, attack in the tick the shield was lowered. |
| `shieldbreaker` | An axe selected only for the length of one hit (silent switch), or swapped in from the inventory. |
| `autototem` | Offhand inventory click while walking or fighting, or several pickup clicks within a few milliseconds. |
| `scaffold` | Placement whose click point is off the block, out of reach or outside the crosshair; several different blocks in one tick; silent switch to blocks. |
| `autotrap` | Same placement rules, classified separately when the blocks are placed around another player. |
| `inventorymove` | Walking, attacking, using items or clicking while an inventory screen is open. |
| `antiweb` | Per-tick movement limits inside a cobweb (horizontal, rising, sinking) plus a one-second timer; walking *on* a web is filed here too. |
| `silentswitch` | A hotbar slot change after an action in the same tick that no specific check claims. |

Everything is configurable per check (enable, kick threshold, tolerances) and can be toggled at runtime with `/mac toggle <check>`. `/mac reload` re-reads `config.yml` and restarts the VL decay timer, so a changed `vl-decay-seconds` takes effect immediately.

## Architecture

```mermaid
flowchart TB
    Client["Minecraft client"] -->|packets| Guard

    subgraph Netty["Netty event loop"]
        Guard["PacketGuard<br/>hold risky packets until tick end"]
        Rules["PacketSequenceAnalyzer<br/>pure rules over TickPacket"]
        Guard -->|"one tick of TickPacket"| Rules
        Rules -->|"drop[] + violations"| Guard
    end

    Guard -->|"allowed packets"| Server["Server packet handler"]
    Guard -->|"Violation"| Task["main-thread task"]

    subgraph Main["Main server thread"]
        Events["Bukkit events:<br/>move, hit, swing"] --> Checks["MovementChecks / CombatChecks / WebChecks"]
        Task --> Apply["resync blocks and inventory, setback"]
        Checks --> Flag["flag: VL, alert, optional kick"]
        Apply --> Flag
    end

    Checks -.-> Core
    Rules -.-> Core

    subgraph Core["core module - no Bukkit, no Netty"]
        Physics["VerticalPhysics<br/>SpeedMonitor<br/>HoverDetector"]
        Geometry["ReachMath<br/>PlacementRules<br/>WebMovementRules"]
        Stats["ViolationLevels<br/>ClickStats<br/>FlagBuffer"]
    end
```

The build is split into two Gradle modules:

- **`core`** - all decision logic as plain Java with no Bukkit, Paper or Netty imports. Fast to compile, tested on any JVM.
- **`plugin`** - the thin layer that talks to the server: Bukkit listeners, the Netty handler, world collision queries,
  alerts, setbacks and commands. It converts real packets into the `TickPacket` model and applies what the core decides.

## Tech stack

Java 21 - Gradle (Kotlin DSL, wrapper included) - Paper 1.21.11 via `paperweight-userdev` (Mojang mappings) - Netty (pipeline handler) - JUnit 5 - GitHub Actions.

## Getting started

Requirements: Gradle itself must run on **JDK 21+** (paperweight requirement); the compile toolchain is then
resolved automatically (foojay resolver downloads a Java 21 toolchain if none is installed).

```bash
git clone https://github.com/JPalgo/miniac-anticheat.git
cd miniac-anticheat

./gradlew :core:test      # unit tests of the core module
./gradlew build           # tests + plugin jar -> plugin/build/libs/MiniAC-1.0.0.jar
```

On Windows use `gradlew.bat`. The first `build` downloads the Paper dev bundle and prepares the server sources
(a one-time step that can take many minutes on a slow machine; cached afterwards).

To try it, put `MiniAC-1.0.0.jar` into the `plugins/` folder of a **Paper 1.21.11** server. The plugin uses
server internals (`net.minecraft.*`) for packet access, so it is tied to the Paper version it was compiled against.
ViaVersion is an optional soft dependency (clients older than 1.21.2 have no tick-end packet; for them a tick is inferred from packet timing).

Commands (permission `miniac.admin`): `/mac alerts`, `/mac vl [player]`, `/mac reset [player]`, `/mac toggle <check>`, `/mac reload`.
Permissions: `miniac.alerts` (receive alerts), `miniac.bypass` (not checked).

### Configuration

```yaml
setback: true            # teleport back to the last legitimate position after a movement flag
cancel-hits: true        # cancel hits that failed reach / hitbox / killaura
vl-decay-seconds: 10     # every check's VL drops by 1 this often
kick-enabled: true       # kicks only - MiniAC never bans

checks:
  fly:
    enabled: true
    kick-vl: 25          # 0 = never kick for this check
  speed:
    enabled: true
    max-bps: 7.8         # sprint-jumping is ~7.1 blocks/s
    kick-vl: 20
  reach:
    enabled: true
    tolerance: 0.35      # slack over the interaction range (lag)
    kick-vl: 15
  autoclicker:
    enabled: true
    max-cps: 18
    min-interval-stddev-ms: 0   # experimental rhythm check, 0 = off
    kick-vl: 10
```

The full file with every check is [`plugin/src/main/resources/config.yml`](plugin/src/main/resources/config.yml).

## Testing

```bash
./gradlew :core:test
```

75 JUnit 5 tests in 10 classes cover the `core` module (all pass locally; CI runs the same command).

The tests exercise the decision logic with synthetic input: a legitimate jump trajectory must never be flagged while
constant-rise, no-gravity and over-high movement must be; click windows with human jitter vs. a perfectly even rhythm;
ray/box geometry; placement validation; cobweb limits; and the packet sequence rules (silent slot switches, missing
swings, multi-target attacks, instant click bursts, a dropped slot packet being restored to keep server and client in sync, and
tick grouping for older clients). The Netty and Bukkit glue is not unit-tested - see [Limitations](#limitations).

## Project structure

```
core/    pure detection logic + unit tests (no Bukkit / Netty)
  VerticalPhysics, SpeedMonitor, HoverDetector     movement prediction and windows
  ReachMath, Aabb, PlacementRules                  geometry for reach, hitbox, block placement
  ClickStats                                       CPS and click-interval statistics
  WebMovementRules, SustainedMovement              cobweb limits, "are movement keys held?"
  ViolationLevels, FlagBuffer                      VL buckets with decay, hit buffers
  PacketSequenceAnalyzer, TickPacket, Violation    per-tick packet rules
plugin/  Paper plugin
  MiniAC            wiring, flag/kick, violation application, commands
  PacketGuard       Netty handler: classify, hold, judge, drop
  MovementChecks    fly / hover / speed / groundspoof listeners
  CombatChecks      reach / hitbox / autoclicker / killaura listeners
  WebChecks         per-packet cobweb analysis
  Collisions        server-side block collision queries
docs/    banner
.github/ CI (build, test, jar artifact) and tag-triggered release
```

## Design decisions & trade-offs

- **Drop packets instead of rolling back.** A hold only starts when a risky packet arrives (slot change, attack, placement,
  item use, inventory click); everything after it is buffered until the client's tick-end packet (250 ms safety valve).
  Ticks without a risky packet pass straight through. The cost is a little latency on those ticks, the gain is that a
  cheat has no server-side effect at all.
- **Pure core, thin plugin.** The rules operate on a small `TickPacket` model, so the tricky ordering logic is testable
  without a server. The price is one conversion layer from NMS packets.
- **Per-check VL with decay, kicks only.** Single anomalies are common (lag, knockback, edge cases), so a check must
  accumulate violations before anything visible happens, and the worst outcome is a kick, never a ban.
- **Buffers and exemptions over precision.** Hitbox, ground-spoof and wall checks use hit buffers; movement checks are
  suspended around teleports, velocity, liquids, ladders, ice, slime, vehicles and similar situations. This trades some
  detection strength for far fewer false positives.
- **Server-side ground state.** "On ground" comes from collision queries against the world, not from the client's flag.
- **`paperweight-userdev` instead of plain `paper-api`.** Reading packets needs `net.minecraft.*`, which `paper-api` does
  not expose. The dev bundle is compile-only and the jar is Mojang-mapped, so no reobfuscation step is needed.
- **Two time sources for clients.** 1.21.2+ clients send a tick-end packet and get exact ticks; older clients behind
  ViaVersion get ticks inferred from packet bursts, which is less precise.

## Limitations

- **Experimental and educational.** It has not been tested against a wide range of real cheat clients, and it has no
  published detection-rate or false-positive numbers. Do not rely on it to protect a real server on its own.
- **Tied to Paper 1.21.11 internals.** Packet class names and the pipeline layout change between versions; a new
  Minecraft release will usually need code changes.
- **Heuristics have blind spots.** Hit buffers, tolerances and exemptions can be abused by a careful cheater, and
  unusual legitimate setups (modded clients, exotic effects, laggy connections) can still trigger false positives.
- **Click timing is coarse.** Swing events are observed on the main thread, so the click-rhythm rule only sees
  tick-quantized timing; that is why it is disabled by default.
- **Glue code is untested.** The Netty handler, Bukkit listeners and the world queries are only verified by compilation,
  not by automated tests or a live-server run of this refactored version; the unit tests cover the extracted logic.
- **No persistence or reporting.** Violation levels live in memory and are lost on restart.

## What I'd improve next

- Replay recorded packet traces from a real client in tests, including edge cases (lag spikes, ViaVersion, pose changes).
- Per-check false-positive tracking, so thresholds can be tuned from data instead of by hand.
- Move the remaining Bukkit-side heuristics (wall-hit visibility, collision exemptions) behind small interfaces and test them with fakes.
- Persist violation history and expose it in a log or a small web view.
- Support more than one Paper version with a thin packet-adapter layer.

## License

[MIT](LICENSE) - Copyright (c) 2026 Jakub Pawlikowski
