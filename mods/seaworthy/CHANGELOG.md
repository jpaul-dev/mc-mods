# Changelog

## 0.1.0-alpha.7

- Show the deepest submerged opening per hold in world coordinates and distinguish small leaks from a dry hold.
- Probe connected water columns with tick-local loaded chunks. Air gaps separate disconnected water layers.
- Reuse projected hull rows, accelerate hull scans and skip drawing dry ships. Use the plot index for goggle targeting.
- Release old world references in the hull tracker and goggles when worlds unload.

## 0.1.0-alpha.6

- Reuse buoyancy samples for stationary ships for up to three intervening ticks. Reuse breach and flow buffers.
- Send changed holds between full updates. New observers get a full report on the next sync.
- Add the operator command `/seaworthy fleet` and an optional 25-boat server benchmark.

## 0.1.0-alpha.5

- Precompute rows of equal displacement during the background scan. Only cells near the surface need individual flood calculations.
- Reuse the volume curve until the hull tilts, skip dry openings below the spill threshold and reuse server buoyancy buffers.
- Reduce temporary hull analysis memory and avoid a grid-sized client allocation on each surface update.

## 0.1.0-alpha.4

- Side openings start leaking as soon as their lower edge goes under water. Fast leaks stop at equilibrium.
- Low bulkheads hold back water until it spills over, even on open decks. The two sides can drain independently.
- Narrow pontoons retain their air after a puncture. Partial blocks, waterlogged cells and small changes in flood
  volume now contribute correctly to the buoyancy calculation.
- Floodwater follows the low side through a roll. Water surfaces are clipped to each cell, including on capsized ships.
- The server sends water, pump activity and net flow to the goggles. Update clients and servers together.
- Open pipe intakes in dry hold cells no longer draw ocean water through the hull on NeoForge.
- The live server check now tests repairs and can exercise an actual Create pump.

## 0.1.0-alpha.3

- Fixed the sea still showing inside hulls with Sodium in alpha.2. The ship's dry space was drawn without the
  camera's view, so it never lined up with the water. Seaworthy now uses the view Sodium draws terrain with, and
  puts back the frame Sodium (or a shader pack) was drawing into afterwards.
- The log now says "Hiding the sea inside ships in Sodium's terrain" once it's working, to make problems easier to
  track down.

## 0.1.0-alpha.2

- The sea no longer shows inside hulls with Sodium installed. Sable hides it only in vanilla's terrain renderer,
  which Sodium replaces, so the water was drawn even though you couldn't swim in it. Seaworthy now adds the same
  test to Sodium's terrain shader, and to the terrain programs Iris builds from a shader pack.

## 0.1.0-alpha.1

- First version. Sealed hulls keep the sea out: no water, no swimming and no underwater fog inside, on any Sable
  ship (Create Aeronautics included).
- Open-topped hulls stay dry as long as their rim is above the water.
- Dry air below the waterline lifts the ship, so big ships float.
- Holes below the waterline flood the compartment behind them over time, faster for bigger and deeper holes, and
  drain again when the ship is lifted out. Bulkheads keep the water in one compartment until it tops them.
- NeoForge and Fabric.
- Floodwater is saved with the world, so a flooded ship is still flooded after a restart.
- The sea only refills under a ship the first time it is seen, and big ships are done over several ticks.
- `/seaworthy status` shows how flooded each compartment is and how many leaks it has.
- Floodwater lies flat in the world when a ship leans, and shifts to the low side, so a part-flooded ship lists further.
- Holes taking on water show spray or bubbles, and you can hear them.
- A running Create mechanical pump empties the compartment it sits in.
- Wearing Create's Engineer's Goggles and looking at a ship shows how flooded it is.
