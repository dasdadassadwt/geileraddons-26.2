<div align="center">

# GeilerAddons

A feature-packed **Hypixel SkyBlock** client mod for **Minecraft 26.2 (Fabric)** — featuring dungeon solvers, profit trackers, fishing/mining/farming/hunting helpers, visual overhauls, cosmetics, and an optional macro workspace.

**Discord:** [discord.gg/VmHPgB5Jyc](https://discord.gg/VmHPgB5Jyc) · **GitHub:** [dasdadassadwt/geileraddons-26.2](https://github.com/dasdadassadwt/geileraddons-26.2)

![Minecraft](https://img.shields.io/badge/Minecraft-26.2-brightgreen)
![Loader](https://img.shields.io/badge/loader-Fabric-blue)
![License](https://img.shields.io/badge/license-LGPL--3.0-blue)

</div>

---

## Quick Start

1. Install **Fabric Loader** and **Fabric API** for **Minecraft 26.2**.
2. Drop the `geileraddons` `.jar` into your `.minecraft/mods/` folder.
3. Launch the game and run **`/ga`** to open the Click GUI.

> **Note:** Many modules are under active development and start **disabled** by default. Modules marked with **⚠️** automate aiming, clicking, or movement — use them at your own risk on servers that forbid automation.

---

<details>
<summary><b>Commands</b> — quick reference</summary>

| Command | Description |
| --- | --- |
| `/ga` | Open the Click GUI |
| `/ga config export\|import\|save\|reload\|folder` | Manage `.gacfg.zip` config profiles and open the config folder |
| `/ga config copy` / `paste` | Copy your whole config to the clipboard as one line, or import one from the clipboard (shows what it holds first, then asks to confirm) |
| `/ga config share` / `get <code>` | Upload your config and copy a short share code (valid for 7 days), or import a friend's code |
| `/ga reset` | Open the guided factory reset screen |
| `/pv [player]` / `/ga pv [player]` | Open the SkyBlock Profile Viewer |
| `/ga dstats [player]` | Show a player's dungeon stats card in chat |
| `/ga cata [level] [player]` | Estimate Catacombs XP and S+ runs needed |
| `/ga routes` (`/ga sr`) | Control Secret Routes (`next`, `prev`, `cycle`, `pack`, `sync`, `reload`, `pb`, `record`) |
| `/ga hunting [fortune]` / `/ga fusion` | Open Hunting Methods or Shard Fusion screens |
| `/critters` (`/ct`) | Critter Safari tracker commands (`missing`, `share`, `prices`, `reset`, `testalert`) |
| `/ga waypoint` | Manage Waypoints (`add`, `list`, `remove`, `next`, `previous`, `reset`, `import`, `export`) |
| `/ga hollows` | Manage Crystal Hollows markers (`add`, `remove`, `list`, `clear`, `share`) |
| `/ga rename` | Open the client-side item renamer (`reset`, `list`, `export`, `import`) |
| `/ga discord` | Open in-game Discord Chat |
| `/ga ep [n]` / `/ga sb [n]` | Refill Ender Pearls (default 16) or Superboom TNT (default 64) from sacks |
| `/ga timer` | Control the shared countdown timer (`set`, `get`, `pause`, `resume`, `reset`) |
| `/ga termsim [type] [ping]` | Open the client-side Terminal Simulator |
| `/ga sim setpos\|ss\|i4\|stop` | Practice Simon Says or i4 locally |
| `/ga case` | Open the Dungeon Case Simulator |
| `/ga spin` | Open the custom lucky wheel |
| `/ga mouselock` | Toggle Farming Mouse Lock |
| `/ga profit <tracker> reset [total]` | Reset a Profit Tracker session or all-time total |
| `/ga shitter add\|remove\|check\|list` | Manage the shared Shitter List (aliases: `/ga sl`, `/gashitter`) |
| `/ga dungeonrec draft\|show\|hide` | Draft a Dungeon Guide route or show your last recorded boss path |
| `/ga pathfind <x> <y> <z> \| stop` | Run or stop the Pathfinder |
| `/ga areakiller` / `/ga area` / `/ga tiki` | Control Area Killer, painted areas, and Tiki Macro |

</details>

---

<details>
<summary><b>Features</b> — browse all modules by category</summary>

<blockquote>

<details>
<summary><b>Dungeons</b> — map, routes, Party Finder, F7/M7, solvers & simulators</summary>

<blockquote>

#### Map, Doors & Rooms

<details>
<summary><b>Dungeon Map</b> — 6×6 room map, secrets, exits & teammate markers</summary>

Movable 6×6 dungeon map showing room names, secret counts, doors, checkmarks, teammate markers, and an attached **Map Info** panel (score, secrets, deaths, crypts, Mimic/Prince/Bat). Supports **Reveal Unopened Rooms** (enabled by default), neutral placeholders before Mort speaks, and clipboard JSON/Base64 style import/export.

</details>

<details>
<summary><b>Map Auto Split</b> — highlights your class's clear rooms on the map</summary>

Requires **Dungeon Map**. Divides rooms fairly across clearers (Mage, Archer, Healer, Berserk, Tank) based on room size, secrets, and puzzle time. Can dim other classes' rooms, hide them completely, or draw per-class borders and shared room outlines.

</details>

<details>
<summary><b>Room Alerts</b> — subtitles and sounds on room/secret clear</summary>

Displays configurable **Cleared** and **Secrets Done** subtitles with independent colors and sounds once a room's map checkmark stabilizes. Fires once per room per run.

</details>

<details>
<summary><b>Box Doors</b> — highlights closed Wither and Blood doors</summary>

Boxes closed Wither and Blood doors (red without key, green once obtained) and draws a tracer to the next closed door along the Blood rush path: the key door on your current room, then the next one along the path. The open doorway into the Fairy room is marked in green until you enter it. Works with Dungeon Map off. Includes an optional **Filter by Blood Rush Class** toggle.

</details>

<details>
<summary><b>Glass Doors</b> — visually turns dungeon doors into glass</summary>

Locally projects glass blocks over Start, Wither, and Blood doors without modifying server state. Each door type has its own toggle and searchable replacement block picker; clears automatically when the door opens.

</details>

<details>
<summary><b>Key Pickup</b> — highlights Wither/Blood keys and alerts on pickup</summary>

Boxes and traces `Wither Key` and `Blood Key` armor stands, plays a spawn alert on new keys, and announces confirmed pickups in local/party chat or as a title.

</details>

#### Secrets & Routes

<details>
<summary><b>Secret Routes</b> — step-by-step secret routes, F7/M7 predev & room PBs</summary>

Full secret-routes engine with GitHub-synced packs (**FlameOfWar**, **3ppopka**) plus custom JSON packs in `config/geileraddons/secretroutes/routes/`. Advances automatically on clicks, item pickups, bat kills, and etherwarps. Includes F7/M7 **ADG** and **Classic** boss predev routes, **Etherwarp Aim Assist**, **Locked Chest Lever Finder**, per-room PBs/HUD, and a separate **Secret Route Recorder** in Dev. Managed via `/ga routes` (`/ga sr`) and keybinds.

</details>

<details>
<summary><b>Secret Count</b> — each party member's secrets when a run ends</summary>

Prints how many secrets everyone in the party found, you included, most first, with each name in the class colors set in Spirit Leap Menu. It reads each member's lifetime secret total at the start and end of the run through the same third-party profile API as Party Finder stats; a total that cannot be read shows as unknown.

</details>

<details>
<summary><b>Secret Clicked</b> — visual boxes and chime on secret interaction</summary>

Draws a box and plays a customizable chime whenever you click a secret chest/lever/skull, pick up a secret item, or kill a secret bat (no waypoint needed). Changes color on locked chests and includes separate boss-room toggles.

</details>

<details>
<summary><b>Bigger Secret Hitboxes</b> — easier-to-click dungeon secrets</summary>

Expands aiming/clicking hitboxes inside dungeons to a full block for levers, chests, Wither Essence, and Redstone Key skulls, and fills the mounted face for buttons. Movement collision is unchanged.

</details>

<details>
<summary><b>Dungeon Guide</b> — custom per-floor route editor and phase cues</summary>

Create and run custom multi-phase dungeon routes with box, ring, beacon, or text markers. Steps advance via manual press, radius, delay, chat phrase, or detected boss phase, and can trigger linked macros. Includes **Phase Outputs** (titles, HUD hints, sounds) and a per-floor stage manager.

</details>

<details>
<summary><b>Dungeon Auto Record</b> — record boss runs and draft routes</summary>

Records your boss fight movement, clicks, and phases locally (keeps the newest 10 runs). Run `/ga dungeonrec draft` to auto-generate Dungeon Guide steps for empty boss phases, or `/ga dungeonrec show` to draw your walked path.

</details>

#### Party Finder & Croesus

<details>
<summary><b>Custom Party Finder</b> — themed party browser with hover stats</summary>

Replaces the vanilla Party Finder and surrounding Catacombs menus with a themed card list showing floor codes, colored class levels, open classes, and your pinned party. Hovering a party loads member Cata levels and secrets. Includes search, smooth scrolling, and a **Vanilla** fallback button.

</details>

<details>
<summary><b>Party Finder Stats</b> — dungeon stats card in chat on join</summary>

Automatically scans joining Party Finder players and prints a bordered chat card with Cata level, class levels, MP, secret average, Normal/Master PBs, gear, and **Kick** / **PV** / **Leave Party** actions. Also usable manually with `/ga dstats [player]`.

</details>

<details>
<summary><b>Party Finder Listings</b> — overlays extra info on vanilla listings</summary>

Adds member count (`3/5`), floor tag (`F7`/`M7`), open classes in tooltips, and color-coded class levels directly onto the standard Party Finder menu.

</details>

<details>
<summary><b>Auto Kick</b> — per-floor Party Finder requirement enforcement</summary>

Configure separate F1–F7 and M1–M7 minimums for Cata, class level, class average, secrets, MP, PB (`m:ss`), bank, gear (Term/Hype/GDrag), and duplicate classes. Only runs as party leader; enable **Ask Before** for a clickable manual kick button instead of automatic kicks.

</details>

<details>
<summary><b>Croesus</b> — run tinting, chest profit breakdown & unclaimed HUD</summary>

Colors Croesus runs by status (unopened/opened/claimed), outlines Kismet-used runs, and displays a profit-sorted list of chests with **Odin 7-Day Average** or live Bazaar/LBIN prices. Also shows the net profit right-aligned in the title bar of opened dungeon reward chests, marks the top two profitable chests, and adds an unclaimed chest counter HUD with its own toggle.

</details>

<details>
<summary><b>Auto Croesus ⚠️</b> — automated Croesus chest claiming and Kismet rerolling</summary>

Press your configured key inside the Croesus menu to automatically open unclaimed runs and claim the most profitable chest above **Min Profit**. Supports **Use Chest Keys**, **Use Kismet** (per floor and profit threshold), and randomized click delays.

</details>

<details>
<summary><b>Chest Roll</b> — case-opening animation for dungeon reward chests</summary>

Plays a scrolling rarity-card animation with sound effects and a blurred backdrop when opening enabled chest tiers (Emerald+ by default), landing on the most valuable drop before revealing the normal menu. Skippable with any click or key; includes a **Test Roll** button.

</details>

<details>
<summary><b>Dungeon Case Simulator</b> — client-side chest roll simulator</summary>

Run `/ga case` to open a client-side menu for F1–F7 / M1–M7 chests using real first-roll drop rates (no essence). Supports opening 1–5 cases at once, **Auto Roll**, and persistent drop/time stats.

</details>

<details>
<summary><b>Rare Drop Rat</b> — celebratory rat animation on big dungeon drops</summary>

Displays a growing, shaking rat overlay when Necron's Handle, Wither Scrolls, or Fifth Master Stars appear in chat or reward chests.

</details>

#### Solvers & Simulators

<details>
<summary><b>Puzzle Solvers</b> — automatic solvers for all dungeon puzzles</summary>

Independent toggles for **Water Board** (with wrong-click `UNDO` labels and live **Water Path Preview**), **TP Maze**, **Ice Fill**, **Blaze**, **Creeper Beams**, **Three Weirdos**, **Quiz**, **Boulder**, and **Tic Tac Toe**. Includes optional **Puzzle Timers** with local PBs and **Draft Prompt** on puzzle fails.

</details>

<details>
<summary><b>Livid Solver</b> — highlights the real Livid</summary>

Marks the real Livid in F5/M5 and shows its invulnerability countdown.

</details>

<details>
<summary><b>Simon Says</b> — highlights button order and blocks wrong clicks</summary>

Displays button order (including Odin-style SS skip logic), optionally blocks wrong grid clicks and extra start clicks (Sneak overrides), prevents breaking device blocks, and announces progress/resets.

</details>

<details>
<summary><b>Auto Simon Says ⚠️</b> — aim assist, trigger bot, or auto-click for SS</summary>

Supports **Aim Assist** (pulls view), **Trigger Bot** (clicks when aimed at the right button), or **Auto** (turns and clicks automatically), plus **Auto Start** and **SS Skip**. Works in `/ga sim ss`.

</details>

<details>
<summary><b>i4 Helper</b> — F7/M7 4th device visual guide</summary>

Boxes completed (red) and active (green) blocks on the 4th device, marks the exact aim spot, previews upcoming open blocks, plays a completion jingle, and recovers instantly if you step back on the plate mid-device.

</details>

<details>
<summary><b>Auto i4 ⚠️</b> — automated aiming and shooting on the 4th device</summary>

While standing on the 4th device plate, aims at the active target's aim point (or prefires upcoming targets) and shoots automatically based on bow cooldown and reaction delay. Pauses on movement keys or Auto Mask. Works in `/ga sim i4`.

</details>

<details>
<summary><b>Arrow Align</b> — click counts and protection for Arrow Align</summary>

Shows remaining clicks per item frame (color-coded by count) and can block clicks on already-solved frames (hold Shift to override).

</details>

<details>
<summary><b>Terminal Solver</b> — custom grid GUI for Phase 3 terminals</summary>

Replaces terminal menus with a clean, clickable grid for Panes, Rubix, Numbers, Starts With, Select All, and Melody. Includes client prediction, first-click protection, Rubix right/left click replacement, optional **Aim Assist**, Melody click protection/auto-cursor, and **Analyse Terms** local recording.

</details>

<details>
<summary><b>Auto Terms ⚠️</b> — humanized terminal auto-solver</summary>

Requires **Terminal Solver**. Solves Panes, Rubix, Numbers, Starts With, Select All, and (optionally) Melody with humanized reaction delays, curved mouse movement, overshoot, tremor, and configurable speed presets.

</details>

<details>
<summary><b>Lever Aim Assist ⚠️</b> — aim pull or trigger bot for Phase 3 levers</summary>

Assists with Phase 3 section levers via **Pull** (partial aim assist) or **Trigger Bot** (rotates and right-clicks with randomized delay).

</details>

<details>
<summary><b>Terminal Simulator</b> — offline terminal practice</summary>

Run `/ga termsim [type] [ping]` to practice any F7 terminal client-side with simulated ping, personal bests, and full Terminal Solver compatibility.

</details>

<details>
<summary><b>Device Simulator</b> — practice i4 and Simon Says locally</summary>

Set a practice spot with `/ga sim setpos` and start with `/ga sim ss [ping]` or `/ga sim i4 [ping]`. Works in singleplayer (or optionally on your Private Island), simulates Terminator arrows, Goldor death ticks, mask procs, and auto-restarts, and saves local PBs.

</details>

#### F7/M7, Bosses, ESP & Trackers

<details>
<summary><b>Dungeon Mob ESP / Boss ESP / Class ESP / Trapped Chest ESP / Terminal ESP</b> — dungeon highlights</summary>

* **Dungeon Mob ESP:** Independent toggles for **Starred Mobs**, **Minibosses** (with Shadow Assassin tracer), and **Fels** (stationary & moving). Latches onto mob entities smoothly until death.
* **Dungeon Boss ESP:** Boxes every full-size Wither during the F7/M7 boss phase (not the small ones, under half the normal size) and known Mimic chests.
* **Dungeon Class ESP:** Highlights teammates with Spirit Leap class colors and draws overhead `[Class] Name` titles through the boss fight.
* **Trapped Chest ESP:** Boxes all trapped (Mimic) chests in dungeons.
* **Terminal ESP:** Outlines inactive Phase 3 terminals, including unloaded ones from Goldor's start line.

</details>

<details>
<summary><b>Spirit Leap Menu</b> — 2×2 teammate cards, live map & optional POVs</summary>

Replaces the Spirit Leap inventory with up to four centered, class-colored teammate cards (click or hotkey to leap; two of one class are ordered A–Z and the class key picks the first living one), custom arrival announcements/sounds, and an optional live **Show Dungeon Map** overlay. Also includes experimental **Show POVs** (renders teammate viewpoints; incompatible with Sodium/Iris/Distant Horizons).

</details>

<details>
<summary><b>Run Splits</b> — Blood, Camp, Portal, boss phases & PBs</summary>

Tracks Blood, Camp, Portal, floor-specific boss phases, F7/M7 S1–S4, and total run time. Always shows real time; **Show Server Ticks** (gray brackets, white numbers), **Show Local PB** (orange brackets, light-orange numbers) and **Show Time Lost** (red `+x`) each add their own column, in any combination. The run ends on the end-of-run score lines, so the timers stop when the run is over.

</details>

<details>
<summary><b>Score Titles & Blessing Display</b> — score alerts and active blessings</summary>

* **Score Titles:** Fires customizable titles, chat alerts, and sounds at 270 and 300 score (with Paul toggle).
* **Blessing Display:** Movable HUD listing active dungeon blessings from the tab list.

</details>

<details>
<summary><b>Blood Camp</b> — Watcher wave predictions and health bar</summary>

Tracks Watcher mobs, predicts first- and later-wave spawn locations with boxes/tracers/timers, and displays a **Watcher Bar** health estimate.

</details>

<details>
<summary><b>Invincibility Timer & Auto Mask ⚠️</b> — mask cooldowns, Poop Pop & auto-swapping</summary>

* **Invincibility Timer:** Movable HUD and active-window countdown for Bonzo Mask, Spirit Mask, and Phoenix procs, optional **Show On Item** slot fill, **Party Announce**, and the **Poop Pop** totem-style animation on proc.
* **Auto Mask ⚠️:** On Bonzo/Spirit proc, optionally casts a fishing rod (for Phoenix autopet), runs `/stats`, and swaps to your other mask automatically.

</details>

<details>
<summary><b>Tick Timers, Fire Freeze & Relic Timer</b> — server-tick boss countdowns</summary>

* **Tick Timers:** Separate movable HUDs for Goldor (tick + start) and Storm (Pad, Lightning, PY, Tick).
* **Fire Freeze Timer:** M3/F3 Professor countdown to the exact Fire Freeze Staff timing.
* **Relic Timer:** 45-tick countdown from Necron's death to M7/F7 relic spawns.

</details>

<details>
<summary><b>Wither Dragons, King Relic & Dragon Stack Aimer</b> — M7 Phase 5 suite</summary>

* **Wither Dragons:** Spawn timers, dragon boxes, optional statue boxes, first-spawn tracer, health, titles, and alive-time PBs.
* **King Relic:** Draws a beam and tracer to your held relic's cauldron and tracks placement PBs.
* **Dragon Stack Aimer:** Marks arrow-stack aim spots and displays a ping-adjusted run timer.

</details>

<details>
<summary><b>Terminal Stats, Titles, Times & Melody Message</b> — terminal tracking</summary>

* **Terminal Stats & Titles:** Per-player terminal breakdown and customizable terminal title overlays.
* **Terminal Times:** Prints solve times with PBs and Goldor section splits (requires **Terminal Solver**).
* **Melody Message:** Announces Melody start and progress percentages in party chat.

</details>

<details>
<summary><b>Mimic Announcer, Terracotta Timer, Spirit Bear, Boss Bar Percent & Hide F7 Boss Sounds</b> — boss QoL</summary>

* **Mimic Announcer:** Sends `Mimic Killed!`, `Prince Killed!`, and `Bat Killed!` to party chat.
* **Terracotta Timer:** F6/M6 respawn countdown above each terracotta pot.
* **Spirit Bear:** F4/M4 lamp counter and 3.4s spawn timer HUD.
* **Boss Bar Percent:** Appends boss health percentage to dungeon boss bars.
* **Hide F7 Boss Sounds:** Drops or volume-caps loud F7/M7 boss noises.

</details>

<details>
<summary><b>Instance Requeue</b> — automatic post-run requeue</summary>

Sends `/instancerequeue` after a configurable delay when `> EXTRA STATS <` appears (party leader only). Automatically pauses if anyone leaves or is kicked, and can optionally announce kicks.

</details>

<details>
<summary><b>Dungeon Profit Tracker</b> — opened chest & Croesus profit per floor</summary>

Tracks actually opened dungeon reward chests and Kismet Feather rerolls per floor, pairing each opened chest (in-dungeon or later at Croesus) with its exact run duration recorded silently by Run Splits even when the Run Splits HUD is off. Supports clickable **Session** / **Total**, **Mode** (`All`, `Normal`, `Master`), and **Floor** (`Auto`, `All`, `E`, `1`–`7`) filters directly on the panel to calculate aggregated item counts, average run time, costs, and coins/hr for any floor or combination of floors. Appears only in dungeon reward chests and the Croesus menu. Includes a background, chunked **Import From Logs** action to extract past chests from Minecraft logs without lag.

</details>

<details>
<summary><b>Shitter List</b> — shared party warning list</summary>

Flag teammates with `/ga shitter add <name> <reason>` (aliases `/ga sl`, `/gashitter`). Each reporter keeps one entry per player (re-adding overwrites your previous reason). When a flagged player joins your party, displays a `<Name> is a shitter` title and a scrollable chat list (max 5 entries per page with `[◀ Prev]` / `[Next ▶]` buttons) showing who reported them and why. Reports are shared with other mod users through the General **Share Shitter List** and **Show Shitter List** switches (both off by default) on the configurable periodic sync timer (default 3 min, min 3 min) with a clean-exit flush for unpushed edits.

</details>

</blockquote>
</details>

<details>
<summary><b>Hunting</b> — Critter Safari, Torrhus Canyon, Galatea, Shards & Fusion</summary>

<blockquote>

<details>
<summary><b>Critter Tracker</b> — live Safari dex, missing list, trades & coins/hr</summary>

Tracks your current Safari run across three movable panels: **Critter Progress** (dex, biome bars, walls/mounds, live Bazaar shard value & coins/hr), **Critter Missing** (uncaught critters in your current biome), and **Critter Hunter Trades** (nearest first). Also supports nearby critter counts and `/critters` (`/ct`) commands.

</details>

<details>
<summary><b>Critter Markers</b> — Safari walls, bee spots, mounds & hidden mobs</summary>

Color-coded biome markers for Snooper/Troodon walls, Bee spots, Rockmite mounds, Hunter trades, and boxes for Bloodbats, Duplicos, Hideonwalls, and Hideonfloors (green shulker boxes). Includes a **Depth Check** toggle.

</details>

<details>
<summary><b>Critter Alerts</b> — encounter, milestone, Macaw & Hunter trade calls</summary>

Alerts for Gemzie/Wumpa/Doomspiral encounters, biome completion, Macaw/Bluebird/Parakeet spawns, Hunting Hotspots, and Hunter trades. Supports rate-limited party/all chat sharing compatible with Critter Mod.

</details>

<details>
<summary><b>Capsule Predict, Critter Predict & Safari Map</b> — capsule landing spot, aim markers and a map</summary>

Both work in the Critter Safari while you hold a Critter Capsule. You still aim and throw yourself.

* **Capsule Predict:** Shows the capsule's path as a solid arc and rings on the block it lands on, and boxes the critter when the throw would hit one.
* **Critter Predict:** Draws a marker to aim at for each critter in range, with a line to the spot where the critter will be. It follows curves, walls and ground, and turns green when you aim at it. No marker means a block is in the way or the critter is out of range. Turn off critters you don't want in the four biome sections.
* **Safari Map:** A movable Critter Safari map on your HUD with you as an arrow and nearby critters as icons.

</details>

<details>
<summary><b>Safari Floor Drops, Hideyho Finder & Sparkling Critter</b> — rare Safari finders</summary>

* **Safari Floor Drops:** Boxes floor drops dynamically as they spawn and clears once picked up.
* **Hideyho Finder:** Sweeps the Haunted biome to box Hideyhos through walls by skin/name.
* **Sparkling Critter:** Boxes rare sparkling critters with species labels, optional tracers, and one-time party coordinate callouts.

</details>

<details>
<summary><b>Tiki Helper</b> — Sneaky Tiki waypoints and click solver</summary>

Active only in Torrhus Canyon. Boxes saved Tiki spots (green active, red empty), floats optimal click instructions (`+3` left, `-2` right) above heads, and highlights the next skull to click through walls.

**Wrong Clicks** (off by default) handles clicks that do not match the solution. **Block** drops a wrong button, a click on the wrong head and extra clicks before anything is sent. **Replace ⚠️** turns a wrong button into one click with the right one, once per hold, and still drops the rest. A replaced right click also uses the item in your hand.

**Spawn Audio** (on by default) plays a part of an audio each time you wake a Tiki. **Part Length** (2 s) sets how much plays. The next Tiki within **Continue Within** (8 s) goes on where the last part stopped; a later one starts over. **Spawn Sound** picks the bundled phonk, any game sound, or your own `.ogg`/`.wav` from `config/geileraddons/sounds/`; **Volume** sets its loudness. **Overlap** (off by default) lets a part finish while the next one plays, instead of cutting it.

</details>

<details>
<summary><b>Queen Ant Alert & Blue Jay ESP</b> — Torrhus Canyon hunting helpers</summary>

* **Queen Ant Alert:** Title, sound, box, tracer, label, and optional party coords when a Queen Ant spawns.
* **Blue Jay ESP:** Boxes Blue Jays color-coded by alert state (red seen, yellow settling, green ready to lasso).

</details>

<details>
<summary><b>Lasso (with Auto Reel ⚠️)</b> — stamina HUD and reel alerts</summary>

Movable stamina bar HUD with `REEL NOW` prompts matched to your lasso tier, plus sound/title alerts. Optional **Auto Reel ⚠️** right-clicks automatically with randomized reaction and hold delays.

</details>

<details>
<summary><b>Hunting Methods</b> — shard coins/hr comparison table</summary>

Open via `/ga hunting [fortune]`. Tracks live Bazaar prices, coins/hr after tax at both the sell-offer and the instant-sell price (the **Offer/h** and **Insta/h** columns), and coins lost vs. the best method for any shards you add. Supports custom kills/hr, shards/kill, Hunting Fortune scaling, and grouping multi-shard mobs together.

The **Shards** button opens a list of every shard caught from mobs with a Black Hole, Lasso or Fishing Net: how each is caught, its sell-offer and instant-sell price (click a price column to sort), a search by mob or shard name, and filters by obtain method (several at once show shards from any of them). Shards that also come from lathering Honeycomb on trees are not listed. Hover a row for its mobs and other sources.

</details>

<details>
<summary><b>Shard Fusion & Fusion Keybinds</b> — profit-ranked fusion planner</summary>

* **Shard Fusion (`/ga fusion`):** Ranks 1–5 step shard fusion routes by profit, profit/hr, profit %, or 7-day sales using live order books. Generates shopping lists, ordered steps, and supports **Pin to HUD**.
* **Fusion Keybinds:** Dedicated hotkeys for **Repeat Fusion** and **Confirm Fusion** inside Fusion menus.

</details>

<details>
<summary><b>Attribute Menu Helper, Hunting Box Value & Hunting Axe Blocker</b> — shard & menu QoL</summary>

* **Attribute Menu Helper:** Adds shards/coins needed for next level and max to tooltips, plus a scrollable side panel in the profit tracker look: shard skulls, rarity colors, one list at a time (**Cheapest List**: Next Level, To Max or To Unlock) and `List:` / `Pages:` links that change on click.
* **Hunting Box Value:** Lists after-tax Bazaar values for shards across all visited Hunting Box pages (or the open page) in the profit tracker look: shard skulls, rarity colors, scrolling, and `Price:` (Instant Sell / Sell Offer) and `Pages:` links that change on click. Right-clicking a shard to extract it keeps its line until the item shows in that slot again.
* **Hunting Axe Blocker:** Right-click a Huntaxe in your inventory to toggle blocking right-clicks with it.

</details>

<details>
<summary><b>Accessory Helper</b> — Accessory Bag Coins/MP optimizer & /recipe quick search</summary>

* Scans all visited Accessory Bag pages and cross-references the full item list to rank missing accessories, next-tier upgrades, Recombobulators, Enrichments, and unbuyable/soulbound items in a scrollable side panel docked to the left of the inventory.
* Clickable `Type:` (`Best MP/Coin`, `Missing`, `Upgrades`, `Enrichments`, `Unbuyable`), `Price:` (`Cheapest`, `Lowest BIN`, `Craft Cost`, `3-Day Avg`), and `Soulbound:` (`Bottom`, `Top`, `Hidden`) controls.
* Left-click any row to search `/ah` (or `/bz` for Bazaar items), right-click to open `/recipe`, and right-click any ingredient or output inside `/recipe` to search it on the Bazaar or Auction House.

</details>

<details>
<summary><b>Hunting Profit Tracker</b> — live shard profit HUD</summary>

Tracks shard drops, loot shares, and floor drops with live Bazaar pricing and coins/hr. See **Profit Trackers** under Miscellaneous for shared controls.

</details>

</blockquote>
</details>

<details>
<summary><b>Farming</b> — Garden plots, pests, visitors, composter, milestones & keybinds</summary>

<blockquote>

<details>
<summary><b>Garden Plots & Garden Command Keybinds</b> — fast plot navigation</summary>

* **Garden Plots:** Shows a clickable 5×5 plot grid beside your inventory (open `/desk` → Configure Plots once to sync) with blinking red pest alerts and quick `/desk`, `/warp garden`, and `/setspawn` buttons.
* **Garden Command Keybinds:** Assign direct world-view hotkeys for Barn, Desk, Warp Garden, Set Spawn, and Plots 1–24.

</details>

<details>
<summary><b>Garden Keybinds & Mouse Lock</b> — comfortable farming controls</summary>

* **Garden Keybinds:** Remap movement/attack/use keys exclusively while holding a farming tool in the Garden.
* **Mouse Lock (`/ga mouselock`):** Locks camera rotation so your farming angle never drifts.

</details>

<details>
<summary><b>Pest Suite (Highlighter, Finder, Spawn, Timer, Trap)</b> — complete pest toolkit</summary>

* **Pest Highlighter:** Boxes, rings, traces, and labels every Garden pest by head texture.
* **Pest Finder:** Clickable infested plot HUD list, a **Teleport Hotkey**, and borders and labels on every infested plot, in or out of it, kept from chat, the Pests widget and the scoreboard until the plot is clean (configurable by held item). Its **Pest Waypoint** option extends your vacuum tracker's particle trail into a `Pest Guess` waypoint and beam.
* **Pest Spawn:** Custom spawn titles, sounds, and compact clickable `/plottp` chat messages.
* **Pest Timer:** Tracks pest cooldown, time since last spawn, average interval, and customizable warnings (with Finnegan support).
* **Pest Trap:** Alerts (all on by default) when traps are full, out of bait, or unplaced, plus a **Release All** hotkey.

</details>

<details>
<summary><b>Spray, Bonus Chance, Stereo Harmony & Mantid Kill Display</b> — Garden buff HUDs</summary>

* **Spray:** Tracks active plot spray timers, expiration notices, and Sprayonator plot borders.
* **Bonus Chance Display:** Displays your Bonus Pest Chance stat from the tab widget.
* **Stereo Harmony:** Shows the active vinyl, boosted pest, and drop crop.
* **Mantid Kill Display:** Tracks your 10-minute Mantid reforge pest kill stacks (`n/20`).

</details>

<details>
<summary><b>Crop Milestones, Crop Fever Timer & Rare Crop Title</b> — crop progress & drops</summary>

* **Crop Milestones:** Live HUD showing tier, progress, ETA, crops/min, and blocks/sec (open `/cropmilestones` once to seed).
* **Crop Fever Timer:** 60-second countdown HUD on Crop Fever proc.
* **Rare Crop Title:** Title and sound on `RARE CROP!` / `VERY RARE CROP!` drops.

</details>

<details>
<summary><b>Visitor Shopping List & Visitor Message Hider</b> — Garden visitors</summary>

* **Visitor Shopping List:** Aggregates missing items across open visitor menus with Bazaar Instabuy costs; click any item to copy the missing amount and run `/bz <item>` (highlights the match in green).
* **Visitor Message Hider:** Hides visitor arrival announcements in chat.

</details>

<details>
<summary><b>Composter Display & Greenhouse Helper</b> — Garden utilities</summary>

* **Composter Display:** HUD showing time left, organic matter, fuel, stored compost, and empty ETA (can also show outside the Garden) with low-resource alerts.
* **Greenhouse Helper:** Colors Crop Diagnostics slots, tracks growth stage timers across relogs, and includes a **Phantomleaf Solver** using bass-drum hints.

</details>

<details>
<summary><b>Farming Profit Tracker</b> — crops, pests & Pest Fortune timer</summary>

Tracks crop/pest drops, spray costs, and includes a **Pest Fortune** countdown timer after emptying your vacuum bag at the Pesthunter.

</details>

</blockquote>
</details>

<details>
<summary><b>Fishing</b> — bobber & hook timers, bait, sea creatures, Crimson Isle & lava</summary>

<blockquote>

<details>
<summary><b>Fishing Bobber Timer & Fishing Hook Display</b> — cast and bite HUDs</summary>

* **Fishing Bobber Timer:** Movable `Bobber: 5.3s` timer (can start on cast or liquid touch).
* **Fishing Hook Display:** Mirrors the vanilla hook countdown and `!!!` bite prompt as a large movable HUD with an optional bite sound, a Ping Adjuster (off by default, with a configurable **Ping Delay (ms)** slider where `0` uses live ping) that subtracts ping from the countdown and triggers `!!!` earlier, and an optional Auto Hook with pre-fire or randomized reaction delay, Always / Hold Right Click (cancels normal right-clicks while armed) / Hold Keybind activation, post-reel Hyperion (1–5 clicks with per-click delays) or Flaming Flay (None / Once / Twice with per-hit delays) actions, and Auto Recast.

</details>

<details>
<summary><b>Fishing Bait</b> — remaining bait HUD and warnings</summary>

Reads your last hotbar slot to display remaining bait count and icon, firing title/sound/chat alerts when bait runs out or switches.

</details>

<details>
<summary><b>Sea Creature Alerts & Sea Creature Cap</b> — rare catches and cap tracking</summary>

* **Sea Creature Alerts:** Titles, sounds, green boxes, nearby alerts, and optional party announcements (with double-hook tags) for 23 rare sea creatures.
* **Sea Creature Cap:** Movable `Sea Creatures: n/cap` counter tracking creatures reeled in near your bobber.

</details>

<details>
<summary><b>Geyser Fishing, Hotspot Radar & Wormhole Finder</b> — island fishing helpers</summary>

* **Geyser Fishing:** Boxes Crimson Isle trophy-fishing geysers and hides particles around your bobber.
* **Hotspot Radar:** Extrapolates the Hotspot Radar's flame trail into a `HOTSPOT` waypoint with distance and tracer.
* **Wormhole Finder:** Matches Froggles arrows to wormholes with purple boxes, tracers, and closure alerts.

</details>

<details>
<summary><b>Lava Replacement & Fishing Profit Tracker</b> — visibility and earnings</summary>

* **Lava Replacement:** Purely visual replacement rendering lava as water (Crimson Isle, Kuudra, Catacombs, or everywhere) so bobbers stay readable.
* **Fishing Profit Tracker:** Tracks fished drops, coins, and trophy fish (priced as Magma Fish fillets).

</details>

</blockquote>
</details>

<details>
<summary><b>Mining</b> — commissions, powder, HotM, Crystal Hollows, Glacite & solvers</summary>

<blockquote>

<details>
<summary><b>Mining Commissions, Mining Powder & HotM Tree Helper</b> — core mining HUDs</summary>

* **Mining Commissions:** Movable HUD of active commissions plus green highlights for completed ones in the Commissions menu.
* **Mining Powder:** Tracks Mithril, Gemstone, and Glacite powder with session gain/hr and a **Drill Fuel Bar**.
* **HotM Tree Helper:** Shows perk levels on slots, highlights maxed/affordable perks, and adds powder-spent/to-max/next-N-levels info to tooltips.

</details>

<details>
<summary><b>Crystal Hollows Helper, Powder Chests & Metal Detector</b> — Crystal Hollows suite</summary>

* **Crystal Hollows Helper:** Detects structures from loaded chunks and sidebar, marks the Nucleus, prompts to save chat coordinates, adds a movable Hollows map, and supports `/ga hollows`.
* **Powder Chests:** Boxes your nearby powder chests with age/time-left coloring and an optional line to the nearest chest; can hide the chest chat lines.
* **Metal Detector:** Solves Mines of Divan treasure locations from your readings.

</details>

<details>
<summary><b>Mineshaft Timer, Corpse Finder & Glacite Guide</b> — Glacite Tunnels & Mineshafts</summary>

* **Mineshaft Timer:** Tracks current, last, and best Mineshaft times.
* **Corpse Finder:** Boxes Lapis, Mineral, Yog, and Vanguard corpses through walls with optional tracers and **Hide Looted**.
* **Glacite Guide:** Draws color-coded routes through the Glacite Tunnels to your commission or gemstone target (triggered by left-clicking Royal Pigeon or automatically).

</details>

<details>
<summary><b>Heat and Cold, Goblin Highlighter, Mining Events, Solvers & Profit Tracker</b> — Dwarven & general mining</summary>

* **Heat and Cold:** Mutes high-heat audio in Crystal Hollows and adds a blue screen overlay above your Glacite cold threshold.
* **Goblin Highlighter:** Boxes your Golden/Diamond Goblins and Goblin Raid Superprotectrons.
* **Mining Events:** Reads the active event from the boss bar, with start, goblin, and Don Expresso alerts on chosen islands.
* **Mining Solvers:** Solves **Fetchur**, **Puzzler**, and **Fossil Excavator**.
* **Mining Profit Tracker:** Tracks sacks, corpses, excavations, Nucleus runs, and powder chests.

</details>

</blockquote>
</details>

<details>
<summary><b>Foraging</b> — HotF, Sweep overlay, trees, temples & highlights</summary>

<blockquote>

<details>
<summary><b>HotF Tree Helper</b> — Heart of the Forest slot & tooltip info</summary>

Displays perk levels and enabled/disabled/locked highlights on Heart of the Forest slots, shows tokens on the heart, and adds Forest/Desert Whispers spent, to-max, and next-N-levels costs to tooltips.

</details>

<details>
<summary><b>Sweep Overlay</b> — previews logs cut by your next swing</summary>

Boxes the exact logs your next axe swing will break based on your tab-list **Sweep** stat and tree type (Fig, Mangrove, Helix, Hub/Park). Includes a **Thrown Axe Overlay** showing the throw arc and landing tree.

</details>

<details>
<summary><b>Tree Broken Notifier</b> — titles and chat decluttering for felling & gifts</summary>

Shows separate customizable titles and sounds for tree gifts and `TIMBER!`/`PETALFALL!` (supports `{tree}` placeholder), with options to hide the chat spam while still counting gifts.

</details>

<details>
<summary><b>Foraging Highlights, Temple Puzzles, Tuner Solver & Profit Tracker</b> — island utilities</summary>

* **Foraging Highlights:** Boxes Sea Lumies (configurable minimum pickles), Ruby Veilshrooms, and full Honeyhives (with distance labels) on their respective islands.
* **Temple Puzzles:** Shows click counts for the Forest Temple terracotta floor and button press order + statue arrows for the Desert Temple.
* **Tuner Solver:** Displays click counts (`+3` right, `-2` left) on Tune Frequency color, speed, and pitch buttons.
* **Foraging Profit Tracker:** Tracks tree gifts, logs, Stretching Sticks, whispers, and trees/hr. Logs only count while tree gifts come in.

</details>

</blockquote>
</details>

<details>
<summary><b>Combat & Slayer</b> — slayers, mob ESP, damage HUDs, Crimson Isle & clickers</summary>

<blockquote>

#### Slayers

<details>
<summary><b>Slayer Alerts, Boss Highlight & Slayer HUD</b> — universal slayer tools</summary>

* **Slayer Alerts:** Customizable chat, title, and sound alerts for your own boss and nearby miniboss spawns.
* **Slayer Boss Highlight:** Smoothly boxes your boss and minibosses (optional **Hide Sven Pup Name Tags**). **Hide Boxed Mobs** leaves only their boxes, and **Hide Other Mobs During Boss** removes every mob outside the fight from view; hitboxes stay. Boss effects such as damage-area beams stay visible.
* **Slayer HUD:** Vanilla-style boss bar with health-phase notches, movable **Phase List**, fight/phase timers, and spawn/kill time chat summary.

</details>

<details>
<summary><b>Enderman, Blaze, Wolf & Vampire Slayer</b> — boss-specific helpers</summary>

* **Enderman Slayer:** Yang Glyph alerts, flying/landed beacon boxes + 5s countdown + tracer, Nukekubi skulls, and laser timer.
* **Blaze Slayer:** Shield attunement colors on boss/demons, purple fire pillar boxes/tracers/countdowns, and **Hide Fight Visuals**.
* **Wolf Slayer:** Marks the real possessed Sven T5 Alpha Chief immediately (`HIT <name>`), optionally hides fake chiefs, and tracks Vulnerable/Protected/Bloodfrenzy timers. Includes a local **Wolf Slayer Recorder** research tool.
* **Vampire Slayer:** Warnings, boxes, and tracers for Twinclaws ice, Steak Stake, Blood Ichor, and Killer Springs.

</details>

<details>
<summary><b>Slayer, Ghost, Dragon & Diana Profit Trackers</b> — combat earnings</summary>

Dedicated session/total profit panels for Slayers (`/ga slayerprofit`), Ghosts in The Mist (with kill combo & Magic Find), Dragons (per-dragon loot minus eyes), and Diana rituals.

The **Diana Profit Tracker** adds a **Mayor** view next to Session and Total: it counts the current mayor term and starts over when the next election ends. It counts burrows and dug-out mobs (with each creature's share), can show since stats (mobs since Inquisitor, Inquisitors since Chimera, Minotaurs since Stick and more), keeps lootshared rare drops on their own lines unless **Merge Lootshare Lines** is on, skips the items in **Excluded Items** (Crown of Avarice by default) and can keep the session over a restart. `/ga diana events` lists every past term with its profit, burrows per hour and mobs; pick two to compare them.

</details>

<details>
<summary><b>Sphinx Solver</b> — Diana's Sphinx question</summary>

Highlights the right answer to the Sphinx's question in green. With **Click Anywhere**, a left click anywhere while chat is open answers it; **Auto Answer** answers by itself after a random delay between **Min Delay** and **Max Delay**.

</details>

#### Mobs, Weapons & Crimson Isle

<details>
<summary><b>Mob Highlight & Rare Mob Highlighter</b> — custom and preset mob ESP</summary>

* **Mob Highlight:** Build unlimited per-island mob highlights by name or entity type with custom outline/fill colors, depth check, and nested folders.
* **Rare Mob Highlighter:** Preset boxes, labels, tracers, titles, sounds, and optional party callouts for Zealots, Special Zealots, Endstone Protectors, Arachne, Crimson Isle bosses, Vanquishers, Diana mobs, and Scathas.

</details>

<details>
<summary><b>Damage Indicator, Compact Damage & Hide Damage Splash</b> — combat feedback</summary>

* **Damage Indicator:** Floating boss health, phase indicators, DoT/healing, Shuriken/Twilight status, slayer-specific timers, and Time to Kill. Its Diana switches show the missing shuriken warning and the shared mob despawn timer under the label (off: they float on the mob).
* **Compact Damage:** Formats damage numbers (`3.825k`) with a crit color gradient.
* **Hide Damage Splash:** Hides all SkyBlock damage numbers.

</details>

<details>
<summary><b>Cocoon Alert, Legion Display, Lootshare Range, Gyro Wand, Ragnarock, Quiver & Ghost Vision</b> — combat utilities</summary>

* **Cocoon Alert:** Alerts when cocooning a slayer boss, rare sea creature or rare Diana mob (optional party message for Diana) and shows a ~6.4s hatch countdown over cocoons.
* **Legion Display:** HUD showing nearby Legion players, Bobbin' Time bobbers, armor bonus, and an optional 30-block sphere.
* **Lootshare Range:** Draws a 30-block sphere around rare mobs/sea creatures (turns green inside) with hit/not-hit status.
* **Gyro Wand:** Shows the 10-block landing zone and 30s cooldown color.
* **Ragnarock:** Alerts on cast/cancel and displays strength gained.
* **Quiver Display:** HUD displaying equipped quiver and remaining arrows.
* **Ghost Vision:** Boxes Dwarven Mines ghosts, strips charged swirls, and can render them as visible creepers.

</details>

<details>
<summary><b>Ashfang, Matriarch, Reputation & Dojo Helper</b> — Crimson Isle combat</summary>

* **Ashfang Helper:** Color-codes Ashfang blazes, marks Gravity Orbs and Blazing Souls, hides fight clutter, and adds Freeze/Reset timers.
* **Matriarch Helper:** Highlights Heavy Pearls in Belly of the Beast and draws an ordered path to the exit.
* **Reputation Helper:** Tracks daily Crimson Isle faction quests, minibosses, Kuudra tiers, quest markers, and Rescue paths.
* **Dojo Helper:** Visual helpers for all 7 Crimson Isle Dojo tests (Force, Stamina, Mastery, Discipline, Swiftness, Control, Tenacity).

</details>

<details>
<summary><b>Auto Clicker ⚠️ & Trigger Bot ⚠️</b> — automated clicking</summary>

* **Auto Clicker ⚠️:** Randomized CPS left/right/custom clicker with natural pauses while holding a trigger key (never clicks in menus).
* **Trigger Bot ⚠️:** Automatically left-clicks targeted living mobs under your crosshair after a randomized reaction delay, with a mob-type picker and optional Hold Key / attack cooldown wait.

</details>

</blockquote>
</details>

<details>
<summary><b>Diana Burrows, Warp, Mob Highlight, Mob Sharing, Rare Mob Spawn & Drop Announcer</b> — Griffin burrows and Diana mobs</summary>

* **Diana Burrows:** While you dig on the Hub, marks the Griffin burrows around you from their particles: Start, Mob and Treasure in their own colours (unknown until the kind shows), a line to the nearest one, optional Depth Check. Spade Guess marks the exact burrow your spade points at from its trail (Remember Old Guesses keeps earlier ones). Arrow Guess follows the dust arrow a dug burrow shows to the next one, with sub-guesses along the arrow, an optional fail title, and a one-time chat hint with a click for `/pq extreme` when your spade shows no trail. Waypoints show their chain step (2/4) and chain ends get their own colour; the line goes to the best next stop (the nearest within 130 blocks, farther out the one that reaches a group soonest, a chain end after the burrows around it), with an optional Chain Panel and a Use Spade title when a chain ends with nothing close. Burrows stay while your spade is away, a dug Mob burrow reads "Mob - click again" until you finish it, and guesses inside houses or in mid-air are dropped. Burrows and guesses disappear when dug or gone; `/ga diana clear` clears them.
* **Diana Warp:** Suggests the Hub warp closest to the next burrow (Title, Subtitle or Panel) and sends it on your Warp Key. Each warp has a switch, and a warp Hypixel refuses as not unlocked turns itself off. Don't Warp Within keeps you flying when any burrow or guess is close, and Warp By Travel Time also weighs the warp against how fast you fly.
* **Diana Mob Highlight:** Glow, box or both on Inquisitors, King Minos, Manticores and Sphinxes (each with its own switch and colour) and on the common Diana mobs you dug out, with optional tracers and Hide Original Mob for boxes. Siamese Lynx glows the cat you can hit right now (Hide Wrong Cats hides the other), and Shuriken Alert puts a crossed-out shuriken on rare mobs no Extremely Real Shuriken has hit yet.
* **Diana Mob Sharing:** Sends your rare mob's coordinates to Party, Guild, Co-op or All chat when it spawns or on your Share Key (once every 5 s), and turns the ones others share in party chat (optionally all chat) into waypoints with a title and sound for 75 s, removed early when they say it died. Focus hides burrow waypoints while a rare mob is up, and Despawn Timer counts down those 75 s on the mob.
* **Rare Mob Spawn:** A big title and your own party message when you dig out an Inquisitor, King Minos, Manticore or Sphinx, and a Kill Timer panel from spawn to death with the time in chat, your personal best per mob and an optional party message.
* **Diana Drop Announcer:** Announces your rare Diana drops (Chimera, Shimmering Wool, Manti-core, Fateful Stinger, Brain Food, Looting 7, Minos Relic, Daedalus Stick) in chat, as a title and in party chat, each with its own switch and message. Messages take `{mf}`, `{amount}` (your count this mayor), `{since}` (mobs it took), `{price}`, `{percentage}` and `{lstext}` (lootshares), with `&` colours that party chat drops. It can also say how many mobs a rare mob took ("Took 120 mobs to get a Minos Inquisitor!"). Counts come from the Diana Profit Tracker.

</details>

<details>
<summary><b>Kuudra</b> — all 6 Kuudra phase helpers</summary>

<blockquote>

<details>
<summary><b>Kuudra Info</b> — boss box and health HUD</summary>

Boxes Kuudra and shows his health overhead and on a movable HUD (supports the 240M T5 scale).

</details>

<details>
<summary><b>Pearl Waypoints</b> — timed pearl landings with pre callouts</summary>

Displays timed pearl throw spots for your lobby side and dynamically updates landings when teammates call missing pres (`No Equals!`, `No Triangle!`, etc.) in party chat.

</details>

<details>
<summary><b>Supply Helper & Kuudra Waypoints</b> — crates, piles & safe spots</summary>

* **Supply Helper:** Marks supply crates (`Pick Up!`), delivery piles, and collection timestamps.
* **Kuudra Waypoints:** Marks safe spots during supplies plus DPS and skip spots in boss phases.

</details>

<details>
<summary><b>Build Helper & Danger Zone Alert</b> — build tracking and tentacle dodge</summary>

* **Build Helper:** Shows builders and build %, colors unfinished piles by progress, and triggers a `Go to stun` alert at your chosen threshold on T3+.
* **Danger Zone Alert:** Displays `Jump!` when standing on tentacle danger terracotta during fight phases.

</details>

</blockquote>
</details>

<details>
<summary><b>Visual & Cosmetics</b> — Click GUI, Cosmetics, Main Menu, HUDs, Camera & Render</summary>

<blockquote>

#### Theme, Menus & Markets

<details>
<summary><b>Theme & Click GUI</b> — unified styling, Modern/Classic layouts & HUD editor</summary>

Single 5-color theme system with 10 presets (default **Onyx**) that automatically keeps text readable across menus and HUDs. Switch between **Modern** (sidebar + subcategory tiles that open a 4-column card grid) and **Classic** (category columns) layouts, heart favorite modules, lock GUI scale for sharp text, and drag/scroll-resize any panel in **Move HUD Elements** (right-click an element there to jump to its module in the Click GUI search). Searching from the **Favorites** tab searches every module. Modules that automate or aim for you wear a warning triangle on their card and page: yellow for automation helpers, red for aim or movement automation (macros are graded by what they do, also per block in the editor).

</details>

<details>
<summary><b>Click GUI Inventories</b> — themed chests and player inventory</summary>

Draws chest menus and your player inventory using your Click GUI theme instead of vanilla textures, with optional **Hide Offhand Slot** and **Hide Crafting Grid** toggles.

</details>

<details>
<summary><b>Custom Main Menu</b> — custom photos, 3D GPU scenes & cleaner title screen</summary>

Replace the title/menu panorama with your own image (`config/geileraddons/panorama.png`) or live animated scenes (**Desert**, **Ocean**, **Beach**, **Forest**, **Clouds**, or interactive **Fluid**) with full color/resolution controls. Can also restyle vanilla buttons to match Click GUI and hide Realms/logo/copyright/pause clutter. **Hypixel join buttons** (on by default) replace Multiplayer with two half-width buttons, **Join Hypixel** and **Join Alpha**, that connect straight to hypixel.net and alpha.hypixel.net.

</details>

<details>
<summary><b>Fancy Auction House & Bazaar</b> — restyled market browser and signs</summary>

Gives Auction House and Bazaar pages a modern card layout with category rails, quick prices, **Highlight Cheap BIN** (under 3-day average), smooth scroll/page controls, and themed input dialogs with AH search autocomplete. Includes a **Vanilla** button on every screen.

</details>

#### Cosmetics & Player Appearance

<details>
<summary><b>Cosmetics, Capes, Wardrobe & Skin Changer</b> — full character customization</summary>

Open via the **top hat** button in the Click GUI toolbar. Client-side 3D cosmetics with color, size, position, and animation speed controls across 12 slots:

* **Wings (12 styles):** Angel, Devil, Dragon, Fairy, Phoenix, Mechanical, Crystal, Green Neon Dragon, Mystic Feather, Constellation, Purple Lightning, Chroma.
* **Head & Hats:** Horns, Cat/Bunny/Fox Ears, Antlers, Top Hat, Crown, Witch Hat, Propeller Beanie, Flower Crown, Headphones, and **Pizza on a Stick**.
* **Halos, Tails, Auras, Pets, Face, Back, Skirts & Trails:** Multiple animated styles per slot (including cloth-mesh skirts and a body-adapting **Wedding Dress**, 10 floating pets, and walking trails).
* **Capes:** 11 built-in cloaks, **Custom Cape** uploader (file/drag-drop/paste, up to 24 saved locally), and **Minecraft Capes** (equip owned Mojang capes on your real account).
* **Body, Wardrobe & Skin Changer:** Torso shaping sliders (Chest/Waist/Belly), up to 40 saved **Wardrobe** presets, and a **Skin Changer** that updates your real Minecraft skin (up to 50 saved PNGs with 3D preview and automatic previous-skin backup). The **Clear** button takes off everything you wear in one click; saved capes, wardrobe presets and settings stay.

</details>

<details>
<summary><b>Player Names & Player Size</b> — aliases, animated gradients & model scaling</summary>

Client-side name aliases, solid colors, animated scrolling gradients, and avatar scaling (`0.1`–`4.0`) for yourself and hosted profiles. Never alters hitboxes, commands, or server packets.

</details>

<details>
<summary><b>Item Rename, Item Rarity Backgrounds, Armor Transparency, Legacy Textures & Trail</b> — item & player visuals</summary>

* **Item Rename (`/ga rename`):** Client-side editor for item names, icons/heads, lore, enchant glint, and armor/potion dye. Pick colors from swatches or a color picker, build gradients from color squares, pick icons from the item list, and see a live tooltip preview.
* **Item Rarity Backgrounds:** Draws square or circular rarity colors behind SkyBlock items, pets, Jacob medals, and attribute items.
* **Armor Transparency:** Per-piece opacity sliders (0–100%) for your own and other players' armor.
* **Legacy Textures:** Declines the Hypixel server resource pack and renders SkyBlock items as plain vanilla models.
* **Trail:** Draws a customizable fading trail behind your feet.

</details>

#### HUDs, Camera & Rendering

<details>
<summary><b>Custom Scoreboard, Compact Tab List, Tab Widget & Inventory HUD</b> — interface overlays</summary>

* **Custom Scoreboard:** Replaces the vanilla sidebar with editable rows (`&` color and format codes work in every row), custom `.ttf`/`.otf` fonts, and rounded-glass styling.
* **Compact Tab List:** Rebuilds the SkyBlock tab list into compact columns with player sorting, emblem/rank toggles, and advert hiding.
* **Tab Widget:** Turns any enabled Hypixel `/widget` tab section into an independent, island-filtered movable HUD panel.
* **Inventory HUD:** Displays a movable copy of your inventory on screen and can optionally replace the vanilla hotbar.

</details>

<details>
<summary><b>Price Display, Item Cooldowns, Rare Drop Effect & Video Panel</b> — tooltips & screen effects</summary>

* **Price Display:** Adds NPC, Motes, Bazaar, LBIN, 1d/3d average, Essence, Crafting Cost, and Estimated Networth lines to item tooltips, and prices the drops in the Experimentation Table RNG menu.
* **Currency Value:** Shows what one Gem, Bit or Copper is worth in coins, worked out from the shop items themselves. Every shop menu gets a side panel listing its items by coins per currency, best first, with a `Price:` link (Sell Offer / Insta-Sell / NPC) that changes on click. Tooltips convert a cost or a reward such as a visitor's Copper into coins. Rates are remembered for the session, so open a shop once to value the same currency elsewhere.
* **Item Cooldowns:** Tracks right-click ability cooldowns directly on items and/or in a HUD box (supports Mage CDR).
* **Rare Drop Effect:** Plays a spinning pickup animation above your crosshair for chosen rare drops (default list covers Dungeon, Slayer and Kuudra rare drops).
* **Video Panel:** Plays muted, looped local video files on a movable HUD panel that takes the video's own shape (requires `ffmpeg`).

</details>

<details>
<summary><b>Animations, Zoom, Freecam, Third Person Camera, Fullbright, Block Overlay & Etherwarp</b> — camera & world view</summary>

* **Animations:** Customizes first-person item X/Y/Z, rotation, scale, swing, hotbar **Pull-Out** animations, and **Show Arm With Item**.
* **Zoom:** Hold-to-zoom (`C` default) with scroll-distance adjustment and Cinematic Camera.
* **Freecam:** Detaches your camera to fly around while your player stays still.
* **Third Person Camera:** Adjusts rear distance, clipping, crosshair visibility, and optional hold-to-use **Free Look**.
* **Fullbright:** Forces full brightness everywhere.
* **Block Overlay:** Replaces the vanilla block outline with custom outline/fill colors and depth settings; the box turns with rotated heads.
* **Etherwarp:** Shows green/red Etherwarp landing boxes and custom warp sounds (visual only; server handles the warp).

</details>

<details>
<summary><b>World Paint</b> — repaint floors and walls, on your screen only</summary>

* **World Paint:** Make a mixed floor or wall look like one block. **New Paint Here** picks a block for the island you are on; **Paint** closes the menu and you right click a floor, wall or ceiling (sneak + right click erases, Esc finishes).
* Each island with a paint has its own section on the module page, with brush size, blocks, name, show switch and delete per paint.
* A paint holds one block per shape (full, stairs, slab, fence and so on), added with **Add Or Swap Block**; each painted block takes the one of its own shape. A painted spot shows the real block again if the server changes it.
* **Mask** (off by default, per paint): replace only the blocks you list instead of everything that fits.
* The block picker shows every block's icon and a large preview of the one under the mouse.
* Visual only: nothing is sent to the server, and collision and mining use the real blocks. Island LODs far terrain shows the paint too. Does not work with Sodium yet.

</details>

<details>
<summary><b>No Render, Hide Particles, Hide Players & Island LODs</b> — performance & decluttering</summary>

* **No Render:** Granular toggles to hide Fire, HUD bars, Boss Bar, Recipe Book, dead mobs/poofs, lightning, falling blocks, Mage Beams, Tree Bits, Nausea, Blindness, Warden Darkness, Night Vision, Exp Orbs, Fireballs, Fog, Clouds, and Rain/Snow.
* **Hide Particles / Particles:** Suppress all, block-breaking, or explosion particles.
* **Hide Players:** Hides other real players globally, within a radius, or only in dungeons.
* **Player ESP:** Boxes, tracers and names for real players only (never NPCs). **Full Name** shows the tab-list line (SkyBlock level, rank and name); limit it to chosen islands or player names. Off inside dungeon runs.
* **Island LODs:** Caches visited SkyBlock island chunks locally and renders every cached chunk beyond the server render distance (no distance limit), with smooth shading. Regrowing trees and other block changes update only their own chunk, so the rest of the island stays saved. Chunks the game stops drawing while you fly fast return to the far terrain. Far leaves follow Minecraft's **Cutout Leaves** option. **Custom Fog** sets your own **Fog Start** and **Fog End** in blocks; **Fade In** is off by default.

</details>

</blockquote>
</details>

<details>
<summary><b>Miscellaneous</b> — Chat, Profile Viewer, Item List, Bazaar, Storage, Discord, Sync & Utilities</summary>

<blockquote>

#### General & SkyBlock Tools

<details>
<summary><b>General Settings</b> — mod-wide switches, autofill & menu QoL</summary>

Controls **Check for Updates** & **Auto Update**, **Island Detection API**, **Chat Triggers In Text Screens**, **Show Availability Notices**, **Subcategory Tiles** (on by default: Modern Click GUI categories open on their subcategories; off shows all modules at once under headings), **Custom Window Icon**, **No Pause** (off by default: alt-tabbing or minimizing does not open the pause menu, and the game ignores your mouse and keys until you return), **Friends Autofill** (merges `/fl` friends into command Tab suggestions), **Call Autofill** (Abiphone `/call` contacts, off by default), **BZ & AH Autofill** (chat Tab suggestions for `/bz`/`/bazaar` Bazaar items and `/ah`/`/ahs` Auction House items, off by default), **Enter Confirms Menus** (Enter confirms Hypixel input signs and clicks confirm in the Undersized party, Confirm Instant Buy, Confirm Purchase and Confirm BIN Auction menus), **Pet Candy Number** and **Skill Level Number** (both off by default), and the sync settings (**Sync Interval (min)**, 3–60 min, default 3 min, plus ten switches, all off by default): **Share** Cosmetics, Player Names, Player Size, Mod User Icon and Shitter List (sends your own data), and **Show** the same five (applies other mod users' cosmetics with their colors and settings, name alias and colors, model size, the GeilerAddons icon before their names, and shitter reports; turned off, you see none of their configuration). Turning any sync switch on starts an initial read and a periodic timer (with ±15 s jitter): local edits are batched and sent in one combined write+read when dirty (retried on the next tick on failure), clean ticks do one ETag-cached read, and unpushed changes are flushed on clean exit (including Quit to Desktop). **Clear My Shared Data** turns every Share switch off and removes your cosmetics, name, size, icon and shitter reports from the shared list on the next sync (or when the game closes).

</details>

<details>
<summary><b>Profile Viewer (`/pv`)</b> — complete SkyBlock profile inspector</summary>

Inspect any player's skills, networth (including Booster Cookie EUR estimate), Dungeons (plus built-in `/ga cata` calculator), Inventories (Ender Chest and backpacks in one list), Wardrobe/Loadouts, Collections, Pets with full tooltips, visual HotM & HotF trees, Hunting/Attributes, Farming/Garden, Fishing, Crimson Isle, Rift, Slayers, Bestiary, Minions, Missing Accessories, and Museum. Shows whether the player is online, and their cosmetics on the Basic Info model (drag to turn, hover for names). In the module settings you can switch individual tabs off and pick the tab that opens first; right-click a tab in the viewer to move it left (Shift for right).

</details>

<details>
<summary><b>Item List</b> — REI-style SkyBlock item, recipe & calculator sidebar</summary>

Displays the full NEU item repository beside inventories and chests. Includes advanced search (`r:`, `t:`, `is:`, regex, stat comparisons), built-in math/Bazaar/LBIN calculator (`bz(...)`, `lb(...)`), full multi-tab recipe & upgrade cost breakdowns, sorting, favorites, and double-click **Inventory Search**.

</details>

<details>
<summary><b>Profit Trackers & Collection Tracker</b> — earnings and drop rate HUDs</summary>

* **Profit Trackers:** Unified, clickable session/total profit panels for Hunting, Slayer, Foraging, Farming, Fishing, Mining, Diana, Ghost, Dragon, and Experiments (the item shown before each entry with **Item Icons**, Bazaar after-tax & LBIN pricing, idle pause/hide, a manual pause that ends once you continue, `/ga profit <tracker> reset`).
* **Collection Tracker:** Build custom item trackers with folder organization, island filters and sack + inventory counting. Each tracker has the same panel as the profit trackers: session/total view, Insta Sell, Sell Offer or NPC prices, pause, reset and hidable rows.

</details>

<details>
<summary><b>Experimentation Solver & Auto Experiments ⚠️</b> — Experimentation Table helpers</summary>

* **Experimentation Solver:** Highlights sequences/pairs for **Chronomatron**, **Ultrasequencer**, and **Superpairs**, blocks wrong Chronomatron/Ultrasequencer clicks, queues Superpairs clicks, and alerts at max clicks. Superpairs books show their enchant (FP7) and sellable cards their price (**Price Source**: Sell Offer or Insta-Sell).
* **Auto Experiments ⚠️:** Replays **Chronomatron** and **Ultrasequencer** with configurable delays (Superpairs stays manual).

</details>

<details>
<summary><b>Enchant Colors, Missing Enchants & Pet Experience Tooltip</b> — tooltip upgrades</summary>

* **Enchant Colors:** Colors maxed, good, basic, and ultimate enchants in tooltips.
* **Missing Enchants:** Hold Shift over an item to see applicable enchants it is missing (armor included) and the next level of each enchant it has below max, with the Bazaar buy-order price of that book. Levels that need a special anvil item (such as Critical VII or Venomous VII) name the item and show its price.
* **Pet Experience Tooltip:** Adds a progress bar and XP needed for level 100 (or 200 for Dragons).

</details>

#### Chat, Party & Social

<details>
<summary><b>Chat & Chat Channels</b> — resizable chat, copy & channel tabs</summary>

* **Chat:** Expands vanilla chat width/height and lets you right-click any message to copy it as plain text, without color codes.
* **Chat Channels:** Adds clickable **All**, **Party**, **Guild**, **Co-op**, **Private**, and **System** tabs above the chat input that filter history and automatically prefix outgoing messages.

</details>

<details>
<summary><b>Party Commands</b> — chat commands, queue triggers & custom replies</summary>

Responds to incoming prefix commands (`!help`, `!coords`, `!cf`, `!8ball`, `!dice`, `!ping`, `!tps`, `!fps`, `!time`, `!holding`) plus party/leader helpers (`!pt`, `!warp`, `!allinv`, `!boop`, `!kick`, `!promote`, `!demote`, `!ko`, `!f1`–`!t5`, `!dt`/`!undt`, `!reinvite`, private `!inv`). Includes a custom **Manage Replies** editor (up to 16 commands with `{sender}`, `{attached}`, `{rng}`, `{pick}` tags; every answer command has its own switch, and the tag guide sits under the editor) and a 32-player blocklist. A Diana group adds `!chim`, `!inq`, `!king`, `!manti`, `!sphinx`, `!relic`, `!stick`, `!since <drop>`, `!burrow` and `!mob`, each off by default, answered from your Diana Profit Tracker for the current mayor.

</details>

<details>
<summary><b>Aliases, Hide Spam & Chat Stacking</b> — chat shortcuts and cleanup</summary>

* **Aliases:** Map short words to full commands (up to 128 saved) plus built-in `f1`–`f7`, `m1`–`m7`, and `t1`–`t5` queue aliases with Tab completion.
* **Hide Spam:** 19 toggles to hide repetitive SkyBlock chat lines (ability cooldown/damage, sacks, GEXP, blessings, Sky Mall, Autopet, etc.) without breaking other modules. The Diana spade, burrow and burrow loot toggles start off.
* **Chat Stacking:** Collapses repeated chat lines within 60 seconds with a grey `(xN)` counter.

</details>

<details>
<summary><b>Discord Chat (`/ga discord`)</b> — in-game Discord bridge with voice-to-text</summary>

Read and post to Discord text, announcement, and forum channels from inside Minecraft (requires a bot token in Settings; the top-bar Discord icon opens it, right-click the icon for the module settings). Supports custom emojis/shortcodes, image/file pasting and drag-and-drop, screenshot picker, and optional local **whisper.cpp** microphone-to-text transcription.

</details>

<details>
<summary><b>Spotify</b> — in-game now-playing HUD and controls</summary>

Displays album art, track info, clickable seek bar, playback controls, and up to 5 custom buttons (Like, Shuffle, Repeat, Volume, local Artist/Song Block). Works via your own **Spotify Web API** app or zero-login **Windows** media controls.

</details>

#### Inventory, Bazaar & Waypoints

<details>
<summary><b>Storage Overlay, Slot Locking & Inventory Buttons</b> — inventory power tools</summary>

* **Storage Overlay:** View and search all cached Ender Chest and Backpack pages on one scrollable screen.
* **Slot Locking:** Lock slots against moving/dropping (locks do not apply on the Storage Overlay screen, where they are not shown) (allows dungeon class drops) and bind inventory slots to hotbar keys for quick Shift-click swapping. Set the slot key on the module page (default G). **Lock Hotbar** stops the drop key from throwing any hotbar item (steps aside in dungeon runs).
* **Inventory Buttons:** Place clickable buttons around the player inventory grid to trigger macros, commands, or chat messages with custom item/PNG icons. Click an empty cell to add a button and a button to edit it (command, hover text, icon, macro, optionally closing the inventory).

</details>

<details>
<summary><b>Container Value, Equipment In Inventory & Menu Keybinds</b> — chest & gear QoL</summary>

* **Container Value:** HUD showing the total value and top 5 items in open chests, backpacks, or dungeon chests, with the item shown before each entry (**Item Icons**).
* **Equipment In Inventory:** Displays your equipment beside your player model, updated from the Stats, Loadouts and Equipment Sets menus (click to open `/stats`).
* **Wardrobe / Loadout / Pet Keybinds:** Page navigation, quick-select (1–9 / `0`, `-`, `=`), and unequip-protection hotkeys inside their respective menus (Pet Keybinds wait 200 ms before the first click).

</details>

<details>
<summary><b>Bazaar Order Alerts, Volume & Buy Presets</b> — Bazaar trading suite</summary>

* **Bazaar Order Alerts:** Alerts via title/sound/chat/HUD when your orders are outbid or matched and outlines outbid rows in red inside Your Bazaar Orders. The panel uses the profit tracker look (large gold title, background off by default) and **Max Rows** (1-20, default 10) sets how many orders it lists.
* **Bazaar Volume:** Turns the top glass pane on product pages into a hoverable 24h/7d insta-buy & insta-sell volume sign.
* **Bazaar Buy Presets:** Adds quick amount buttons (`64`, `160`, `Max`, etc.) beside Bazaar buy signs.

</details>

<details>
<summary><b>Waypoints, Chat Waypoints & Block ESP</b> — world markers</summary>

* **Waypoints (`/ga waypoint`):** Per-island waypoint groups, ordered route progression, beacon/box/outline styles, and Skyblocker clipboard share strings.
* **Chat Waypoints:** Automatically creates temporary waypoints from coordinates posted in party/guild/all chat.
* **Block ESP:** Highlight up to 32 registered block types per island with touching-block merging and nested folders.

</details>

#### Minigames, Utilities, Fixes & Sync

<details>
<summary><b>Carnival</b> — event suite</summary>

* **Carnival:** Fruit Digging solver, Zombie Shootout hitboxes/lamp timer, Goals panel, Double Click to Start, Daily Ticket reminders, and Token Shop Helper.

</details>

<details>
<summary><b>HUDs, Keybinds & Local Utilities</b> — clocks, stats & handy tools</summary>

* **Performance HUD, System Clock, Contest Timer, Speed Display & Spring Boots:** Movable HUDs for Ping/TPS/FPS/RAM, local clock, SkyBlock day / Agatha's Contest countdown, Speed stat, and Spring Boots jump height (with a small outlined square at the landing height).
* **Command Keybinds:** Single-key world shortcuts for `/pets`, Storage, `/wardrobe`, `/equipment`, `/loadout`, `/stats`, Dungeon Hub, and Potion Bag.
* **Supply & Timer Commands:** `/ga ep`, `/ga sb`, cross-instance `/ga timer`, `/ga cata`, `/ga spin` (lucky wheel), `/ga roulette`, `/ga plinko`, `/ga coinflip`, and **Lobby Sniper** (alerts when chosen players are in your lobby; each player can be limited to chosen islands).
* **Gambling:** A lucky wheel (`/ga spin`), plinko (`/ga plinko`) and a coin flip (`/ga coinflip`) that all use the same list of named entries and chances, edited beside each game (the coin uses the first two entries), plus a standard European roulette wheel (`/ga roulette`, 0-36) that names every outside bet the number wins. Effects: gold rim with chasing lights, a windup, clicking pegs, confetti, a win chime and a pop-in winner card, each with its own switch. Formerly **Spin Wheel**; your saved settings carry over.
* **Screenshot Copy & Sound Hider:** Auto-copy F2 screenshots to clipboard; mute or adjust volume on any game sound, with built-in mutes for the pest vacuum (Garden), the enderman sounds you pick, and the low music a bugged Diana spade starts (Hub). Every sound setting in the mod opens the same searchable list, with a play button to preview each sound. Your own `.ogg` and `.wav` files in `config/geileraddons/sounds/` are listed at the top under "Custom".

</details>

<details>
<summary><b>Client QoL & Bug Fixes</b> — smoother gameplay</summary>

* **No Loading Screen:** Closes terrain loading screens immediately; while connecting, the previous screen stays visible with a small "Connecting" line.
* **Fast Skyblock:** **Auto Join** runs `/play skyblock` once after you join the Hypixel lobby (delay adjustable). **Pack Cache** keeps a local copy of the Hypixel SkyBlock pack in `resourcepacks/`: when the server sends the same pack nothing is downloaded or reloaded, so custom items never flash the missing texture; a changed pack is fetched in the background and swapped in while no world is open.
* **Borderless Fullscreen:** Toggles borderless window mode cleanly around F11.
* **Auto Sprint, Scrollable Tooltip, No Cursor Reset & Snap Tap ⚠️:** Hold sprint automatically, scroll/scale oversized tooltips, keep cursor position across chained SkyBlock menus, and optional last-input-priority movement (**Snap Tap ⚠️**).
* **Don't Place Skulls:** Right-clicking a SkyBlock head item (such as a Black Hole) no longer places it on your screen; Hypixel gets the same click.
* **Animation Fix, Double Use Fix & Disconnect Fix:** Fixes double sneak/swim animations, double Blaze dagger/rod casts, and corrupted entity-data disconnects.

</details>

<details>
<summary><b>Config Sync</b> — automatic cross-PC sync via secret GitHub Gist</summary>

Syncs `config/geileraddons` (plus any other instance folders you pick up to 7 MB zipped) on launch and game close using a personal GitHub Gist token. Automatically excludes tokens, logins, mods, saves, logs, and caches, and backs up overwritten local files first.

</details>

<details>
<summary><b>Account Switcher & Session Login</b> — multi-account tools</summary>

* **Account Switcher:** Lists launcher accounts from `accounts.json` on the title/multiplayer screen for quick switching outside worlds.
* **Session Login:** Adds a **Session** button to the title screen; it drops down a box to paste a session token and log in, or fetch your current token. In memory only. *(Never share your session token.)*

</details>

<details>
<summary><b>Dev Tools</b> — diagnostics and debug helpers</summary>

Includes **Logs** (off by default: when on, each module writes its diagnostic log, with one toggle per module; **Delete Old Logs** keeps only the 3 newest sessions and is on by default), **Debug** logging switches, **Slot IDs** container slot badges, **Inventory Capture** (dumps open menus to text), **Cursor Tracker** (Auto Terms tuning recorder), **Secret Route Recorder**, and debug commands (`/ga chat`, `/ga testlever`).

</details>

</blockquote>
</details>

<details>
<summary><b>Macros Workspace ⚠️</b> — visual macro editor, engines & automated bots</summary>

<blockquote>

> Access via the **lightning bolt** button in the Click GUI toolbar. Saved separately in `macros-workspace.json`. All modules here automate gameplay and may violate multiplayer server rules.

<details>
<summary><b>Visual Macro Editor (Macros)</b> — Scratch-style workflow builder</summary>

Drag-and-drop node editor with **Actions** (chat/commands, key press/hold, scroll, item/slot clicks (double click, drop, hotbar swap), type text into a sign/anvil/search box, titles, sounds, Set View, Look at nearest mob by name/type, Look at block, Select hotbar item, Etherwarp to a block, log lines), **Control** (If/Else, Switch, Random split with weighted pick-one, shuffle-all and **parallel** lanes, **Try / on error**, Repeat/Repeat Until, Break/Continue/Return, Wait with timeout, Call Macro, Start/Stop macro or module), **Variables** (set, add, subtract, multiply, divide, modulo, random; read chat, items, sidebar or player stats into a variable; `${name}` in chat, titles, sounds and item names; blocks can be switched off without deleting them; **Ctrl+C / Ctrl+V / Ctrl+D** copy, paste and duplicate a block; **Stop All Macros** and an optional hotkey re-press stop); **Dry run** and step-by-step dry run of a stack, a live variable list while it runs, warnings for variables that are never set, **Discard changes** and **Save as…**, and Ctrl/Shift+click multi-select (Alt+drag moves a block with everything below it), **Hypixel/Player Conditions** (island, floor, party, pests, view angle, blocks), and **Hotkey / World Area / Chat** event triggers. Includes nested folders, randomized delays, and clipboard **Share/Paste** packages.

</details>

<details>
<summary><b>Pathfinder, Rotation Engine & Failsafe Engine</b> — shared macro core</summary>

* **Pathfinder (`/ga pathfind`):** Walks, jumps, sprints, and uses AOTV/Etherwarp to navigate 3D terrain while learning walkable maps.
* **Rotation Engine:** Humanized camera turning with range sliders, curves, overshoot, drift, and custom presets (Human, Relaxed, Fast, Precise).
* **Failsafe Engine:** Shared protection against server rotations, hotbar swaps, unexpected teleports/world changes, menu opens, manual input, death, and prolonged player watching.

</details>

<details>
<summary><b>Area Killer ⚠️</b> — automated mob hunting inside custom zones</summary>

Hunts kill-list mobs (`/ga areakiller`, `/ga addmobkill`) within a gate or painted ground zone (`/ga area paint`, `/ga brush`) using humanized targeting, rest points, Black Hole finisher, and AOTV/Etherwarp travel.

</details>

<details>
<summary><b>Dojo Macro ⚠️</b> — automates all 7 Crimson Isle Dojo tests</summary>

Plays Force, Stamina, Mastery, Discipline, Swiftness, Control, and Tenacity automatically once started, stopping immediately on manual input, screens, or server teleports.

</details>

<details>
<summary><b>Tiki Macro ⚠️</b> — automated Torrhus Canyon Tiki hunting</summary>

Combines 3D multi-modal pathfinding (walking, AOTV chains, Etherwarps, Island LOD scouting) with optional recorded route/pair training (`/ga tiki record`, `/ga tiki train all|spawn|fix`), automatic Tiki puzzle solving, Black Hole/Huntaxe combat, player avoidance, and auto lobby hopping. Controlled via `/ga tiki`.

Scouting flies to the unloaded side of the island with the most unseen spots, or once all were seen to the unloaded side it saw longest ago. After 20 seconds without a Tiki to hunt it changes lobby. It leaves the spawn by right-clicking straight up, walks short distances instead of teleporting, keeps its view on a Tiki in sight, and when it has no route it goes back to a place that had one, warps to the spawn or changes lobby. A Tiki only counts as taken when a nearby player is looking at it, holds a Huntaxe or Black Hole, is hitting there, or has a Black Hole at it. Long flights prefer wide curves, and the Auto Step talisman's higher step is used when walking.

Skulls are clicked at the pace the server accepts (about one every half second), with the view kept on the clicked head. The Black Hole is used by holding right click until it is out; Tiki heads get single clicks. The macro does not start without a Huntaxe, Pocket Black Hole and Aspect of the Void/End, waits on the ground for mana before a long flight, and after 3 minutes without a catch it changes lobby once, then stops with an alert. **Take breaks** and **Session limit** are off by default.

The default **Route name** is `default`: a trained route and its pair routes that the mod downloads once from GitHub on the first game start (nothing is fetched again once the files are saved). A route you save under the same name replaces it.

</details>

<details>
<summary><b>Human Recorder & Singleplayer Sims</b> — tuning and offline testing</summary>

* **Human Recorder (`/ga record`):** Logs manual combat movement/aim locally for tuning Rotation Engine and Area Killer.
* **Singleplayer Sims:** **Speed Sim**, **Jump Boost**, **1 Tap** (Strength 255), and **Etherwarp Sim** (turns a diamond shovel into an Etherwarp item) — singleplayer only, disabled on LAN/multiplayer.

</details>

</blockquote>
</details>

</blockquote>
</details>

---

<details>
<summary><b>Config, Updates & Troubleshooting</b></summary>

* **Config location:** `.minecraft/config/geileraddons/` (`config.json` for settings/GUI; separate files for macros, routes, waypoints, PBs, and profit totals). Use `/ga config folder` to open it.
* **Profiles & Reset:** Export/import portable `.gacfg.zip` backups with `/ga config export` / `/ga config import` (automatically saves a recovery backup first), or run `/ga reset` for a selective factory reset.
* **Updates:** Checks GitHub on launch and adds **Download** / **Info** buttons to the Click GUI header. Enable **Auto Update** in General Settings to download SHA-256-verified updates automatically on game close.
* **Island Detection:** Island-specific modules require **Miscellaneous → General → Island Detection API** (enabled by default). If turned off, those modules stay idle rather than guessing from scoreboards.
* **Keybind Collisions:** Conflicting module and macro keybinds are reported in chat (macro hotkeys take priority).
* **Further Docs:** [Debugging & Diagnostics](docs/debugging.md) · [Scoreboard Fonts](docs/scoreboard-fonts.md) · [Dungeon Auto Record Format](docs/dungeon-auto-record.md) · [Data Provenance](docs/provenance/dungeon-solver-data.md)

</details>

---

## License

GeilerAddons is licensed under [GNU LGPL 3.0](LICENSE) (see [COPYING](COPYING)). Adapted Odin components remain under BSD 3-Clause (`data/licenses/`). Releases up to `2.1.0` remain available under CC0 1.0. Additional third-party notices (Primer Octicons, SkyShards, Twemoji, `discord_emoji`, IQ) are listed in `docs/provenance/external-sources.md` and `META-INF/licenses/`.
