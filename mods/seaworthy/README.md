# Create: Seaworthy

Watertight hulls for [Create Aeronautics](https://modrinth.com/mod/create-aeronautics) and any other ship built on
[Sable](https://github.com/ryanhcode/sable). Build a hull, and the sea stays out of it.

- **No water inside a sealed hull.** Below the waterline the inside of your ship is dry: no water drawn inside, no
  swimming, no underwater fog. Open-topped hulls stay dry too, as long as the rim is above the water.
- **Displacement.** The air in the hull lifts the ship by the water it keeps out, so a big steel ship floats like a
  real one, and sits deeper as you load it.
- **Flooding.** A hole below the waterline lets water into the compartment behind it, and it fills from the bottom up
  over time: faster for a bigger or deeper hole, slower as the water inside rises toward the waterline. Bulkheads
  keep the water in one compartment until it tops them. The water inside is drawn at its real level, rising
  smoothly and evenly across the floor (the sea's own surface is at sea level, so Seaworthy draws the top of the
  water inside itself). Patch the hole and the leak stops. Lift the ship out of the
  water and it drains down to the lowest open hole. The water is saved with the world, so a flooded ship stays flooded across a restart. Water
  lies flat in the world when the ship leans, and shifts to the low side. In a flooded room you are under water and
  run out of breath. Holes taking on water show spray or bubbles, and you can hear them.
- **Big ships.** The hull is worked out off the game thread, and buoyancy is spread over at most a few thousand
  points however big the ship gets.

## Installation

Use Minecraft 1.21.1 and Java 21. Install Seaworthy alongside Sable on the server and each player's game, or
in the same profile for single-player. Use matching Seaworthy versions. Alpha.4 changes the flood channel,
so an older client will miss the server's water levels. Joining without Seaworthy is still optional.

For Create Aeronautics use NeoForge. The server test setup uses NeoForge 21.1.259, Sable 2.0.6, Create 6.0.10
and Create Aeronautics 1.3.3. A Sable ship also works without Create on NeoForge and Fabric. Create supplies
mechanical pumps and Engineer's Goggles. Seaworthy does not supply a separate boat assembler.

## Try it on a boat

1. Build a solid 15 × 11 floor with continuous sides several blocks high. Assemble the hull as a moving ship.
2. Check the hull with Engineer's Goggles or run `/seaworthy status`. The hold should be dry.
3. Remove one block near the middle of the submerged floor. Water spreads across the low side, the ship sits
   deeper and the flow reading turns positive. A hole above the sea stays dry until the boat leans or sinks far enough.
4. Patch the hole. The water already inside stays aboard. Run a mechanical pump in the flooded space to empty it.
5. Try a transverse wall two blocks high. Break the floor on one side. The second side stays dry until water
   spills over the wall. A full-height wall isolates both holds.

## How a hull is worked out

- **Outside** is everything the sea reaches from around the ship moving sideways or upwards. Water never has to
  flow *down* into the hold of an intact boat, so an open hold counts as inside, with its rim as the way in.
- Blocks keep water out by their shape, the way vanilla water does: a full block on every side, a slab on its full
  side, a closed trapdoor across its face. Glass panes count as watertight (the `seaworthy:watertight` tag), so
  portholes work. Add blocks to `seaworthy:watertight` or `seaworthy:leaky` with a datapack to change that.
- A **hole** of up to 2 blocks across (`maxHoleWidth`) is a breach: the compartment behind it floods over time. A
  wider gap is open sea, so a ship missing half a wall fills up as fast as the water can get in.
- Each low pocket stores its own volume. Open faces above a partition move water in either direction according
  to the pressure on either side. Partial blocks contribute only their spare volume. Waterlogged blocks and real
  fluid blocks add no extra capacity.
- When the hull changes, water follows its old location in the ship. Removing or adding a wall can merge or split
  pockets. A gap wider than the configured limit exposes cells directly to the ocean.

## Goggles

Look at a ship block with Engineer's Goggles to see the flooded percentage, submerged openings, running pumps
and net flow for each hold. Red means water is rising, green means it is draining and amber marks standing water or
a submerged opening. Rates are in cubic metres per second. One cubic metre is one full block.

## Pumps

A running Create mechanical pump on a ship empties the compartment it's in, or the wettest one it touches, overboard.
It needs no pipes, only rotation, and it can keep up with a leak if it's fast enough. Check on it with
`/seaworthy status`. At the default settings a 128 RPM pump removes 8 m³/s. Either direction of rotation works.
The NeoForge integration prevents an open intake in an air cell inside a hold from drawing the surrounding
ocean through the hull. Pipes outside and existing fluid blocks in the plot still use Create's fluid system.

## Commands

`/seaworthy status` shows flood volume and capacity, submerged leaks, pumps, net flow, effective air lift
and water carried above the sea. Each leaking compartment lists the approximate world position of its
deepest submerged opening. Check again after the ship moves or you patch a hole. An opening may have
zero net flow when the levels have equalized. The command lists up to ten nearest ships within 128 blocks.
Operators can see the ten nearest in the dimension regardless of distance.

## Config

`config/seaworthy.properties`, written on first start:

| Key | Default | What it does |
| --- | --- | --- |
| `flooding` | `true` | Water comes in through holes below the waterline. |
| `floodSpeed` | `1.0` | How fast water comes in and drains. 1 is real-world speed for the hole's size and depth. |
| `buoyancy` | `1.0` | How strongly dry air lifts the hull. 1 matches the water density Sable floats blocks with. |
| `maxHoleWidth` | `2` | Holes up to this wide flood over time; wider gaps let the sea straight in. 0 turns it off. |
| `maxHullCells` | `8000000` | Ships with more blocks than this in their bounding box are left alone. |
| `maxLumps` | `4096` | How finely buoyancy is spread over a big hull. |
| `pumpRate` | `16` | Blocks of water a second a Create mechanical pump empties at 256 RPM. Slower pumps do less. |

- When a ship is first put together on the water, the hole its blocks leave in the sea is told to fill back in, so the
  ship floats at its proper height right where it was built. This happens once per ship, not after every restart.

## Testing

`tools/float-check.sh` starts the dev server with Sable, floats a test hull in a real ocean, floods it and checks the
heights and repair retention. Set `CREATE_JAR` and `AERONAUTICS_JAR` to the paths of the corresponding NeoForge
jars to test the powered pump and check for stray water sources. This takes several minutes and runs separately
from `./gradlew :seaworthy:build`.

## Known limits

- Each basin uses a flat water plane. There are no waves or trapped-air compression. Flooding is simulated on the
  server. The visible surface is clipped to the hull, including when it rolls onto its side.
- A wide opening exposes the affected space to the real sea. Repairing it can leave less simulated water than a
  series of small holes. Older saves with low bulkheads may redistribute water when the single old compartment
  becomes multiple basins.
- A part-filled top layer of water counts as dry for players until it's full: full layers are real water, and the
  part-filled one is like air.
- Hiding the water is drawn by Sable, with its "sub-level water occlusion" client option (on by default). Sable only
  does that with vanilla's terrain renderer, so Seaworthy adds it to Sodium's and to the terrain programs Iris builds
  from a shader pack. Other renderers, such as Embeddium, still show the sea inside hulls, though you can't swim in it.
  A shader pack's own effects that read the water elsewhere, such as reflections drawn later, may still show it.

## Measuring hull performance

Operators can run `/seaworthy fleet` for a dimension-wide count of ships, wet holds, submerged openings,
net flow and buoyancy samples. The counters cover currently loaded ships since each was loaded. At rest,
each ship refreshes its water readings every four ticks. A pose change or rebuilt hull forces a fresh sample.
Physics still applies the forces every step.

Run `FLEET_CHECK=1 mods/seaworthy/tools/float-check.sh` to add 24 boats beside the single-boat test
in a separate elevated basin. This mode runs three 1,200-tick sprints and checks that all 25 holds stay
dry and the server reuses samples. Compare times on the same hardware with matching mods.

Run the standalone benchmark from the repository root with JDK 21.

```sh
mkdir -p build/seaworthy-bench
javac -d build/seaworthy-bench mods/seaworthy/common/src/main/java/io/github/pirut/seaworthy/hull/*.java mods/seaworthy/tools/HullBenchmark.java
java -Xms512m -Xmx512m -cp build/seaworthy-bench HullBenchmark
```

It measures the background scan separately from a flood step and buoyancy rebuild for a 20% full open hold
with a keel puncture. The steady case reuses a fixed tilt. The rolling case changes tilt on one axis.
The combined case adds independent pitch so rows no longer project to identical heights.
Times exclude world sampling, Sable region registration, rendering, and the rest of the game tick.
