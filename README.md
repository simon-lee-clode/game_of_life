# EvoField

An Android simulation of evolution driven by a genetic algorithm.

Bots live on a wrap-around grid with food and poison. Every tick costs energy; eating food
restores it. A generation starts with N bots and ends when only K are left. Those K become
the parents of the next generation: some children are exact copies, some are crossed from
two parents, some are mutants.

## Genome

A bot is a finite-state automaton. Its genome is a rule table: for every pair
*(internal state, what the bot sees ahead)* it stores *(action, next state)*.

- **Sees:** nothing, or the first object along its heading — food, poison, another bot or a
  wall — at distance 1 to 3. That makes 13 possible views.
- **Actions:** move forward, turn left 45°, turn right 45°, eat the cell ahead.
- Eating food gives energy; eating poison or stepping on it costs energy. Stepping on food
  tramples it without any gain.
- With the default 8 states the genome has 8 × 13 = 104 rules.

## App

- Field with pinch zoom and pan; zoom in to see a grid, each bot's heading and energy.
- Run / pause / single step, speeds from slow to 1, 10, 100, 1000 ticks per frame and "max".
- Tap a bot to see its state and its whole rule table (rule used last, rule that fires next,
  rules never used), follow it, or store its genome.
- Statistics per generation: average lifespan, generation length, food eaten, poison hits,
  genome diversity; CSV export.
- New simulation screen with all parameters (field, population, energy, food and poison,
  patches, breeding shares, mutation size, seed).
- Saves: the complete world (continues exactly, same random sequence), and a separate genome
  library that can seed a new world. Both can be exported and imported as JSON files.
- The current world is saved automatically when the app goes to the background.

## Code

- `app/src/main/java/com/evofield/sim` — the simulation core, plain Kotlin with no Android
  dependencies: world, genome, selection and breeding, statistics, save format.
- `app/src/main/java/com/evofield/engine` — runs the world on its own thread and publishes
  snapshots and the pixel buffer.
- `app/src/main/java/com/evofield/ui` — Jetpack Compose interface.

## Build

GitHub Actions builds a signed APK on every push to `main` (artifact `EvoField-apk`).
Locally: `./gradlew assembleRelease`.

All builds are signed with the key in `signing/`, so a newer APK installs over an older one
and the saves are kept. The key is public and only suitable for personal installs.

## Not yet

Running in the background, reproduction by division, interaction between bots (attack,
sharing energy, kin recognition), neural-network brains, editing the field by hand.
