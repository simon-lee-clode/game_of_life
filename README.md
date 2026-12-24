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

- **Sees** 18 views: nothing, two "feel" views, and food, poison, wall, own bot or foreign bot
  at three distance classes (next, near, far). "Own" means the same scent gene. With a climate
  the two feel views are "milder ahead" and "harsher ahead"; without one, and with scent marks
  switched on, they are "own scent" and "foreign scent".
- **Extra actions:** careful step (only onto an empty cell); reproduce (wild only).
- **Abilities:** a fixed number of points spread over seven abilities, 0–5 each. Mutation moves
  a point from one ability to another.
  - vision — sight range;
  - poison resistance;
  - fur — protects from cold, a burden in heat;
  - speed — a second action on some ticks, paid for, dearer in the cold;
  - herd — what own neighbours give: cheaper ticks, less poison damage, longer sight;
  - mind — how many internal states the bot can use;
  - fat — how much energy it can hold, plus a little insulation.

## Climate

Optional, for the social arena and the wild mode.

- Hot at the top, a band of constant mild temperature in the middle, cold at the bottom.
  The top and bottom edges are walls; left and right still wrap around.
- Seasons move the whole picture up and down over a year.
- A temperature that does not suit a bot makes every tick cost more.
- Food is more plentiful in the heat but rots there, partly into poison; in the cold it is
  rarer, comes in bigger portions and keeps.
- On the field: ground tinted by temperature; zoomed in, a pale rim shows fur, a bar shows
  energy against capacity, and the selected bot shows lines to its own neighbours and what
  its last tick cost.
- Statistics show a radar of abilities for each zone, so differences between the hot, mild
  and cold populations are visible directly.

## Wild mode

- Reproduce with an empty cell ahead: one child, a copy that may mutate.
- Reproduce with a bot ahead: children crossed with it. If the partner is itself ready to
  reproduce, both pay and a litter of 1 to N children is born.
- A bot that fills up with energy divides even without the action.
- Statistics are collected per period of ticks instead of per generation.
- Patches of food can drift and dry out ("moving oases").
- With a climate a taller field (for example 150 × 300) leaves room for all three zones.

## App

- Field with pinch zoom and pan; zoom in to see a grid, each bot's heading and energy.
- Run / pause / single step, speeds from slow to 1, 10, 100, 1000 ticks per frame and "max".
- Colour bots by family, energy or scent; show the climate on the ground.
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
Scent marks exist as a switch but no run so far has shown bots benefiting from them.
