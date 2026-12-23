# EvoField

An Android simulation of evolution driven by a genetic algorithm.

Bots live on a wrap-around grid with food and poison. Every tick costs energy; eating food
restores it. A generation starts with N bots and ends when only K are left. Those K become
the parents of the next generation: some children are exact copies, some are crossed from
two parents, some are mutants.

## Modes

- **Classic arena** — generations as described above, plain bots.
- **Social arena** — the same generations, but bots also carry ability genes and a scent.
- **Wild** — no generations. Bots reproduce on their own, die of hunger or old age, and the
  food supply limits their number. "Release" moves the best bots of an arena into a wild world.

## Genome

A bot is a finite-state automaton. Its genome is a rule table: for every pair
*(internal state, what the bot sees ahead)* it stores *(action, next state)*.

Classic layout:

- **Sees:** nothing, or the first object along its heading — food, poison, another bot or a
  wall — at distance 1 to 3. That makes 13 possible views.
- **Actions:** move forward, turn left 45°, turn right 45°, eat the cell ahead.
- Eating food gives energy; eating poison or stepping on it costs energy. Stepping on food
  tramples it without any gain.

Social layout (social arena and wild):

- **Sees** 18 views: nothing, own scent ahead, foreign scent ahead, and food, poison, wall,
  own bot or foreign bot at three distance classes (next, near, far). "Own" means the same
  scent gene.
- **Extra actions:** step forward leaving a scent mark; reproduce (wild only).
- **Abilities:** a fixed number of points spread over seven abilities, 0–5 each — vision
  (sight range), poison resistance, pheromone (how long marks last), smell (how far marks are
  sensed), sociality (herd warmth: a chance of a free tick per neighbour of the same scent),
  mind (how many internal states the bot can use) and reserve (how much energy it can hold).
  Mutation moves a point from one ability to another.

## Wild mode

- Reproduce with an empty cell ahead: one child, a copy that may mutate.
- Reproduce with a bot ahead: children crossed with it. If the partner is itself ready to
  reproduce, both pay and a litter of 1 to N children is born.
- A bot that fills up with energy divides even without the action.
- Statistics are collected per period of ticks instead of per generation.
- Patches of food can drift and dry out ("moving oases").

## App

- Field with pinch zoom and pan; zoom in to see a grid, each bot's heading and energy.
- Run / pause / single step, speeds from slow to 1, 10, 100, 1000 ticks per frame and "max".
- Colour bots by family, energy or scent; show scent marks on the ground.
- Tap a bot to see its state, its abilities on a radar chart and its whole rule table, follow
  it, or store its genome.
- Statistics: lifespan, population, births, scents and their grouping, abilities over time;
  CSV export.
- New simulation screen with all parameters; Release screen for moving arena bots to the wild.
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

Running in the background, a voice signal, sharing energy, catching the best wild bots back
into an arena with one tap, neural-network brains, editing the field by hand.
