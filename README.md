<div align="center">

# GeilerAddons

**Overlays and puzzle solvers for Hypixel SkyBlock.**

GeilerAddons is a client-side mod. Network features include optional Hypixel island detection,
update checks, Party Finder profile lookups, and hosted player profiles. Sparkling Critter
announcements use ordinary in-game chat. Dungeon profile lookups are cached, and the mod never sends
a kick unless Auto Kick is enabled and you are party leader.

**Official Discord server:** [discord.gg/VmHPgB5Jyc](https://discord.gg/VmHPgB5Jyc) — support, feedback and release notices.
The GitHub repository is [dasdadassadwt/geileraddons-26.2](https://github.com/dasdadassadwt/geileraddons-26.2).

![Minecraft](https://img.shields.io/badge/Minecraft-26.2-brightgreen)
![Loader](https://img.shields.io/badge/loader-Fabric-blue)
![License](https://img.shields.io/badge/license-LGPL--3.0-blue)

</div>

---

Open the menu in-game with **`/ga`**.

Fresh configurations start with feature modules disabled. An upgrade preserves each module's saved
enable choice; settings and HUD positions migrate when modules are renamed or split.

The **Dev → Slot IDs** module contains the optional slot overlay. It labels each inventory slot
with the menu id used by vanilla (not the backing-inventory index), which makes slot-based
workflows and puzzle reports reproducible. Its **Label Text Color** is configurable while the dark
badge background stays fixed. **Move Elements** includes a separate sample badge preview for
placement; moving that preview does not move the actual per-slot badges. **Dev → Debug** independently
enables the retained, category/module-separated GeilerAddons logs under `logs/geileraddons/`.

Features identified as **Unreleased** below are present in the current source tree but are not part
of the last published release. Source descriptions do not imply live Hypixel verification.

## Installation and compatibility

GeilerAddons 1.7.0 targets the **client** on Minecraft **26.2**. The Fabric instance needs Java 25,
Fabric Loader 0.19.5 or newer, Fabric API for Minecraft 26.2, and the Fabric implementation of the
Hypixel Mod API (version 1.0 or newer). Install the GeilerAddons jar and those dependencies in the
client's `mods` folder. GeilerAddons is a client mod and is not intended for server installation.

## Modules

HUD panels with a background box have a **Background** setting on their module page that turns it off (on by default;
the Custom Scoreboard uses `None` in its **Background** list). Each panel has its own; there is no global switch.

<details>
<summary><b>General</b> — the mod-wide switches: macro chat, island detection, updates</summary>

<br>

**General** in **Miscellaneous** holds the settings that belong to the mod as a whole rather than to
one overlay. Cheat-style options are controlled directly where they are used; there is no separate
master toggle that overrides their individual settings.

**Chat Triggers In Text Screens** (off by default) lets chat-triggered macro stacks run while a chat
box, editor or menu has the keyboard. Leave it off and chat can never make a macro type into what you
are writing.

**Show Availability Notices** controls the inactive-reason text shown on module cards and their
tooltips. Turn it off to keep the grid quieter; module names, descriptions, and settings remain
visible.

**Macros → Replay Last Blocked Macro** is an explicit settings button. It starts the chat-triggered
stack that was most recently refused — the usual case being a message that arrived while chat was
open — and explains itself when there is nothing to replay. Individual chat stacks can also have
their own replay hotkey.

**Check for Updates** lives here now instead of in the config file. The old top-level
`checkForUpdates` key still seeds it once on the first launch after the move, so nobody loses their
choice.

</details>

<details>
<summary><b>Chat Channels and Party Commands</b> — clickable channel buttons and reply tools</summary>

<br>

**Chat** extends Minecraft's normal chat instead of drawing a second window. **Extra Width**,
**Extra Focused Height**, and **Extra Unfocused Height** add GUI-scaled pixels to the current vanilla
chat dimensions; all start at `0`, and the effective size is clamped to the scaled screen viewport.
Chat keeps its vanilla position, rendering, input, and scrolling. With chat open, right-click a
message to copy its complete text; **Copy Message on Right-click** is enabled by default.

**Chat Channels** adds translucent **All**, **Party**, **Guild**, **Co-op**, **Private**, and **System**
buttons directly above the vanilla chat input. Selecting a tab is local and sends no server command.
With a tab selected, ordinary text is sent immediately with the matching prefix: `/ac`, `/pc`, `/gc`,
`/cc`, or `/r` for All, Party, Guild, Co-op, or Private. Slash commands pass through unchanged.
The selected tab filters Minecraft's normal chat history: **All** shows every message, while
**System** shows Vanilla/System lines, including Officer messages that also remain in All. Tab
selection has no cooldown, and the selected button resets to All after restart. While either module
is active, the client keeps a bounded in-memory channel index; vanilla chat remains the only displayed
history.

**Party Commands** is a separate module for configured incoming replies, local actions, and party
transfer helpers. Its settings include the command prefix, reply delay, allowed incoming channels,
and a Manage Replies editor for bounded command entries and folders.

Incoming chat replies support `<prefix>help`/`<prefix>h`, `<prefix>coords`/`<prefix>co`,
`<prefix>cf`, `<prefix>8ball`, `<prefix>dice`, `<prefix>ping`,
`<prefix>tps`, `<prefix>fps`, `<prefix>time`, and `<prefix>holding`, plus Party-only
`<prefix>pt [username]`/`<prefix>ptme [username]`/`<prefix>transfer [username]`, `<prefix>warp`, `<prefix>allinv`,
`<prefix>boop`, `<prefix>kick`, `<prefix>promote`, `<prefix>demote`, `<prefix>ko`, the queue commands
`<prefix>f1` to `<prefix>t5`, `<prefix>dt [reason]`/`<prefix>undt` and `<prefix>reinvite`, and Private-only
`<prefix>inv`. Leader-only commands (everything above except boop, dt and reinvite) run only when you are the
known party leader; if the party leader is not known yet they do nothing. The queue commands send the same
`joininstance` command as the f1-t5 aliases, so the Odin mod is not needed. **Downtime**: `!dt [reason]` from a party
member sets a reminder and holds Instance Requeue for that run; at the end of the run you get the list of reasons, and
your own reason is posted to party chat. `!undt` removes it. **Reinvite**: invites the sender 5 seconds later (not when
someone else leads the party). A private `!inv` shows a clickable invite; **Auto Confirm Invite** invites at once.
Sender names are read with a rank tag, the `ቾ`/`⚒` badge after the name, or a guild rank tag after the name. The reply master
switch defaults on, and any valid player in Party chat can request a reply by default. Party is the
only incoming request channel enabled on a fresh configuration; Guild, Co-op, and Private
have independent switches under **Incoming Reply Channels**. For an incoming transfer without
a target, the requesting party member is the target. You can type
`<prefix>pt {args}` locally (for example, `!pt username` with the default prefix) to transfer
directly when you are party leader and the fresh roster confirms the exact target. Any sender who is not
on your blocklist can request a transfer; an enabled blocklist entry always wins. The reply delay defaults to four client ticks. The master
switch and incoming channel controls are in **Party Commands** settings.

`!coords`/`!co` reports local integer block coordinates. `!tps` estimates tick rate from increasing
`gameTime` values in received time packets and monotonic client receive times. It reports the latest
fresh interval and trailing 10-second and 1-minute windows only when observed intervals continuously
cover the whole window; partial edge intervals use their measured average rate. Since these packets
are not guaranteed to arrive periodically, `N/A` includes a reason when samples are stale or coverage
is incomplete. This remains a bounded client estimate, not an authoritative server TPS metric.

The Reply Commands editor supports up to 16 named commands organized in folders. Each entry can be
a **Text Reply**, which responds to matching incoming chat, or a **Local Action**, which runs only
when you type the command yourself. Local Action templates accept `{args}` and a single slashless
command template; they are never executed from another player's message. A Text Reply can hold tags that
are filled in when it is sent: `{sender}` (who typed the command), `{me}` (your name), `{time}`,
`{rng:1-10}` (a random whole number in that range, up to 1000000) and `{pick:a|b|c}` (one random option, up to
16). For example, a reply named `rng` with `{sender} rolled {rng:1-10}` answers `!rng` in party chat with
`Steve rolled 7`. The **How Replies Work (i)** button prints a step-by-step guide to making a command in chat, and **Preview** shows a sample with the tags filled in. Unknown tags stay as written; a bad `{rng}` or `{pick}` stops the reply from saving. Folder and entry enable
switches and a global blocklist (32 usernames) control the reply system. Everyone who is not blocked can
use every enabled command, party actions included (kick, promote and demote are off by default). Add a name
with **Player Name** and **Block**, and remove it with **Remove** in the list below; the Blocklist
switch turns the whole list off. Party commands trust the `Party >` chat prefix, so no `/pl` is needed, and
your own party messages run commands too. The party leader is read from chat (you invited someone, or a
"The party was transferred to X" line, or an earlier `/pl`); leader-only actions run only when you are that
known leader. Replies use the request's Party, Guild, Co-op, or
Private route (`/pc`, `/gc`, `/cc`, or
`/r`). Help lists every enabled command across lines capped at 170 characters; continuation lines
begin `Commands (continued):`. Sender filters apply to ordinary reply commands too. A delayed `/r` reply is dropped if an incoming private message or a recognized
local `/msg`-style command changes the tracked counterpart. Unrecognized whisper aliases or hidden
server-side changes to `/r` state cannot be detected by the client. Outgoing channel messages use the
normal chat submission path, and slash commands remain vanilla commands. Reply entries and filters
Reply entries and the blocklist are stored in the feature-local chat settings file and are excluded
from shared config profiles.

</details>

<details>
<summary><b>Party Finder Stats</b> — shows dungeon stats for joining players</summary>

<br>

When the first Party Finder player joins, the module sends `/p list` and fetches the current party
members except you. Already-checked players are not fetched again by later `/party list` output.
The queued floor is captured from the selected values in Hypixel's Group Builder when you click
`Confirm Group`, then accepted only when Hypixel confirms the queue. It displays a bold cyan
bordered card fitted to the current chat width with configurable Catacombs level, joined class
level, class average, magical power, secret average, floor PB, gear, and actions. The Click GUI
shows an inline sample card, and its ten stat toggles update both the preview and future cards
immediately. Hover over SA for total secrets and a class for all class levels. **Normal PBs** and
**Master PBs** have separate floor lists and separate hovers; the Party Finder card also shows the
queued-floor PB. `Kick` appears only for
the party leader. Joining someone else's listing adds one final **Leave Party** action after all
profiles finish.

When Party Finder Stats is enabled, joining a listing in Catacombs or the Dungeon Hub shows one
`[PF] Check party stats.` reminder per party session. The initial roster scan still fetches profiles
and runs Auto Kick checks, but its stats cards are suppressed; the final **Leave Party** action is
retained.

If a profile cannot be fetched, the line says so and provides a green **PV** button that runs
`/pv <player>`. **Compact** collapses the card to one line. When profile lookup is unavailable, the
card says so instead of showing a row of unknown values. If the Hypixel Mod API switch is off, the
card adds an **Island detection API is off** status line. You can also fetch one player's card with
`/ga dstats [player-name]`; leaving the name out looks up your own account. While entering a target,
Tab suggests matching names from the current server's listed players. Names must contain 1–16
letters, digits, or underscores. The command uses the same display toggles.
Gear checks read Odin's wrapped compressed inventory payload; a missing or invalid inventory still
leaves only those gear fields marked unavailable. Profile requests are paced and a brief HTTP 429 gets
one retry. If the service keeps rate-limiting or returns incomplete data, Auto Kick leaves the name
unverified and issues no kick; use **Retry Stats** after the limit clears.

</details>

<details>
<summary><b>Party Finder Listings</b> — member count, floor, open classes and level colors on listings</summary>

<br>

Reads each Party Finder listing (a player head whose lore has a `Members:` block) in the menu you have open.
**Member Count** draws `3/5` on the icon (red when full), **Floor** draws the floor (`F7`, `M7`, red for Master
Mode), **Open Classes** adds an `Open:` line under the member rows in the hover tooltip, and **Class Level
Colors** colors each row's level (red below 30, yellow below 40, green below 50, gold at 50). The lore layout
follows Skyblocker's listing parser and has not been checked against a live listing; the module's automatic log
records what it found. Your own selected class is not highlighted because no stable source for it is known.

</details>

<details>
<summary><b>Dungeon Guide and run tools</b> — routes, puzzle solvers, and run tracking</summary>

<br>

**Unreleased.** Dungeon features are separate modules, and each feature module starts disabled in a
fresh configuration. Existing saved enable choices are preserved during upgrades.

**Dungeon Guide** contains route editing, stage controls, and **Phase Outputs**. The shared run cues
have one **Clear** group; floor-specific cues are organized under **Normal Mode** and **Master Mode**,
then by floor. Each cue can independently show a title, HUD hint, chat line, or sound.

**Puzzle Solvers** has separate switches for Water Board, TP Maze, Ice Fill, Blaze, Creeper Beams,
Three Weirdos, Quiz, Boulder, and Tic Tac Toe. Room detection chooses the applicable solver
automatically; there is no global puzzle-mode selector. Puzzle solutions use world-space markings and
paths. Water Board countdowns appear as projected floating labels above pending levers; its tracer and
the other puzzle markings remain in the world. A wrong Water Board lever before the water starts gets a red `UNDO`
label and a "CLICK ME ... (undo the wrong click)" line until you flip it back; levers already flipped when the route
locks count as done or are flagged the same way. **Water Path Preview** (on) draws a blue line where the water runs
through the board right now, and a yellow one for where it would run if the toggle block or lever under your crosshair
were flipped, so you can fix a late or wrong click after the water started. Tic Tac Toe checks every occupied map frame for a unique board
square and a recognized X/O mark; empty squares are allowed. On a legal board when it is O's turn, it
shows a green box and short guidance line for your move only; it does not predict the machine's
reply. Inactive, illegal, completed, or unrecognized board state clears stale guidance. It does not click for you and is not included in Puzzle Timers.
Solver settings expose only their relevant choices, such as route variant, Blaze room position, TP Maze
colors and tracer, or Creeper Beam sounds.
Unsupported or ambiguous room state is left unknown rather than guessed. Solver catalogs and their
source/license records are listed in [Dungeon solver data provenance](docs/provenance/dungeon-solver-data.md).
Optional **Puzzle Timers** begin on the first confirmed puzzle-room entry and complete only on
source-supported puzzle events. Qualifying times compare against local puzzle bests. **Draft Prompt**
adds a clickable chat action for the supported puzzle-failure messages; it does not send the command
until clicked.

The remaining focused modules are **Score Titles** (a title at 270 and at 300, each once per run, with optional chat messages, alert text, duration, sound and a Paul override), **Run
Splits** (Blood, Camp, and Portal aggregates; all tracked floor boss phases; individual S1–S4 rows;
and a bottom Run total, with real time fixed first and **Second Time Display** for 50 ms tick
estimates, bracketed local PBs, red Time Lost, or Off; the Goldor and Storm timers moved to **Tick Timers**, the M3 fire-freeze countdown to **Fire Freeze Timer**), **Blood Camp**
(Watcher wave predictions and world markers), **Livid Solver** (Livid highlight and invulnerability
timer), **Invincibility Timer** (a totem-style Poop Pop cutscene on your own proc, **Poop Pop** and **Poop Volume** settings, on by default; movable HUD with a head icon per Bonzo Mask, Spirit Mask, and Phoenix proc: gold seconds
while active, red seconds on cooldown, green check when ready; the centered title (proc name, live countdown beneath, refreshed every tick) shows only an active window; a green check means no active time and no cooldown, and with Show Cooldowns off a cooldown hides its row; optional **Always Show In Dungeon** keeps the
HUD up for the whole run and **Party Announce** sends `Bonzo proc`, `Spirit proc`, or `Phoenix proc` to party chat), **Spirit Leap Menu**
(centered teammate cards, quadrant selection, adjustable card styling, sorting and key modes, incoming
leap titles, announcements, and arrival sounds), **Terminal Stats** (terminal breakdown and optional
self-only counts), and **Terminal Titles** (optional title replacement and template).
They can be enabled and configured independently.

**Blood Camp** detects the Watcher from its head texture, then tracks matching mob head textures on
Armor Stands within 20 blocks during dungeon clear. It does not require a confirmed Blood room or a
fixed height band. The assist projects the first wave 16.1 blocks along the mob's movement and later
waves 11.9 blocks after the Watcher moves. **Tick** defaults to 38 (adjustable from 35–41); the time
offset defaults to 40 ms, Ping Offset and interpolation are on, and Manual Offset defaults to 0. Green
marks the mob's current position, red its spawn, and dark aqua its final point; **Line** draws a red tracer and
**Time Left** shows the colored spawn estimate. **Watcher Bar** displays estimated Watcher health.
The Click GUI preview shows marker styles without a countdown; there is no Move HUD or separate
coordinate-list HUD during play.
**Move Prediction**, **Move Message**, **Kill Title**, **Blood Camp Assist**, **Line**, **Time Left**,
and **Watcher Bar** are on by default; **Party Move Message** is off. The default **Box Size** is 1,
with green position, red spawn, and dark aqua final colors. Disabling **Move Prediction** suppresses
move messages and the Kill Mobs title, but a recognized Watcher move still switches assist prediction
to the later-wave distance.

**Spirit Leap Menu** places up to four 200×75 teammate cards in a compact 2×2 group at the center of
the open leap inventory. Teammates are identified from validated player heads in menu slots 11–15,
so cards remain available when the party snapshot drops; party, tab, and loaded-player data fill in
class and status when present. Missing class data displays **Class unknown**. If no valid teammate
head is present, the vanilla inventory remains visible. Cards show the player's face and name. The
translucent class fills default to Tank
green (`#00AA00`), Berserk red (`#AA0000`), Mage blue (`#5555FF`), Archer orange (`#FFAA00`), and
Healer pink (`#FF55FF`). Keep the **Class Colors** master switch enabled to use these fills; each class
has an individual color picker. These colors also drive **Dungeon Class ESP** (teammate fill, outline, and
name titles) and the class-colored player labels on the dungeon map.
**Card Distance** controls the cards' screen-relative distance from center (8.5% of each screen axis
by default, adjustable from 5.5–18% and clamped to prevent overlap). **Extra Roundness** sets their
corner radius from 0–18 px (9 px by default). Any mouse button in a populated card quadrant selects
its teammate; an empty quadrant passes the click through. Clicks and configured keys use the same
resolved card-to-head mapping, and dispatch only if the corresponding live slot still contains a
player head. A resolved slot is dispatched through vanilla `PICKUP` input. Incoming leap titles appear
in the vanilla title overlay and resolve
class exclusively from the dungeon tab list; missing or invalid tab classes display **Class unknown**.
Arrival sound, title, and announcement options remain in **Spirit Leap Menu** settings.
**Show Dungeon Map** (off by default) draws the live dungeon map centered above the card group, never
rotated, with teammate names while you hold the leap item. **Map Scale** (0.5–4, default 1.5) sets the map size
and may cover the cards when large; the map stays on screen and is hidden when no live map exists. It is
also hidden while the Dungeon Room Overlay map (**Show Map**) is already visible, so only one map shows. With
the cursor over the map, any mouse button leaps to the teammate marker nearest the cursor, on the
configured press or release phase; the click is consumed even when no teammate resolves, and the
cards behave as before.

**Show POVs** renders up to four teammate views. Each view has its own world renderer, separate from the one that
draws your screen, and builds up to 4 chunks around that teammate. OpenGL and Vulkan pass the same capability checks;
the Vulkan path has not been verified in a client. **POVs stay off when Sodium is installed** (and so with Nvidium):
the separate view renderers have not been verified with it. Fabric Loader and Fabric API must be present; their patch
versions are recorded in diagnostics but are not pinned. Iris, Canvas and Distant Horizons are blocked until their
renderer interactions are verified. The first eligible loaded teammate is rendered as warmup; its frame becomes
available only after the framebuffer bindings and viewport restoration checks, then the four views take turns.
Targets are half resolution and reused, with one update per main frame and a per-view FPS cap under a shared
target-pixel budget. Unavailable teammates, or any missing chunk in the local 3x3 chunk neighborhood, keep their
quadrant hidden; the check never requests remote chunks. A render failure stays latched across menu reopens and
clears on a POV or module toggle off and on, a world change, or a successful resource reload. **POV Camera
Smoothing** (0-100, default 0 = off) eases the turning of each view's camera; it does not smooth its position.
The separate renderers have run in a singleplayer development client only: not in a dungeon, not with four views or
a far teammate, and their frame-time and memory cost is unmeasured.

Dungeon ESP is split into three modules. **Dungeon Mob ESP** owns Starred Mobs, Minibosses, and Fels.
**Dungeon Boss ESP** owns the F7 Wither Boss and known Mimic chest highlights. **Dungeon Class ESP**
highlights teammates by class: the fill defaults to the class color (**Fill By Class Color**, with a
**Class Fill Opacity** slider; turn it off to use the custom **Party Class Fill**), the outline is always the
class color, and **Class Titles** draws each teammate's name above their head in that color, with a yellow
`[H]`-style class letter in front (**Show Class In Title**), 3.25 blocks above their feet (**Title Height**) and
for every loaded teammate regardless of range, like NoFrills' class nametags. The class highlight and titles stay
active through the boss fight. Class colors are the Spirit Leap Menu colors; **Edit Class Colors** opens that module.
Profiles saved before the split keep their Wither, Mimic, and Party Classes values and on/off state.
**Secret Clicked** controls dungeon-secret click boxes and the secret chime.

Run times and bests are stored locally in `config/geileraddons/dungeon-split-personal-bests.json`;
the file is bounded, atomically replaced, and excluded from exported profiles. Run Splits aggregates
Entry through Blood Open as **Blood**, Blood Open through Watcher completion as **Camp**, and Watcher
completion through the first observed boss-entry cue as **Portal**. Floors expose that cue through their
opening boss dialogue. It then shows the tracked boss stages and the live or
completed **Run** total. F2 labels Scarf's Minions as **Minions**, F6 labels Sadan's Giants as **Giants**,
and F3 combines Professor and Transformed Professor durations into one **Professor** row while keeping
their stored phase bests intact. Every split row always shows elapsed real time first. **Second Time
Display** defaults to **Local PB** and selects one secondary value: **Srv Ticks** estimates duration
from clientbound ping packets with negative IDs, counted after their handoff to the client thread, at
50 ms per server tick; **Local PB** shows the saved real-time best in gray brackets; **Time Lost**
shows the nonnegative difference between real duration and the server-tick estimate, floored to full
50 ms intervals in red with a plus sign; or **Off** hides the secondary value. Differences under
50 ms display as `+0.00s`. The server-tick estimate is a client-observed signal, not authoritative
server duration. Existing nonzero ping-packet totals and personal-best storage remain unchanged. F7
and M7 show the aggregate Terminals row and each
tracked S1–S4 phase. Move Elements previews current split rows when available and uses an F7 sample otherwise.
The selector and sample HUD preview fit in the dev client at 856×506 with GUI Scale Auto. A live
dungeon run is still needed to validate timing against observed phase boundaries.

</details>

<details>
<summary><b>Room Alerts, Key Pickup, and Glass Doors</b> — room status, keys, and door display</summary>

<br>

**Unreleased.** **Room Alerts** report map-derived room-clear and secret status after the same room
footprint and checkmark remain stable for five client ticks. A first observation of a completed room
only establishes its state; each completion alert fires at most once per room per dungeon run, even
across brief detector gaps or footprint growth. Room Cleared subtitles ("Cleared") default to cyan and Secrets Cleared
subtitles ("Secrets Done") to green, with separate color controls. When a room jumps straight to all secrets
found, both appear: Cleared as the title and Secrets Done below it. New alerts replace the current subtitle at Minecraft's
fixed subtitle position. The two sounds are independently configurable; Room
Cleared defaults to the level-up sound and Secrets Cleared to a note-block pling. **Key Pickup**
detects key-carrying ArmorStands from clientbound entity metadata after vanilla applies it, matching
only the exact names `Wither Key` and `Blood Key`. All currently detected key stands can be highlighted
and traced at the same time. A matching metadata update triggers **Alert on Newly Spawned Keys** once
per target. The alert defaults on in a new configuration, while a saved value is preserved. Key stands
already loaded when the module starts are added as targets without a spawn alert. Item-name matching is
used only as a local pickup-packet fallback; it does not classify visual targets or trigger spawn
alerts.

Pickup confirmation also retains the exact server lines `A Wither Key was picked up!` and `A Blood Key
was picked up!`, plus named `X has obtained ... Key!` lines with optional rank prefixes. A named actor
is shown as self or teammate only when a recent complete current-party roster verifies that name;
otherwise the optional unattributed alert uses a generic key label and never guesses from proximity or
the local username alone. Local, party, unattributed, title, and sound outputs are configurable. Key
Pickup writes bounded diagnostics automatically while enabled; its trace omits raw chat and
actor/player names. Box Doors keeps its own door key-state, boxes, and tracers; it does not share Key
Pickup targets. **Glass Doors** projects configured glass states into the selected Start area
and the detected Wither/Blood door positions shared with Box Doors; it does not change server block
state. Bounded Glass Doors diagnostics are logged automatically while the module is enabled, without
a debug toggle. Live Room Alerts map transitions, packet/chat pickup routing, party-roster checks,
ArmorStand metadata timing, and key rendering still need an in-game check.

</details>

<details>
<summary><b>Dungeon Map</b> — room names, secrets, exits, and teammate markers</summary>

<br>

**Unreleased.** Dungeon Map is a movable 6×6 room map. It can show room names and secrets, doors,
checkmarks, special-room predictions, and loaded teammate markers and labels. Its settings control
map scale, room size and gap, padding, text and icon size/alignment, room and door colors, background
and outline, and player marker/name/class presentation. Hypixel only hands out the map when Mort
speaks at the run start. Until then the map is built from the rooms already loaded around you, and every
other tile of the floor's grid shows as a neutral gray placeholder (no name, type or doors), so the whole
layout is visible from the moment you enter. The map is kept when Mort speaks and fills in from the
real map item once it arrives. The map preview
in settings reflects the current choices. A **Map Info** panel is attached under the map, as wide as the map, with Odin's
two rows: secrets found, needed and total, score, deaths (or unfound secrets), Mimic/Prince/Bat markers and crypts. It has its own
switch and settings (Include Remaining, Remaining Secrets, Deaths, Hide Map Info In Boss, background color). **Background** turns the box behind the map and Map Info off. Its score, secrets, deaths, crypts and bonuses come from the same Odin-style latched score state as Score Titles (kept while a tab row is missing, so it no longer goes blank in the boss room). Its Unfound count uses the
secrets of the rooms already opened on the map. Its default uses the requested item-icon style and enables
**Illegal Map: Reveal Unopened Rooms**. The **Map Style** settings group can copy all Dungeon Map settings to the clipboard
as Base64 JSON, import bounded JSON or Base64 from the clipboard, or reset every map setting to its
declared default. Imports include the icon choice, reveal and prediction toggles, and unopened-room
fill/text colors; invalid, incompatible, or out-of-range values are rejected without changing any
settings. Known rooms show their name and local secret progress together (for example, `Flags` and
`7/7`); counts remain `?/max` until an in-room actionbar counter or green completion state confirms
progress. Unrecognized rooms remain `?`. With **Illegal Map: Reveal Unopened Rooms** off, the map
shows every room Odin marks viewable from the normal map checkmarks, the player's current room even
before a checkmark appears, and positively confirmed door cues attached to a visible room. At an
in-grid endpoint whose room is not viewable, a confirmed door also draws the existing gray question
tile as a hint; the hint is only a destination cue and never creates a room, label, outline, bridge, or
door. **Show Exits** controls both cues and hints. With reveal enabled, hints are suppressed and the
existing room and door rendering is preserved; that mode also shows map pixels marked undiscovered
and exact catalog room cores already read from loaded
center chunks; a confirmed visible room or neighboring door is not required. An exact core with an
incomplete multi-tile footprint appears as a neutral single cell until the full footprint is confirmed,
without a guessed type, name, secret count, or outline. Multi-tile names require a complete,
unambiguous footprint. Unsupported border cells stay empty. Map pixels determine distinct room types.
For shared-color categories, compatible catalog data adds a name and secret maximum only when the
type and full footprint agree; an explicit unknown-color room pixel may be resolved by an exact
complete catalog footprint. Mismatches keep the map-derived type and omit catalog identity and
secret data. Odin scans each map tile's center chunk when it loads, including chunks already loaded
when map scanning starts. It never requests or force-loads chunks. Confirmed map evidence, checkmarks,
and catalog identities survive temporary map-read gaps for the current run. Door cues merge map-pixel
edges with positively confirmed loaded door-tracker edges by grid edge. A cue renders only when it is
attached to a room visible in the selected mode; it never establishes neighboring room occupancy.
During temporary map-read gaps, retained map exits remain while core-scan fallback supplies complete
room identities or neutral single-cell occupancy for incomplete exact footprints. Unopened partial
cells still follow **Reveal Unopened Rooms**.
**Show Checkmarks** controls only its small status icon and never hides room text. **Disable
Predictions** controls predictions separately from the reveal setting. Counts are
local to the client and reset on
a new run, floor/world change, or disconnect; they are not party-synchronized. The HUD contains the
map only: no header, debug details, or footer.

Yellow/Champion rooms have no text label. Puzzle rooms show their puzzle name instead of a secret
count, including when **Room Text** is set to **Room Secrets**.

Teammate map decorations pair with the current ordered living dungeon roster only when the calibrated
map layout is valid and the decoration and roster counts match. The local marker follows the player
entity directly. If ordered pairing is unavailable, only name-matched loaded players provide remote
positions; identities are never guessed. Recently confirmed remote positions survive brief missing
updates for up to 40 client ticks, then expire; dead or departed roster entries and run, floor, world,
or connection changes clear them. Existing settings still control marker, name, and class display.
When player-name labels
are enabled during a held Spirit Leap, the full name stays inside the map viewport, moving or scaling
as needed. Plus-suffixed rank
tags such as `[MVP+]` are accepted;
removed player-info UUIDs, a world change, or connection close clear their roster entries. Because
Normal and Rare share a map color, so the display uses the Normal fallback until a loaded room
signature identifies Rare. Unopened-room reveal and map predictions have separate controls; reveal
is on by default, with its own fill/text colors and darkening setting. The “Illegal Map” phrase in
the reveal setting name is a compatibility alias for this local verified-room display behavior;
**Icon Style = Item Icon** is a separate choice. Yellow/Champion rooms and
verified miniboss metadata have independent colors. Boss entry clears the current-room highlight;
dungeon exit clears the run's visited-room history.

Odin is the only active Dungeon Map detection backend. Map pixels determine distinct room types;
catalog names and secret counts require compatible types and complete footprints. Room signatures are
read only from loaded center chunks, so cells can remain unknown when their data is not available.
Door exits merge map-pixel evidence with positively confirmed loaded door-tracker edges by grid edge;
a tracker-only edge renders only when attached to a room visible in the selected mode. With reveal off,
a confirmed visible-room exit can add a gray question hint at its in-grid, non-viewable endpoint; this
overlay does not add a room or alter room geometry. Reveal-on room and door output stays unchanged.
Temporary map-data gaps keep last-confirmed exits while loaded-core fallback supplies complete
identities or neutral partial cells; unopened cells still follow the reveal setting. A door alone never
creates a room. Teammate decorations pair with current ordered living tab rows only when counts and
layout match; otherwise name-matched loaded players are the fallback. Briefly missing remote markers
are retained for at most 40 client ticks, with dead/departed identities removed. The map and solver source/data records are
listed in the [dungeon data provenance audit](docs/provenance/dungeon-solver-data.md). Source and offline
checks still need a live run to verify alignment, names, player markers, and rendering.

</details>

<details>
<summary><b>Secret Clicked</b> — click and pickup confirmation</summary>

<br>

**Unreleased.** **Secret Clicked** is an F7 feature toggle for click and pickup confirmation. Its
controls include **Secret Boxes**, **Box Style**, configurable **Box Outline Color** and **Locked
Outline Color**, **Depth Check**, **Box Time To Stay**, **Box In Boss**, and **Item Boxes**. The
**Secret Chime** has independent sound, volume, pitch, and boss-room controls. Feedback no longer
needs a known waypoint: using a chest, trapped chest, lever, wither essence or redstone key skull, picking
up a dungeon secret item within 6 blocks, or killing a secret bat boxes that exact block and plays the chime.
A box on a chest that says "That chest is locked!" turns the locked color. Box and chime feedback
in the boss phase are off by default. Under **Click Confirmation**, **Confirmation Window (ms)** (default
1000) makes the same secret count once inside the window (a picked-up item that then unloads, or a block
clicked twice), and **Track Secret Blocks in Boss** (off by default) decides whether chests, levers and
skulls clicked in the boss room count at all. The chime is the one secret sound: Secret Routes no longer plays its own,
and a custom secret sound set there before moves to **Chime Sound**, **Chime Volume** and **Chime Pitch** here.
**Preview Chime** plays it once.

</details>

<details>
<summary><b>Secret Routes</b> — step-by-step dungeon secret routes, predev, PBs, and local recorder</summary>

<br>

**Unreleased.** Replaces the removed Secret Waypoints module with a full secret-routes engine
ported from Secret Routes Mod (zero SRM API, telemetry, updater, SSL keystore, or guild-bridge calls).

- **GitHub-synced & custom route packs:** Route catalogs (`fowroutes.json` for **FlameOfWar**,
  `3ppopkaroutes.json` for **3ppopka**, `secretlocations.json` for locked-chest levers and
  standalone secret fallback) and Known Mimic Chest waypoints (`dungeon-waypoints.json`) live in
  `config/geileraddons/secretroutes/` instead of being bundled inside the mod JAR. On every launch,
  GeilerAddons checks the tiny `routes/version.json` tag file on
  `dasdadassadwt/geileraddons-26.2` and downloads only changed or missing files atomically (staying
  cached offline between launches); use `/ga routes sync` to check manually or `/ga routes reload`
  after local edits. Place custom JSON route files in `config/geileraddons/secretroutes/routes/`,
  switch packs in the module settings or via `/ga routes pack <pack>`, and cycle room route variants
  or save per-room overrides (`config/geileraddons/secretroutes/room-overrides.json`).
- **F7 / M7 Boss Predev:** Supports **ADG** and **Classic** predev routes during the F7/M7 boss
  phase, with **Hide After Phase 2** to hide the guide after Storm. Once the boss phase starts, every other route
  (waypoints, etherwarp traces, labels, the etherwarp aim sound) is hidden; only boss predev routes show (unreleased).
- **Step progression & rendering:** Advances automatically on chest/lever/skull interaction, secret
  item pickup, secret bat death, etherwarp arrival (optional **Auto Skip Etherwarp**), or room
  completion. Draws step path **Lines**, **Particles**, **Points**, or **None** with configurable
  line width, per-category waypoint boxes (**Interact**, **Item**, **Bat**, **Etherwarp**,
  **Superboom**, **Stonk**, **Ender Pearl**, **Exit**), **Ender Pearl Aim Rays** (yaw/pitch target
  indicator), world labels (`ProjectedLabelRenderer`), and **Render Only Next Secret** or **Full
  Route** modes.
- **Settings (unreleased, consolidated):** each waypoint category keeps its own switch and color; one
  **Filled Boxes** and one **Box Line Width** apply to all of them, and later steps use a dimmed copy of the
  category color. **World Labels** has one switch, **Numbering** and **Label Size**; each label takes its category
  color. One **Tracers** switch and **Tracer Width** draw lines to the current secret and the etherwarp target,
  colored by the target type. The etherwarp aim sound sits in its own **Aim Sound** switch group. Old settings are
  converted once (each shared value takes the most common old value).
- **Helpers & audio:** **Etherwarp Aim Assist** plays a chime when your crosshair aims at the next
  etherwarp block (configurable sound/volume/pitch); **Locked Chest Lever Finder** highlights the
  lever linked to a locked chest via `secretlocations.json` when you receive "That chest is
  locked!". The secret sound is Secret Clicked's chime.
- **Room PBs, splits & HUD:** Tracks per-room Personal Bests locally in
  `config/geileraddons/secret-routes-personal-bests.json` (never exported in shared profiles) and
  includes a movable **Secret Routes** HUD panel in **Move UI** showing room, route pack/variant,
  step progress, split timer, and PB.
- **Local route recorder:** a separate **Secret Route Recorder** module in **Dev** (unreleased) holds the
  recording controls, **Recording Variant #**, **Export Route File** and **HUD Only When Recording**. Turn it on
  (with Secret Routes) to record your own routes with `/ga routes record start|stop|setbat|setexit|export|...`
  (adds walk/etherwarp/superboom/stonk/pearl/interact/item/bat steps on the client tick and exports
  to `config/geileraddons/secretroutes/routes/`).
- **Controls & commands:** Keybinds for **Next Secret** (`N`), **Previous Secret** (`B`), **Cycle
  Route Variant**, and **Toggle Route Rendering**. Commands live under `/ga routes` (alias `/ga sr`):
  `next`, `prev`, `cycle`, `reload`, `sync`, `list`, `pack <pack>`, `load <file>`,
  `room info|toggle|pack`, `pb [room|clear]`, and `record ...`.

</details>

<details>
<summary><b>Auto Kick</b> — checks Party Finder requirements per floor</summary>

<br>

Configure F1–F7 and M1–M7 separately. Each folded floor heading carries its Auto Kick switch, each
floor has an **Ask Before** toggle, and numeric requirements are entered as text. Requirements
include Cata, selected-class level, class average, secrets, secret average, MP, PB, bank,
Term/Hype/GDrag, and duplicate-class checks.

The PB limit accepts `m:ss` (for example, `6:42`) or legacy seconds; a player's PB must be that
time or faster. Enter `0` to disable the PB check.

Auto Kick only enforces requirements while you are party leader. Automatic kicks first wait a
random 1–2 seconds, send the reasons to party chat, wait another random 1–2 seconds, and then kick
if leadership and membership are still valid. Multiple actions are serialized. **Ask Before**
instead shows the reasons client-side with a clickable **Kick** button and schedules no command.
Missing API data never causes an automatic kick.
The profile retry window and retry interval are configurable under **Safety**; after the window
expires the mod stops retrying and offers a manual **Kick** action, with a reminder to ban or
ignore the player yourself if that is what you want.

</details>

<details>
<summary><b>Experimentation Solver</b> — reads Experimentation Table boards</summary>

<br>

The Experimentation Solver recognizes **Chronomatron**, **Ultrasequencer**, and **Superpairs**. It
shows the sequence or discovered card information in a configurable overlay and can prevent clicks
that do not match the current sequence step (Superpairs clicks are never blocked this way). Preview depth, colours, dimensions, and the selected
sound, pitch, and volume are configurable. **Hide Text Above Board** hides the vanilla text above
the experiment; **Show Superpairs Clicks Remaining** shows the remaining clicks as a badge in the top
right of the board, also when the text is hidden (red at 3 or fewer). Superpairs cards are coloured by
state: collected green, +clicks and Instant Find power-ups blue, opened but not collected orange, and the
card you are clicking yellow. **Queue Superpairs Clicks** (on by default) sends a click again when its card
does not open within **Queue Click Retry Delay** (300 ms by default, up to 5 tries) and blocks your other
board clicks while it waits. **Max Click Alert** (on by default) plays the selected sound once when an experiment
reaches its maximum-click milestone. **Complete Sounds** also enables that same milestone sound.
There is no chat alert. Its input assistance is separate from
**Auto Experiments**; Superpairs is manual-only.

</details>

<details>
<summary><b>Auto Experiments</b> — replays supported experiment sequences</summary>

<br>

Auto Experiments can replay **Chronomatron** and **Ultrasequencer**. Choose the games to automate and
set the first-click and between-click delays. **Superpairs is not automated.** Chronomatron continues
to use the shared experiment session. Experimentation Solver and Auto share one experiment-board
owner and session, so enabling both does not create duplicate board observations. Ultrasequencer Auto
consumes the shared solver's complete immutable sequence view and keeps a separate timed execution
cursor; it does not parse a second board sequence or treat vanilla click dispatch as server
acknowledgment. Each
click is guarded against the current screen, menu, session, and slot. Manual input, an incomplete or
changed solution, or a refused/uncertain dispatch pauses the executor without retrying a click. Its
diagnostics record solver progress, Auto cursor/delay state, ownership, pause reason, and dispatch
result; these do not establish live server acceptance. The shared solver logic/model and Chronomatron
path were not changed by this Auto integration; Chronomatron remains on its existing scheduler. While the
matching Ultrasequencer is open, Experimentation Solver also shows Auto's cursor for the exact active
screen, menu, session, and solution; this is display-only and does not affect manual click protection.
Experimentation Solver's **Max Click Alert** plays the selected sound once at the maximum-click
milestone. The alert defaults on, and **Complete Sounds** also enables the same milestone sound.

</details>

<details>
<summary><b>Dungeon Guide</b> — run player-authored Catacombs route guides</summary>

<br>

**Unreleased.** Each floor has one named route containing every built-in and saved custom phase.
Legacy routes migrate into that route in phase order, with their original route and step order
preserved within each phase; the original files are archived for recovery. The editor groups steps by
phase and keeps the selected step's label, position, phase, conditions, and shape in one inspector.
Appearance and searchable macro controls are collapsed until needed. Add a step at your feet or at
the block under your crosshair. Box, ring, beacon, and text-only shapes are available. World labels
are plain text without a backplate.

Choose **ALL** or **ANY** for manual advance, radius, delay, chat phrase, and detected phase
conditions. Chat phrases can match an **Exact** normalized line or a **Contains** phrase; saved routes
without a match setting keep the Exact behavior. Manual advance remains available alongside automatic
conditions, and does not block those conditions. Only the active step is marked and traced; after its
conditions pass, the next step appears. Each step can enable **Skip ahead**: entering its trigger
radius jumps to the furthest later enabled step in the selected route and leaves that target active.
Bypassed steps do not fire their linked macros. Forward phase changes also advance past earlier-phase
steps without firing their macros; a phase regression does not rewind progress. New steps on the
active floor use its phase only after detection or a manual choice establishes it. If that phase is
unknown, or when adding to another floor, the selected step's valid phase is used, then **Entry**.
Turn on **Always Display All Route Steps** to keep every step in the active phase visible after progress
advances. The module's normal keybind opens the editor. In the editor, **Simulate** cycles through the
floor's phases and filters the route list to the selected phase without changing a live run. Inspector
fields have explanatory tooltips, and outline, fill, and label colors use the Click GUI color picker.
An optional linked enabled macro runs its **On Call** stack when a step advances. Each Ring step has
its own ring count, height, radius, speed, line width, and optional filled interior in the advanced
appearance section; these controls appear only while that step uses the Ring shape. Its **Marker
size** scales the ring height and radius. Filled interiors start off. Older routes with shared ring
settings migrate those values to each existing Ring step; imported older routes receive the same
migration. Guide status remains an ordinary HUD panel.

Dungeon presence and floor are read from the displayed scoreboard independently of Party Finder
Stats and Auto Kick. When the dungeon is detected but its floor is unknown, Dungeon Guide stays
inactive instead of assuming F1. Use its **Choose Dungeon Floor** action to open the floor picker.
The manual choice remains until leaving the dungeon,
then automatic detection resumes. The **Edit Guide Stages** action opens the per-floor stage manager:
choose a stage manually or return to automatic detection, and add, reorder, or remove custom stages
with exact-chat, location-radius, or timer triggers. The built-in ordered stage model starts with
**Entry**, **Clear**, **Blood Open**,
**Blood Clear**, and **Boss Entry**, then adds floor-specific boss steps: **Bonzo** on Entrance;
**Bonzo's Sike/Bonzo** on F1; **Scarf's Minions/Scarf** on F2; **Guardians/Professor/Transformed
Professor** on F3; **Thorn** on F4; **Livid** on F5; **Terracottas/Sadan's Giants/Sadan** on F6;
and **Maxor/Storm/Terminals/Goldor/Necron**, plus **Wither King** on M7. **Complete** ends each
stage list. These are available route groups and selectable stages; they do not all have automatic
chat evidence. Chat recognition covers run start, blood opening/clearing, boss entry/defeat, and
specific dialogue or terminal milestones on supported floors. Saved custom phases and older broad
Blood/Boss phase IDs are retained during migration. The route editor provides built-in and saved custom phases;
route markers are depth-tested by default, and their **Draw Through Walls** option is a direct choice. Scoreboard
formats, stage chat, and floor transitions still need live verification.

</details>

<details>
<summary><b>Box Doors</b> — highlight dungeon doors</summary>

<br>

**Unreleased.** Box Doors retains Normal, Glass, and Start classification for dungeon tracking but no
longer submits boxes for those classes; visible door boxes are limited to closed Wither and Blood
doors. They have separate
fill and outline switches, colors with opacity, and through-wall options, and default to red without
the matching key and green after that door's key is carried or the server reports its pickup. Wither
and Blood key state is tracked separately. The map's visible 1×1 Entrance countdown tile still
identifies its connected Start door.
The Wither-door and Blood-door tracers each have
an independent enable switch and share color, width, and through-wall controls. Each tracer starts
The Wither trace follows the route from the player's current mapped room toward Blood, including the
pink 1×1 Fairy Room on the critical path. It targets the next ordered CLOSED door even when the player
is far from that door or not next to its room boundary. An OPEN route door advances the target;
UNKNOWN state holds that target without drawing a line. If map routing is unavailable, incomplete, or
ambiguous, the tracker-ordered Wither route is used, followed by the Blood door. This fallback also
skips only authoritatively OPEN doors and holds at UNKNOWN state. Both tracer lines ignore **Door Render
Range**; that setting continues to cap door boxes, and **Wither Doors Ahead** affects boxes only. Blood
is withheld while a Wither route target is next, so the two lines do not compete.
The **Blood Rush Classes** group has a general **Filter by Blood Rush Class** switch, off by default,
plus Tank, Healer, Mage, Berserk, and Archer toggles that all start on. When enabled, Box Doors reads
the local player's class from the live tab-list row and gates both boxes and tracers. A missing or
unrecognized row, or an unchecked class, hides both; door tracking continues.
The dungeon tracker keeps one Wither/Blood record with each door's identity, type, bounds, and coal or
red-terracotta source positions. It retains those records across non-source and open-state rescans and
chunk unloads; Box Doors and Glass Doors consume the same records. The latest authoritative state gates
ESP: only CLOSED doors are eligible, while OPEN or UNKNOWN doors are hidden. Glass clears at an
authoritative air update. Bounded door-selection, route source, class resolution/filter decision,
presence, eligibility, and render-submission diagnostics are logged automatically while Box Doors is
enabled; the log does not prove that pixels were visible on screen. The scanner works in bounded slices
of already-loaded chunks and does not request new chunks.
The **Glass Doors** module starts off on a fresh configuration. Its independent Start, Wither, and
Blood replacement toggles are on by default when the module is enabled. Start selection records the
first loaded player pose, then scans the forward grid edge whose center is 17–20 blocks ahead, using the
nearest cardinal yaw within 10 degrees. Every 20 client ticks it samples a 5-wide × 4-high × 3-deep
volume at the fixed `y=69..72` band, reading only already-loaded positions. The scan must be fully loaded
(60/60 positions) and contain exactly one face-connected component of regular or infested Chiseled Stone
Bricks across the full 3D volume; the panel may span any or all three depth slices. The first complete scan
with one component selects it immediately, before source blocks can transition to Barrier or Air.
Missing/unloaded samples, non-cardinal yaw, an out-of-range edge, unsupported materials, or multiple
disconnected panels leave Start unchanged and retry later. Only the selected chiseled source positions
become glass targets; other blocks in the scan volume remain unchanged. The calibrated map Entrance scan
is diagnostic-only and cross-checks the spawn-selected edge. The old Mort setting key remains inert for
saved-config compatibility, is hidden from the settings UI, and Mort/spawn data is diagnostic only.

For temporary panel-position evidence, target one chiseled Start-door corner and run `/ga startdoor mark`,
then target the opposite corner and run it again. `/ga startdoor cancel` clears a pending point. The
capture checks authoritative source blocks, reports the region relative to the calibrated Entrance grid,
and is discarded on cancel or run/map change; it does not save an anchor or alter the current selector.
An unsupported mark reports the clicked block ID and authoritative source ID. Manual marks are
diagnostic-only and never select replacement targets.

Selected Start sources project configured glass for each selected non-air state, including Barrier.
Authoritative air clears glass immediately and retires that position; later non-air updates at a retired
position remain unchanged until world/dungeon state is reset. Wither and Blood masks begin from every
Coal Block and Red Terracotta source respectively inside the detected door bounds. Later server non-air
states such as Barrier remain projected. Authoritative air removes glass and retires that source
position. A full chunk refresh rebases authoritative states and reapplies retained non-air selections;
actual chunk unload or world reset clears the affected masks. Disabling the module or a door type
restores its currently loaded positions while retaining active masks in the current world.

Wither and Blood masks begin from Coal Blocks and Red Terracotta respectively inside the tracked door
bounds. Later server non-air states such as Barrier remain projected. Authoritative air removes the
glass immediately while retaining that position's mask; a later non-air state can project glass again.
A full chunk refresh rebases authoritative states and preserves active masks; an actual chunk unload
or world reset clears them. Disabling the module or a door type restores its current loaded positions
while keeping active masks for the current world.
**Replacement Blocks** keeps the searchable registered-block picker for each door type; the defaults
are clear glass, black stained glass, and red stained glass. Server block updates are cached as the
authoritative source and reconciled on the client thread before dungeon trackers consume them. Chunk
loads seed the source cache after Vanilla installs the chunk; full chunk refresh rebases authoritative
states and reapplies retained selections without forgetting them. Actual chunk unload evicts its cache
without restoring into dropped storage. World teardown restores still-owned loaded positions from the
latest server state. Vanilla mining queries use each owned projection's latest authoritative source
state, preserving its block-specific mining behavior through source and Barrier transitions.

The local projection is renderer-independent, including with Sodium/Nvidium, and the projection itself
sends no block-action packet or changes server state. Because it updates the local world state, local
collision and selection can follow the projected glass while active; ordinary player interactions
still use Vanilla's normal interaction path and packets. Bounded replacement, Start-gap selection,
source transitions, and mining-state diagnostics are logged automatically while Glass Doors is enabled;
no debug switch is required. The Start trace reports the first loaded player pose, spawn-facing grid edge,
yaw and forward-distance window, exact `y=69..72` volume bounds, 60-position loaded status, per-depth
material counts, full-volume 3D component count, selection outcome, and selected source positions. The map
Entrance scan is retained as a diagnostic cross-check only. Mort and spawn data are diagnostic only.
Source and focused offline checks
can establish selection rules but cannot prove the panel mapping or rendered appearance in a live
dungeon; live verification remains pending.

</details>

<details>
<summary><b>i4 Helper</b> — Catacombs F7/M7 4th device</summary>

<br>

Takes the guesswork out of the 4th device puzzle.

- **Boxes the panel** — completed blocks in red, the live target in green.
- **Marks where to aim** — a bright dot on the exact spot for the current shot, so you're not eyeballing block edges mid-fight.
- **Shows the next shots too** — every still-open block gets a dimmer marker, so you can pre-aim instead of reacting.
- **Plays a jingle** when your team finishes a device, and hides the notification spam that buries it.
- **Recovers instantly when you land back on the plate.** Arriving part-way through a device, or stepping back on after the device itself went inactive, re-reads the live target instead of guessing a blank board.

Colours and marker sizes are all adjustable.

</details>

<details>
<summary><b>Tiki Helper</b> — Sneaky Tiki hunting in Torrhus</summary>

<br>

Sneaky Tikis are three stacked heads that have to be rotated into alignment by clicking them. This module handles finding them and telling you exactly what to click.

**Waypoints** — boxes every saved tiki spot, green if one is standing there and red if not. Markers stay put after the spot leaves render distance, so you keep your bearings while running a route. An optional tracer line points at the nearest solvable tiki (and automatically points to the active `/ga tiki train` beacon whenever guided training is running).

**Solver** — floats a number over the head that needs clicking. `+3` means left-click it three times, `-2` means right-click it twice. It updates the instant a click registers, and handles the case where one head is hidden behind another block — you still get the direction, marked `+?`, because the count genuinely can't be known. The rest of the solve shows too, greyed out ahead of time, so you can see every remaining click instead of just the next one. When several plans need the same number of clicks, it picks the one that keeps you on the fewest heads, so you move your camera as little as possible; with the default rule every tiki solves on a single head in one direction. The plan you see first stays the plan while you click through it; it is only worked out again after a wrong click.

**Skull Outline** — on by default. Boxes the head to click right now, sized to the head itself, in **Left Color** for a left click and **Right Color** for a right click, half see-through and visible through walls, so you can find it without looking at it first.

**Debug Logging** — off by default. Writes every rotation, click and sound to a file. This is how the solver's rule was worked out, and it's there for anyone who wants to check that rule against a live server.

The module switches itself on only in Torrhus, and sits idle everywhere else in SkyBlock — so it costs you nothing while you're doing something else. The card in the menu tells you where you currently are when it's idle.

</details>

<details>
<summary><b>Safari Floor Drops</b> — highlights drops in the Critter Safari</summary>

<br>

Boxes floor drops as they appear, so you spot them without sweeping the floor with your eyes.

There's no list of spots behind this. A drop is caught **when it spawns**, from the particle the server sends at it, and confirmed by the model it's made of — so it works on spots nobody has mapped, and a drop someone else already took stops being marked instead of leading you to nothing. Boxes clear themselves a few seconds after the drop goes, and immediately once you act on the block.

**Depth Check** decides whether walls hide the box. On means it behaves like anything else in the world; off means you see it through terrain.

The module only runs on the Safari and sits idle everywhere else, so it costs you nothing while you're doing something else.

</details>

<details>
<summary><b>Hideyho Finder</b> — boxes the Hideyho wherever it is</summary>

<br>

Sweeps the Haunted biome once a second for the Hideyho itself and boxes it through walls until it's gone.

**It only runs in Haunted**, that being the only part of the Safari a Hideyho spawns in, so it costs you nothing while you're working the other three. The card tells you when it's idle for that reason. Which biome you're in comes from the biome the server reports rather than from a map of coordinates, so there's nothing to go stale when Hypixel moves a wall.

**It looks for the critter, not for the places it hides.** A list of hiding spots goes stale the moment Hypixel adds one, can only ever check spots whose chunks happen to be loaded, and misses a Hideyho standing a few blocks off a listed spot — so there isn't one. Nothing needs triggering and no chat line needs catching: if it's in range, it's boxed.

It's recognised by its skin, with its name as a backup so a reskin doesn't quietly switch the module off.

**Debug Mode** boxes every fake player in range in a faded colour — that's how you tell "it wasn't there" apart from "it was there and wasn't recognised".

Scan rate and colour are both yours to set.

</details>

<details>
<summary><b>Sparkling Critter</b> — finds the rare variants, and can call them out</summary>

<br>

Sweeps the Safari for sparkling critters and boxes them through walls, with the species written above each one.

**It reads name tags.** Hypixel names the label above a rare one `Sparkling Rockmite` rather than `Rockmite`, and a name tag renders through terrain in vanilla anyway — so this points out something that was already on your screen, it just stops you having to notice it. A label is matched whole, so a dropped item called a "Sparkling Tepid Shard" is not mistaken for a Tepid.

Boxes follow the critter rather than its name tag: Hypixel floats that on a separate marker with no hitbox at all, and the mod resolves it back to the mob underneath — never to a player standing nearby.

**Telling your party.** Off by default. When it's on, the first time a sparkling comes within your **Range to Send** it posts `Sparkling Rockmite found at x:131 y:54 z:12` to party chat. Each critter is called out once, and one that was too far away when you first saw it still gets called out when you get closer.

**Debug** prints that line to your own chat instead of sending it, and never sends anything while it's on — so you can watch exactly what it would say without messaging anybody.

Colour, text size, an optional tracer line and the sweep rate are all yours to set.

</details>

<details>
<summary><b>Critter Tracker</b> — dex progress, what's missing, Hunter trades, and shard value per run and per hour</summary>

<br>

Follows one Critter Safari run from the moment you arrive. It reads your `CAPTURE!` lines and your party's `LOOT SHARE!` lines, so it counts what the party has caught **since walking in**, which the in-game Critterdex cannot (it counts everything you have ever caught).

Three movable panels (drag them with **Move Elements**):

- **Critter Progress**: run time, party and personal dex counts, a bar per biome, the run's value, coins per hour, your Hunting Hotspot, how many Snooper and Troodon walls are left, and the Rockmite mounds found and broken.
- **Critter Missing**: what is still uncaught in the biome you are standing in. A species with a fixed number of spawns (Gemzie 3, Troodon 3, Gazer 4, Wumpa, Hideyho and Doomspiral 1) stays listed until every one is caught, unless **Unique Catches Only** is on. Snoozle drops off once every Cavern wall is broken and none came.
- **Critter Hunter Trades**: the Hunter offers found this run, nearest first.

**Time, money and money per hour.** **Track Shard Value** prices the shards you received (your own catches plus loot share) at the live Bazaar and shows the total and the coins per hour. **Price Mode** picks instant sell, sell offers, or both side by side; both are top-of-book prices with the 1.25% Bazaar tax taken off. The per-hour figure waits for the first minute of a run. Prices come from Hypixel's public Bazaar endpoint, two minutes apart at most; no key or account is needed and nothing about you is in the request. A finished run keeps its length and value until the next one opens.

**Nearby counts.** **Show Nearby Counts** lists the critters around you, but only those in line of sight. Turn on **Count Through Walls** to count every critter within 64 blocks, seen or not.

**New instance.** Warping to another Safari instance while you are still in the Safari starts a fresh run (tallies, mounds, walls and bee spots reset); leaving the Safari for a few seconds does the same.

**Commands.** `/critters` (or `/ct`) prints the run summary. `/critters missing`, `copy`, `share` (posts the missing list to party chat), `players` (unique catches per player per biome), `prices` (refresh now), `text`, `reset`, `waypoints`, `debug`. Quick toggles: `/critters hud`, `panel`, `alerts`, `biomedone`.

Warden Darkness removal lives in **No Render** (the **Warden Darkness** switch); it drops the Darkness effect on your client and sends nothing to the server.

Not here: the History and Stats tabs, log replay and the tabbed run screen of the mod this follows ([Critter Mod](https://github.com/MrCloudy2/critterMod)).

</details>

<details>
<summary><b>Critter Markers</b> — boxes the Safari's walls, bee spots, mounds, trades, Bloodbats and Duplico</summary>

<br>

Each marker has its own toggle and colour, and shows only in its own biome (all off by default except Bloodbat Boxes):

- **Snooper Walls** (Cavern) and **Troodon Walls** (Icy): the preset positions, kept until you have looked at one and seen it broken.
- **Bee Spots** (Forest): the eleven preset spots. Looking at one tells you whether it is a nest (its own colour) or a hive or nothing (the mark goes). Punching a nest and getting a bee out clears it.
- **Rockmite Mounds** (Cavern): found by looking at them, then kept until you look and see them gone.
- **Hunter Trades**: where a Hunter offered you a shard.
- **Bloodbat Boxes**, **Duplico Boxes**, **Hideonwall Boxes** and **Hideonfloor Boxes** (on by default): a box on each Bloodbat you can see, and on each Duplico and Hideonwall the client has even while it hides (as Skyblocker does for Duplico). **Hideonfloor Boxes** boxes every green shulker box block in the Forest; that is how the Hideonfloor hides, and it only reads blocks the client holds as block entities. Each has its own colour. The old preset Hideonwall perch spots were only possibilities and are gone; Hideonwall ESP is no longer a separate module, and an old Hideonwall ESP setup carries over to these settings.

**Depth Check** (Display, off by default) applies to every box here: off draws them through terrain, on hides them behind blocks.

**What it will and will not tell you.** A fixed position is map knowledge, so it is boxed through terrain. Anything read from the world (a wall's state, a nest, a mound, a critter) is only used once you have a clear line to it, because the server sends blocks and entities far past what you can see. A partymate breaking a wall across the Cavern does not clear your mark until you look.

Floor drops, sparkling critters and the Hideyho are not here; they are their own modules.

</details>

<details>
<summary><b>Critter Alerts</b> — encounter, milestone, Macaw and Hunter trade calls, with party sharing</summary>

<br>

Calls out: Gemzie, Wumpa and Doomspiral at ready, started and done (each its own toggle, and only while you are in that biome unless **Encounter Alerts In Biome Only** is off); a biome completed, everything except the Macaw, and everything done; a Macaw spawning (from the Birdfeeder line or by seeing one), optionally the Bluebird and Parakeet too; a Hunter trade offer with its biome and coordinates; and your Hunting Hotspot. Sound is off by default. `/critters testalert` fires the main ones so you can check them.

**Party and all chat.** Every announcement has its own audience: nobody (the default), party or all chat. Posts are queued and spaced one a second so a burst cannot trip Hypixel's chat limits.

**Trade sharing.** A Hunter trade posts as `Hunter Dennis (Icy -106 87 -7): Gimmiegold Shard for Purple Gem` and `Trade taken: Gimmiegold Shard`, the same wording as Critter Mod, so partymates on either mod see your trades in their tracker and boxes. **Read Shared Trades From Party** controls reading them; your own name is ignored.

</details>

<details>
<summary><b>Queen Ant Alert, Blue Jay ESP, Lasso</b> — Torrhus Canyon and Galatea hunting helpers</summary>

<br>

All three are in **Hunting** and off by default.

- **Queen Ant Alert** (Torrhus Canyon): a Queen Ant spawns 1 in 40 per Ant when you break an Anthill in Ant's Cave. When its name tag shows up you get a `QUEEN ANT!` title and a sound, and it gets a box, a tracer and a world label. **Party Message** (off by default) posts `Queen Ant at x: 123 y: 23 z: 511` with your own position. One alert per queen, at most one every 30 seconds.
- **Blue Jay ESP** (Torrhus Canyon): boxes Blue Jays and colours them by the `/!\` mark on their name tag: red while it has seen you, yellow while it settles, green (`Blue Jay - lasso now`) once the mark is gone. Lassoing one early scares it off. Colours, tracer, labels and range are settings.
- **Lasso** (Galatea, Torrhus Canyon): a movable HUD panel (place it in Move Elements, box off with **Background**) with the stamina bar of the critter on your lasso and `REEL NOW` at the reel point; the reel point follows your lasso tier (Abysmal, Vinerip, Entangler, Everstretch). **Reel Sound** (on) and **Reel Title** (off) fire on the REEL prompt. **Auto Reel** (off) right-clicks once per REEL prompt after a random **Reaction** delay (default 180-320 ms) and holds the click for a random **Click Hold** (default 60-110 ms); it does nothing while a screen is open, the lasso is gone or you switched items. Auto Reel is an input automation; use it at your own risk on Hypixel.

The name tags are read the way the wiki describes them and have not been checked in a live game yet.

</details>

<details>
<summary><b>Fishing</b> — bobber timer, bait, rare catches, geysers, hotspots and lava (SkyHanni behavior)</summary>

<br>

Seven modules in the **Fishing** category. All are off by default and only work on SkyBlock.

- **Fishing Bobber Timer** — a movable `Bobber: 5.3s` line while you hold a rod and the bobber is out. **Start On Liquid Touch** starts the clock when the bobber first touches water or lava instead of at the cast.
- **Fishing Hook Display** — mirrors the game's own hook timer big: when a fish is on its way the game puts a countdown on the hook, then `!!!` when it bites; this shows that text as a movable HUD element (place it in Move Elements), sized by **Text Scale**, with an optional **Bite Sound**.
- **Fishing Bait** — reads the bait in your last hotbar slot and shows `1,234x Name` with its icon while you hold a rod, or `No Bait` in red. **Bait Change Warning** gives a title, a click and a chat line when you switch to another known bait or the remaining bait reaches zero (ignoring unknown slots such as the SkyBlock Menu); **No Bait Warning** does the same when you cast while bait is known to be at zero. The bait is read from the `Bait Remaining` line of the item, so it needs the usual SkyBlock bait item in that slot.
- **Sea Creature Alerts** — when your catch chat line names one of the 23 rare sea creatures (Water Hydra, Lord Jawbus, Thunder, Yeti, Reindrake and the rest) it shows a title and plays a sound; **Show Creature Name** switches the title between the creature's name and `RARE CATCH!`. Another player's rare creature that spawns nearby, read from its name tag, gives a `NEARBY!` title. **Announce In Party** (off by default) posts `I caught a Lord Jawbus!` to the party, with a `DOUBLE HOOK: ` prefix for a double hook. Creatures within 30 blocks get a green box. It is off in dungeons and Kuudra.
- **Geyser Fishing** — on the Crimson Isle, finds the trophy-fishing geyser from its cloud particles and draws a thin box at y 117.9 within 96 blocks; **Only With Rod** draws it only while you hold a rod, and **Hide Particles Near Bobber** drops the geyser's particles when your bobber sits in them.
- **Hotspot Radar** — after you use the Hotspot Radar, the flame particle path it leaves is fitted and extrapolated to the hotspot, which is marked `HOTSPOT` with its distance and an optional line from your crosshair. The mark clears within 10 blocks. There is no island pathfinding; a guess more than 1000 blocks away is ignored.
- **Lava Replacement** — draws lava as water (on the opaque layer) so the bobber is easy to see: on the Crimson Isle, in Kuudra, in the Catacombs, or everywhere. It is purely visual. Chunks rebuild when it switches on or off.

Each module writes its own automatic log. These are ported from SkyHanni's behavior and have not been checked in a live client yet; see [future ideas](docs/project/future-ideas.md#fishing-follow-ups).

</details>

<details>
<summary><b>Mining</b> — commissions, powder, HotM, chests, Mineshaft, Glacite, Crystal Hollows and Dwarven Mines helpers (SkyHanni and Skyblocker behavior)</summary>

<br>

Thirteen modules in the **Mining** category, split into Crystal Hollows, Dwarven Mines, Glacite Tunnels and General subcategories. All are off by default and only work on SkyBlock. HUD modules share
**Background**, **Text Color**, **Background Color** and **Text Scale**.

- **Mining Commissions** — your commissions and their progress, read from the tab list (or the Commissions menu while it is open). Names and progress only. **Hide Completed**, **Highlight Completed**, **Highlight Done In Menu** (fills finished commissions green in the Commissions menu, which the Royal Pigeon opens).
- **Mining Powder** — Mithril, Gemstone and (**Show Glacite**) Glacite powder from the tab list, with **Show Gain** and **Show Per Hour** for the session. **Drill Fuel Bar** draws the fuel as a bar on your drill.
- **HotM Tree Helper** — in the Heart of the Mountain menu: **Level On Slot** shows each perk's level as a number, **Highlight Perks** marks maxed, affordable and unaffordable perks, and the hover text can add **Powder Spent**, **Powder To Max**, the powder for the **Next Levels** (default 10, reduced to the levels the perk can still take), **Tokens On Heart** and **Powder You Have**. The Heart of the Forest has its own module, **HotF Tree Helper**, under Foraging.
- **Powder Chests** — in the Crystal Hollows, boxes powder chests that appeared near you (not ones other players opened), with an **ESP Range** (0 shows every chest, default 40), **Timer On Chest**, **Show Chest Age** and **Connect Chests**, a line from the first chest to the last. **Color By Time Left** turns the box red as the timer runs out.
- **Mineshaft Timer** — time in the current Glacite Mineshaft with the best and last time and an optional chat summary.
- **Corpse Finder** — in a Mineshaft, boxes each frozen corpse through walls with its type (Lapis, Mineral, Armor of Yog, Vanguard). **Hide Looted** and **Line To Corpse** are optional; the tab list says which are looted.
- **Metal Detector** — the Mines of Divan treasure solver, after SkyHanni: shows where the chest can be from your readings and marks the best spot; **Stop When All Tools** and **Pling On Match** are optional.
- **Glacite Guide** — draws a route (coloured by target with **Colour By Target**: Peridot green, Citrine brown, Onyx black, Aquamarine blue, Tungsten gray, Umber orange) through the Glacite Tunnels to your next commission or gemstone target, started by a left click on the Royal Pigeon (**Left Click Royal Pigeon**, on by default; turn it off to show the route automatically).
- **Heat and Cold** — **Mute High Heat** drops the Crystal Hollows heat sound while your heat is 90 or more and you are at y 65 or below, and **Cold Overlay** blues the screen once the Glacite cold passes **Cold Threshold**, up to **Max Opacity**.
- **Goblin Highlighter** — boxes your own Golden and Diamond Goblin and Goblin Raid Superprotectrons, latching onto the goblin body (excluding real players) until it dies or despawns.
- **Mining Events** — the active mining event with its time, a title when one starts, a goblin spawn alert and a Don Expresso reminder. An **Islands** section picks where it runs: Dwarven Mines (with the Glacite Tunnels) and Crystal Hollows by default; tick any other island to add it.
- **Mining Solvers** — **Fetchur** names today's item from his hint, **Puzzler** boxes the dig spot, and the **Fossil Excavator** solver colors the best slot green with its chance.
- **Crystal Hollows Helper** — waypoints for the Hollows structures, found without walking in by reading the block patterns of chunks you already have loaded (**Scan Loaded Chunks**: nearest chunks first, up to six every tenth of a second within a 3 ms cap, each chunk at most twice a lobby; King Yolkar and Odawa are NPCs and are marked when their name tag comes into view; it only reads blocks the client has and sends nothing) or when the sidebar names the area you are in, plus a Crystal Nucleus marker and a box on treasure chests you uncover. When coordinates appear in chat, the mod asks what they are with one-click buttons (the structure it guessed comes first) and adds nothing by itself. `/ga hollows add <structure|other> [x y z]`, `remove <name>`, `list`, `clear` and `share [name]` (sends `Name: x y z` to party chat) manage the markers. **Show Map** adds a movable HUD map of the whole Hollows (Nucleus, markers and you as an arrow that turns with you; **Map Size**; **Map Image** draws Skyblocker's picture of the Hollows under it). There is no server sharing; Skyblocker's websocket is not used.

Each module writes its own automatic log in `Mining/`. The modules are ported from SkyHanni and Skyblocker behavior and have not been checked in a live client yet; see [future ideas](docs/project/future-ideas.md#mining-follow-ups).

</details>

<details>
<summary><b>Mob Highlight</b> — box any mob you name</summary>

<br>

In the **Combat** category.

Make as many highlights as you want, each with its own colours and its own text to match.

- **Match by name or by type.** Name matches what the mob calls itself, so `crypt ghoul` finds it whatever level tag Hypixel hangs off it. Type matches what kind of thing it is, so `zombie` catches every zombie regardless of name.
- **Colour codes and levels don't get in the way.** Matching runs on the readable text, ignoring case, so you type what you see rather than what the server sent.
- **Two colours per highlight** — outline and fill, set separately — plus its own depth check and its own scan rate.
- **Latched until gone.** Once a highlight matches a mob, it stays latched onto that mob until it dies, despawns, or you change the rule.
- **Its own switch, on its own heading.** Turn a highlight off without deleting it or opening it up.
- **Pick the islands it runs on.** Each highlight has its own **Islands** list, folded up inside it, covering every island the mod can recognise. **They all start off**, so you say where a highlight belongs rather than switching off the two dozen places you didn't mean. Where the island can't be named at all — single player, another server, or the moment before the handshake lands — the highlight stays idle until the official API supplies a recognised island. It never guesses from terrain or scoreboard text. Highlights made before this existed keep their old all-island selections until you narrow them.

Highlights are built in the settings panel itself: **Create Mob Highlight** adds an empty one, and each becomes its own foldable section you fill in. No separate screen to keep in step.

Use **Manage Folders** to organize highlights into nested groups. Folders are independent from the
Macros and Block ESP trees; renaming or moving one never changes another feature's folders.

</details>

<details>
<summary><b>No Loading Screen</b> — skip the terrain loading screen</summary>

<br>

Closes the terrain loading screen shown after joining a world or changing dimension, so the game is visible at once. The
chunks still load in the background and your character does not move until its chunk is loaded, as in vanilla, so you can
briefly see an unloaded world. The connection screens ("Joining world", reconfiguring) and the startup loading overlay are
not touched. Off by default.

</details>

<details>
<summary><b>General settings: Custom Window Icon, Discord</b></summary>

<br>

**Custom Window Icon** (off by default) swaps the game window and taskbar icon for the GeilerAddons logo and restores the
vanilla icon when switched off. It is skipped on macOS and on Wayland, where the icon cannot be set safely. **Open Discord**
opens the official server after a link confirmation.

</details>

<details>
<summary><b>Aliases</b> — type a short word, send a command</summary>

<br>

Type an alias in chat and the server receives its command instead: the alias `dh` set to `warp dh` sends `/warp dh`.
Add an alias with the **Alias** and **Command** fields and **Add Alias**; each saved alias has its own switch, editable
command and **Delete**. The whole message must equal the alias (case and a leading `/` are ignored), the command may be
typed with or without a slash and is always sent as a command, and a replacement is never aliased again. Up to 128
aliases are stored in `config/geileraddons/aliases.json`.

**Built-in Aliases** (one switch, on by default) send Hypixel dungeon queues without Odin: `f1`–`f7` run
`joininstance CATACOMBS_FLOOR_ONE`–`CATACOMBS_FLOOR_SEVEN`, `m1`–`m7` run `joininstance MASTER_CATACOMBS_FLOOR_ONE`–`…_SEVEN`,
and `t1`–`t5` run `joininstance KUUDRA_NORMAL`, `KUUDRA_HOT`, `KUUDRA_BURNING`, `KUUDRA_FIERY`, `KUUDRA_INFERNAL`. They are
not stored in `aliases.json`, cannot be deleted, and a saved alias cannot reuse their names. The whole module must be
enabled for them to work.

Every enabled alias, built-in and saved, shows in chat tab-completion (type `/m` to see `m1`–`m7`). A new alias shows
at once; a disabled or deleted one stops showing. A name that is already a client command (such as `ga`) keeps that
command and is not offered as an alias.

</details>

<details>
<summary><b>Instance Requeue</b> — requeue automatically after a dungeon run</summary>

<br>

Sends `/instancerequeue` after **Requeue Delay** seconds (default 2, 0-30) once the run's `> EXTRA STATS <` line appears.
**Disable On Leave/Kick** (on by default) skips the requeue after anyone leaves the party (you leave, are kicked or it
is disbanded, or a teammate leaves, is removed or is removed as offline), including during the delay; the next run end
requeues normally again. **Announce Kick** (off) sends `/pc I was kicked!` when the
server kicks you from an instance. Changing world clears a pending requeue. In a party only the party leader
requeues: when the party list names another player as leader, the requeue is skipped (an unknown leader still
requeues, as before).

</details>

<details>
<summary><b>Trail</b> — a fading line at your feet</summary>

<br>

Draws a line behind you while you move. **Trail Color** (with alpha), **Trail Range** (how many blocks of path stay
visible, default 8), **Trail Decay (ticks)** (how long a point lives and fades, default 40), **Trail Density** (points
per block, default 4), **Trail Width**, and **Show In First Person** (on). A teleport restarts the trail, and at most 512
points are kept.

</details>

<details>
<summary><b>Any Rename</b> — rename items and change their icon, tooltip and look on your client</summary>

<br>

Replaces how an item looks to you, like NEU's `/neu rename`, without touching the server. Off by default; enable it in
Visual. Open the editor with `/ga rename` (item in your main hand) or the brush in the top-right corner of the player
model area of the inventory: click the brush, then click the item. The editor has a live preview (hover the item at the top
right) and these fields:

- **Name**: `&` codes (`&6`, `&l` bold, `&o`, `&n`, `&m`, `&k`, `&r`) and `&#RRGGBB`; the **B I U S O** buttons force a style on the whole name. **Gradient**: hex stops like `FF0000,0000FF` or `rainbow`, applied to characters without a colour. An empty name with a gradient colours the item's own name.
- **Icon**: any item or resource-pack model id (`minecraft:diamond_sword`), `head:<player>`, or `texture:<base64>` for a custom head.
- **Lore**: your own lines separated by `|` (**Lore** button: Keep, Replace, Append), a replacement **rarity line** (the last line; the rarity background follows it), and **hide** terms that remove lore lines containing them.
- **Look**: enchant glint On/Off/Keep and a dye colour for leather armour and potions.
- **Scope**: the item's own uuid by default; switch to every item with the same SkyBlock id (the uuid wins). Items without a uuid use the SkyBlock-id rule.

Overrides are applied when the server sends the item, so there is no per-frame cost and the editor opens instantly. The real
item is kept aside so other modules still read it. `/ga rename reset|list|export|import <string>` removes, counts, copies or
imports an override (Copy and Paste in the editor do the same). Saved in `config/geileraddons/any-rename.json`. Not
included: animated name effects and a stack-count override.

</details>

<details>
<summary><b>Item Rarity Backgrounds</b> — color the slot behind SkyBlock items</summary>

<br>

Colors the slot behind each SkyBlock item by rarity in inventories, containers and the hotbar. The rarity is the
rarity word found in the item's lore (checked from the bottom line up); pets use their stored tier, one tier higher with
the tier boost item. Settings (off by default as a module): **Rarity Backgrounds**, **Legacy Rarity Colors** (plain chat
colors instead of the SkyBlock palette), **Background Style** (Square or Circular), **Background Opacity** (50% by
default), **Jacob Medal Backgrounds** (the contest medal bracket color) and **Attribute Item Backgrounds** (red behind
items that carry attributes). Per-item results are cached and cleared every five minutes.

</details>

<details>
<summary><b>Invincibility Timers — Show On Item</b></summary>

<br>

With **Show On Item** on, the Bonzo's Mask and Spirit Mask items show a half-transparent green fill over their slot while
that mask's cooldown runs. The fill covers the whole slot at the proc and shrinks to nothing as the cooldown ends; a ready
mask shows no box. It works in the inventory, containers and the hotbar, and uses the same timers as the HUD.

</details>

<details>
<summary><b>No Cursor Reset</b> — keep the cursor when menus chain</summary>

<br>

When a container opens right after another screen closed (as SkyBlock menus do), the cursor stays where it was instead of
jumping to the center. **Unhook Timeout** (default 150 ms, 0-1000) is how long after the last screen activity the cursor is
kept. Only container screens are affected.

</details>

<details>
<summary><b>Dungeon Mob ESP</b> — highlight starred mobs and minibosses</summary>

<br>

One module keeps independently switchable **Starred Mobs**, **Minibosses**, and **Fels** settings
groups; their group-header switches work without opening the settings page. The existing text-based
**Mob Highlight** remains unchanged. All groups share one **Depth Check** control, which starts off,
so highlights and the Miniboss tracer render through walls by default. The dungeon groups retain their
existing pre-boss stage gate. Fel highlights also stop when the current room is cleared. **Fels Only
Current Room** checks the confirmed room both when collecting and drawing Fels. A Fel is tracked as an
Enderman when it appears; if starred, its highlight starts with that first spawned body.

Starred detection reads ArmorStand name metadata after the client applies it and rechecks loaded labels
every ten ticks. A star must appear after the first visible name character. The classifier recognizes
Shadow Assassins, Fels, Skeleton Masters, Withermancers, Lords, Zombie Commanders, Super Archers,
Adventurers, Angry Archaeologists, King Midas, and a generic starred-mob fallback. It tries the body at
entity ID minus one, or minus three for Withermancers. If that body is unavailable, it accepts only one
unambiguous living non-teammate body below the label (measuring distance to the mob's full hitbox height
so tall mobs like Fels match cleanly) and caches that pairing. Once a mob is confirmed, its highlight
latches onto the mob body itself (`entityId` and `UUID`) until the mob dies or despawns: removing or
changing its ArmorStand nameplate no longer drops a living mob's highlight, and a mob that leaves
tracking range hides while unloaded and re-highlights immediately by UUID when it re-enters range.
Starred minibosses render once using Miniboss styling (falling back to Starred only if Minibosses are
off), and all mob boxes interpolate smoothly between ticks. It does not force-load chunks.

Miniboss detection uses exact player-profile names for Shadow Assassin, Lost Adventurer, Diamond Guy,
and King Midas, regardless of star state. It also recognizes a loaded player entity from the
`SILENT_DEATH` held-item ID or dyed-boots RGB `6029470`, independently of UUID version. That equipment
match excludes the local or verified party identities. Starred nameplates also classify Shadow Assassins, Adventurers,
Angry Archaeologists, and King Midas as miniboss targets. Shadow Assassin nameplate identity is
recognized even when its label has no star marker; star evidence is recorded separately. **Only Starred
Minibosses** filters ordinary minibosses, while Shadow Assassin identity remains eligible without a star.
The Shadow Assassin uses
a full 0.8×2-block box, and its miniboss tracer is on by default. Starred and Miniboss targets already
loaded by Minecraft have no additional mod-side distance cutoff, including remembered 2D boxes. The
existing range settings remain relevant to
Fel and optional appearance-capture scans, not packet-classified Starred or Miniboss targets. Each target
group's **Only Current Room** filter remains off by default (and includes the full confines of multi-cell
rooms, including internal cell borders and doorways bordering the room). The Starred and Miniboss groups keep their
style, outline/fill colors, and ring controls under **Appearance**; ring controls appear only when
**Ring** is selected.

While **Dungeon Mob ESP** is enabled, its session log is written automatically to
`logs/geileraddons/<session timestamp>/Dungeons/Dungeon_Mob_ESP.log`; no debug switch is needed. It
records bounded packet-classification, body association, profile match, room filter, and tracer
submission counts, an entity census, and world/HUD render status, coalesced at 20 ticks with a 100-tick
unchanged-state heartbeat. The census samples at most 8,192 rendered entities and stores at most 32
sanitized candidate rows; it omits raw entity/profile names, UUIDs, and coordinates. These records show
what the client matched and submitted, not whether Hypixel accepted an action or the renderer displayed
pixels. Attach a screenshot and the session log when reporting a missed target.

With **Highlight Stationary Fels** enabled, every resolved stationary Fel with a nearby **Fels** name
source gets an independent highlight; no starred-mob sighting is required. Choose its own **Fel Style**,
outline/fill colors, outline width, ring controls, and tracer color/width in the **Fels** group. The
marker follows the reference's nominal approximately 0.6-block waypoint bounds, rather than the Fel
body's full hitbox. A moving Fel (with **Highlight Starred Fels**) draws with the same **Fels** style, colors and
ring settings as stationary Fels.
Fel range follows **Starred Range**.
Current/max health labels (for example `16k/25k❤`) and supported dungeon level,
attribute, star, and private-use glyph prefixes are normalized before matching the exact miniboss/Fels
roster, including labels such as `Healthy Fels`.

Moving Fel detection still depends on a `Fels` name source being present and associable with its living
body. Stationary Fel markers are recognized independently by their exact player-head texture, but
that marker signal does not identify the moving body. Whether Hypixel exposes a moving Fel's name
before it moves remains unverified in-game. The automatic session log omits raw skull texture and
equipment data.

The separate opt-in **Capture Miniboss Appearances** setting records bounded appearance candidates
to the local Dungeon Mob ESP session log for later human review. While enabled during dungeon play,
it automatically captures a player-profile skin when an exact known miniboss profile name confirms
the entity, or when a recognized miniboss nameplate is uniquely correlated to that player body.
Ambiguous body associations, conflicting labels, unknown labels, yourself, and current party members
are skipped. This does not infer star status. No crosshair targeting or per-sample label entry is
needed. A record contains the label, profile name, entity ID, tick, capture source, a SHA-256
signature of a validated Minecraft skin texture identity, and a normalized skin model. The capture
file to review or send is
`logs/geileraddons/<session timestamp>/Dungeons/Dungeon_Mob_ESP.log`. Records omit profile UUIDs,
signed profile payloads, texture URLs, and image data; nothing is sent to a remote service. Duplicate
records are suppressed and capture stops at 64 unique records per client session. Capture
observations are never imported automatically. Human-reviewed player-type miniboss signatures can be added to
`config/geileraddons/miniboss-appearance-signatures.json`; its empty template is created on first
profile packet and is loaded on the next client start. Each entry must include the signature, skin
model (`classic`, `slim`, or `unknown`), and one exact built-in miniboss label (`Shadow Assassin`,
`Lost Adventurer`, `Diamond Guy`, `Angry Archaeologist`, `Frozen Adventurer`, or `King Midas`). Set
`reviewed: true` only after human verification; every row also needs source, source reference, license,
and evidence text. The loader accepts at most 128 entries and 64 KiB, rejects duplicate signature/model
pairs or malformed files, and ignores valid entries with `reviewed: false`. Exact recognized profile
names keep precedence over this file. Unmatched signatures stay unmatched, and skin matching never
classifies a moving Fel. Capture logs and the matcher catalog are separate files; a capture must be
reviewed and copied into the catalog by a person before it can change matching.

Example catalog entry (replace the example hash and evidence with a reviewed capture):

```json
{
  "schema": "geileraddons-miniboss-appearance-catalog",
  "version": 1,
  "profiles": [
    {
      "signature": "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
      "skinModel": "classic",
      "label": "Frozen Adventurer",
      "reviewed": true,
      "source": "GeilerAddons capture",
      "sourceReference": "local session log, reviewed entry 12",
      "license": "user-local",
      "evidence": "Visually confirmed as Frozen Adventurer in an F7 run"
    }
  ]
}
```

To enable automatic collection, enable **Dungeon Mob ESP**, then open its
**Automatic miniboss appearance capture** settings and turn on **Capture Miniboss Appearances**.
Samples are appended during dungeon play to
`logs/geileraddons/<session timestamp>/Dungeons/Dungeon_Mob_ESP.log`; send that file for review.
**Optional Manual Appearance Label** and **Capture Crosshair Player Profile** remain available as a
manual fallback for a player-type NPC. Neither method captures a moving Fel's Enderman body.
The capture format is not the matcher format and has no automatic promotion path. A person must
verify a captured identity, then create a reviewed catalog entry with explicit provenance; player
presentation profiles remain separate.

Remembered mobs remain highlighted at their updated position while the entity is alive and stays in
the detected connected room, even if its name match or room snapshot briefly drops. The footprint is
retained while the player remains inside it; a confirmed room exit, death/removal, room clear, or
expiry clears the target. When the
entity's anchor chunk unloads, its last bounds are retained for up to ten seconds.

</details>

<details>
<summary><b>Block ESP</b> — highlight registered block types</summary>

<br>

Create up to 32 entries, each selecting exactly one registered block. The entry's **Block: ...**
action shows the selected registry ID and opens a picker that filters both readable names and
technical IDs, so you do not have to remember unusual block names. Each entry has independent **Box**,
**Fill**, and **Outline** switches, depth check, label, tracer, island list, and
**Connect Touching Blocks** option. Connected blocks of the same type share one exposed voxel
shape, label, and tracer; face-adjacent blocks connect, while edge and corner contact does not.

New entries start with every island off. Scans are centered on you and use the full effective render
distance by default. Turn on **Use Custom Range** to give one entry its own radius (32 blocks by
default); it is still limited by render distance. There is no match-count cap. Scanning advances in
bounded, distance-ordered batches over loaded chunks only, skipping sections whose block palette
cannot contain the selected type—no chunks are loaded and no network requests are made. The last
complete highlight stays visible while a refresh runs, avoiding the clear-and-pop flicker of a full
rescan. **Manage Folders** organizes entries in its own nested tree.

</details>

<details>
<summary><b>Pest Highlighter</b> — highlights every Garden pest</summary>

<br>

Recognises Garden pests from the textured player heads Hypixel puts on their ArmorStands, so it
does not depend on a name tag or a hard-coded list of positions. It covers every known pest
texture, including the Earthworm and Firefly variants.

The module only runs in the Garden. Box, animated ring mode, tracer and the `Pest: <type>` name
can be switched independently. Ring mode supports several phase-shifted rings and the tracer
selects the camera-facing point on the nearest moving ring, so it remains attached while the
animation runs. The box has separate outline/fill colours, alpha and outline width; rings have
their own colour, alpha, width, radius, count and speed. Depth Check applies to all world markers,
while the projected name remains a normal HUD label. HP is intentionally not shown because the
head marker does not provide reliable health data.

</details>

<details>
<summary><b>Infested plot</b> — fixed 3D boxes around Garden plots</summary>

<br>

Draws fixed world-space 3D boxes for Garden plot status: confirmed infested, confirmed clear, or
unknown because evidence is missing or stale.

**Where the plot data comes from.** The plot status comes from the shared pest tracking that Pest Finder
also uses, saved per profile. Spawn messages name a plot by its *name*, so open **Configure Plots** (`/desk`) once
after renaming plots: the mod learns every plot's name there (and its pest count); until then a spawn on an unknown
name asks you to open the menu in chat. The **Pests** tab-list widget (`/widget` → Pests) marks listed plots infested
(count unknown until known) and clears the rest; the sidebar's Garden total and current-plot count correct the counts;
each pest kill takes one pest from the nearest infested plot; the "no pests" message clears all. When the counts do
not add up to the Garden total, plots with an unknown count get one pest each, or the only unknown plot gets the rest.

**Labels and borders.** Confirmed infested borders and their labels use a Garden-wide range that
covers every plot from anywhere in the Garden, including when the plot's chunks are beyond the
client's chunk render distance. A temporary extended projection prevents the normal far plane from
clipping distant 3D borders; it is restored immediately after those borders are drawn. An infested
label shows `Plot <id>` and adds the exact pest count when
known; unknown counts are omitted, and **Show Labels** controls whether labels appear. Confirmed-clear
and unknown borders remain optional through **Show Clear Plots** and **Show Unknown Plots**; unknown
borders stay dashed. **Depth Check**
remains available for world-space borders; labels are projected HUD text.

**The boxes stay put.** Each border is a world-space 3D box drawn between a fixed world height and a
chosen wall height, so it is a landmark you can navigate by — it does not ride your eye level while
you walk or jump. The floor is captured automatically once the player is standing on something in the
Garden; **Capture Current Y** sets it manually, and **Wall Height** controls the box height. Clear and
unknown boxes retain their bounded local render range.

Bounded diagnostics run automatically while **Infested plot** is enabled; see the [diagnostic guide](docs/debugging.md).

**Island detection has to be on.** Like every island-gated feature, this one needs the official
Hypixel Mod API, which is **Miscellaneous → General → Island Detection API**. The mod never guesses
your island from the scoreboard or the terrain, so if that switch is off the module says so in chat
rather than doing nothing in silence.

</details>

<details>
<summary><b>Macros</b> — build clear, randomized input workflows</summary>

<br>

Create a macro in the **Miscellaneous** category and open its workflow editor. The editor is titled
**Macro Editor** and groups nodes into **Actions**, **Control**, **Player Input**, **Inventory**,
**Display**, **Data**, **Reusable**, and **World**. The Inspector is a separate panel on the right of
the canvas. Scroll over the canvas to zoom around the pointer; the palette and Inspector keep their
own list scrolling (the block list scrolls under the search box and category chips). Drop a block on the palette to delete it; Ctrl+Z restores it. Long node text expands the node to show the full value, and the canvas can pan to
reach that width. Zoom ranges from 1% to 100%; saved values migrate proportionally from the former
range and clamp at 100%. Blocks look and connect like Scratch, with smooth antialiased edges at any GUI scale
and zoom: each block hugs its text, stacks flush
under the one above with a notch-and-bump joint, and shows values as pills (white for typed values,
darker with ▾ for choices) and conditions as hexagons; editing still happens in the Inspector. Event
hats have a domed top. Drag previews show a ghost block at the proposed drop location. If/Else, Repeat
and Switch are C-shaped blocks whose arm wraps their child blocks: If/Else has an **else** bar for its
optional second branch, Switch shows one `case` bar per case plus **otherwise**, Repeat shows a loop
arrow, and **repeat forever** has a flat bottom. Repeat selects count, forever, or until mode in one
node. Drop a block on the top half of a C-block's bottom bar to append it inside, on the lower half to
place it after the block. Select a branch (click its gap or bar) before adding steps there.
Comment blocks can snap into a stack, and detached square notes can still be placed anywhere without
joining the macro chain.

Actions include one **Send Message** node for chat and commands (a leading `/` runs a command),
captured keyboard/mouse/hotbar input in one **Press or Hold Key** node, **Scroll** for a menu or
hotbar, slot-id clicks, item-name clicks, Escape, **Title**, and **Sound**. Search the palette for
terms such as “mouse” or “hotbar” to find Scroll. A Title step displays centered text with a chosen
game font and size, text color, optional background, and independent fade-in/hold/fade-out times. It does not
pause the workflow, and a later Title step replaces the title already on screen. A Sound step
chooses a registered game sound and plays it at its default volume and pitch. Key nodes use a
capture button and readable key name rather than an ID. Click Item supports
comma-separated names as alternatives, exact or partial matching, search scope, match number, mouse
button, and shift-click. A Hold key samples a randomized duration between its minimum and maximum,
separate from the node's pre-delay. Shift, Control, Alt, and Super can be captured as the key itself.
Wait uses an independent randomized range. **Repeat** can run a body a set number of times or forever;
**Repeat Until** checks its stop condition before each iteration and runs its body while the
condition is false. For example, Repeat Until with an **Item → Missing** condition and a comma-
separated partial-name list can click any matching item until none remain, with a delay on the Click
Item node. Conditions can use item present/missing, exact/partial matching, screen, slot, chat, and
world state, variables, and Hypixel state, combined with AND, OR, and NOT. The **Inventory item
count** condition compares matching carried stacks, including armor and offhand; it does not count
items in open containers or sacks. Wait Until keeps waiting until its condition becomes true,
including while required client data is unavailable. Its chat checks scan the bounded history for a
matching line received after the wait began; numeric Switch cases treat `1` and `1.0` as equal.
Item conditions with **Player Inventory** scope also work when no menu is open.
**Call another macro** waits for that macro's **On Call** stack and can carry its own condition:
with one set, the call is skipped when the condition is false and the workflow continues with the
next block, so a gated call never has to be wrapped in an If/Else.

Each macro node category has its own editable color in **Macros → Macro Node Colors**. With
**Theme → Theme Macro + Inventory Colors** enabled, those category colors are tinted toward the
selected theme while staying distinct; turning it off restores the editable colors.

**Hypixel state conditions (unreleased).** These compare locally observed island, confirmed
Catacombs floor, party membership/size/leader/member, and Garden pest status or count for the current
or a selected plot. They use existing client snapshots and make no extra network request. Missing
or stale data stays unknown. If the complete condition cannot be resolved, the workflow stops with
an unavailable-data message instead of treating the value as false or zero.

**Player conditions and Set View (unreleased).** The **Player view, position or block** condition (If/Else,
Wait Until) checks where you look (**Yaw**, **Pitch**, equal within a tolerance in degrees, default 5; yaw goes
the short way round, so 179 and -179 are 2 degrees apart), your block coordinate (**X**, **Y**, **Z**), the block
you stand on (**Standing Block**) or the block at an `x y z` position (**Block At**). Block ids may leave out
`minecraft:` (`stone`, `Dirt`). A block in an unloaded chunk, a bad number or a bad position is unavailable and
stops the workflow instead of reading as air or zero. **Set view angle** (Input category) turns to a yaw and pitch
with the Rotation Engine at the speed set there and ends once aimed (within half a degree) or after its time limit.

**Chat event stacks.** Besides a hotkey and a world area, a macro can have a stack that fires from a
received chat line: give it the text to look for and it starts whenever a line contains it (or
matches the whole line, if you switch that off). Matching ignores Minecraft formatting codes and
case, so a rank or channel prefix in front of the message does not matter, and action-bar lines count
too. Each chat stack has a **minimum repeat delay** so a repeated line cannot restart it constantly,
and it will not react to its own message being echoed back by the server. Chat stacks do not run while
you are typing: **General → Chat Triggers In Text Screens** overrides that, and
**Macros → Replay Last Blocked Macro** starts whichever stack was most recently refused. A chat
stack can also be given a **replay hotkey** of its own, which starts it by hand at any time.

World Switch destinations are selected from a dropdown of named islands. Island names cannot be
typed manually. The run waits while the destination is unresolved, completes the switch when that
island is detected, and stops if a different known island loads. A macro without a World Switch node
keeps running through a lobby change (for example `/is`, Wait, `/warp canyon`); it waits up to 15 seconds for the island to be
reported. A macro can also be restricted to selected islands; that list decides whether the macro may start, and a run that
has already changed world is not stopped by it and can run in the world, containers, or any non-text
screen.
Each node has a labeled minimum and maximum pre-node delay in milliseconds; there is no hidden
macro-wide default delay.

Event stacks run independently: a macro's key, world-area, chat and `On Call` stacks each have their
own run state, concurrent runs are supported, and re-entry is prevented per stack rather than per
macro. Starting another stack does not replace one already running; pressing a stack's own hotkey
while it runs is ignored. Duplicate hotkeys are rejected with a client-side warning. Use the
**Stop Run** node or the editor's **Stop Run** control to cancel an active run and release its held
input; disabling a macro also stops its active runs. A missing slot or item is retried for five
seconds, while Wait Until and World Switch can wait indefinitely. Click **Set hotkey** and release a
key to save it; **Escape** clears it, and the editor shows a visible listening banner while capturing.
The **Help** button gives step-by-step recipes for loop behavior, condition composition, modifier-key
capture, randomized holds, and the dropdown-only island rule. The `/ga` command is registered locally,
so Brigadier can suggest the command and its `dstats` subcommand while typing. Per-launch diagnostics
are available under `logs/geileraddons/`;
macro runtime and editor diagnostics are automatic while Macros are enabled or the editor is open.
See [Debugging and diagnostics](docs/debugging.md) for their contents and other diagnostic switches.
Log sessions are retained rather than deleted automatically.

In macro text fields, use **Ctrl+A** to select all, **Ctrl+C**/**Ctrl+X** to copy or cut a selection,
and **Ctrl+V** or **Shift+Insert** to paste. You can also drag to select text and use the same
shortcuts in searchable picker fields.

The **Enable Macro System** toggle is the master switch for all macro hotkeys and running
workflows; each macro also has its own **Macro Enabled** toggle. **Share Macros** opens a list of every
macro with only its name and a switch; switch on the ones to share and press **Copy** at the top to put them on
the clipboard as a portable package (with the macros and functions they call). **Paste Macros** appends
packages as new macros without overwriting existing ones. The current source writes the unreleased
transfer format v8, which preserves unconnected editor blocks; v1–v7 packages remain importable,
with fields they do not contain using their defaults. **Manage Folders** provides a separate nested
macro tree.
Folder names may repeat because UI state is keyed by stable folder ID; deleting a non-empty folder
promotes its entries and child folders to its parent instead of deleting them.

</details>

<details>
<summary><b>Inventory Buttons</b> — run macros or send text from the player inventory</summary>

<br>

Open **Visual → Inventory Buttons → Edit Layout** while in a world. The faint 18×18 grid follows
the vanilla inventory slot lattice and only exposes fully visible cells outside the inventory and
any open recipe book. Click an empty cell to choose an existing macro or create one; after editing a
new macro, its button returns to that original cell. Select a button to edit its appearance, custom
hover tooltip, and macro. Drag it or use **Move** and click a destination; **Delete** or
Delete/Backspace removes it. Saved placements are not silently rearranged if a GUI size changes:
invalid cells are marked in red, and **Reflow** explicitly moves them to the nearest free exterior
cells while reporting any that could not fit.

Buttons can use a registered item/block icon, short text, or a PNG selected from
`.minecraft/config/geileraddons/inventory-button-icons/`. The editor shows a live icon preview and
the hover tooltip; at runtime the tooltip also shows the macro name and any eligibility reason.
Choose **Text action** when a button should not start a macro. Enter `/gfs ender_pearl 16` to send
that command, or enter text without `/` to send an ordinary chat message. Text actions save with the
button placement and remain independent from the macro catalog.
Only the standard player inventory is supported. When not editing, an unassigned placement is
hidden. If its macro is deleted, the placement remains so it can be rebound.

Buttons store the macro's stable numeric ID and use the macro's enable switch, trigger context,
island filter, and the Macro System master switch. Ineligible buttons stay visible but disabled,
show the reason on hover, and consume clicks so an inventory slot underneath cannot be activated.
Their layout is local and is not included in shared macro packages.

</details>

<details>
<summary><b>Profit Trackers</b> — one panel style for every activity</summary>

<br>

**Unreleased, not verified in game.** Each activity has its own module (off by default) with its own panel, listed
under its own category in Move HUDs:
**Hunting Profit Tracker**, **Slayer Profit Tracker**, **Foraging Profit Tracker** (was Tree Tracker and Foraging
Powder), **Farming Profit Tracker** (was Pest Tracker), **Fishing**, **Mining**, **Diana**, **Ghost**, **Dragon** and
**Experiment Profit Tracker**.

**The panel** has no background: a large header naming what you are doing (the tree, the slayer, water or lava
fishing, your `/ga hunting` group), then your drops sorted by value as amount, name in its rarity color and coins, the
top **Item Rows** with the rest summed as "+N others", then profit (and per hour), costs, the activity's own counts and
the time. It appears when something is counted and hides **Hide After Idle** later; time stops after **Pause After**.

**With chat or an inventory open** the panel is clickable: underlined **Price** (Insta Sell, Sell Offer, NPC) and
**View** (Session, Total) texts, **Pause** and **Reset session** (click twice) appear below the footer, a click on a
row hides it from the profit, Ctrl+click removes it, and the mouse wheel scrolls the list.

**What counts.** Depending on the tracker: items arriving in your inventory while no menu is open, items reported by
the sacks (turn on Hypixel's sack notifications), shard chat lines, coins that reach your purse, and the activity's
own loot messages and menus. Moving armor, taking items out of sacks and the first seconds in a new world are not
counted. Bazaar values are after tax; other items use the lowest BIN.

| Tracker | Counts | Extra lines |
| --- | --- | --- |
| Hunting | shards from every shard line, loot share, floor drops and boss shards; **Shards**: only those in `/ga hunting` (default) or all; **Island Filter** off, only selected or ignore selected | mobs, shards |
| Slayer | drops of the current slayer, its other rare drop lines and kill coins while the sidebar shows the quest and you are in its area (or on its island when the area is not recognised); quest cost. The panel shows only for 30 s after a gain or boss and hides on a new island | bosses, profit per boss |
| Foraging | tree gift loot, bonus gift loot, logs from the sacks and Stretching Sticks picked up, per tree | gift currencies, trees per hour, Forest and Desert Whispers |
| Farming | crops and rare crops while farming, pest drops, pest shards and coins, spray cost; **Separate Pests** splits the lists | blocks, pest kills, sprays, pest cooldown, last spawn, spray, infested plots |
| Fishing | listed drops and fished coins while you are fishing (cast within 2 minutes and 10 blocks, or your sea creature nearby); trophy fish count as the Magma Fish they fillet into | catches |
| Mining | mining sack gains; corpses (keys), excavations (scrap, Fossil Dust), Crystal Nucleus runs (**Run Cost**: Robot Parts or Precursor Apparatus, run books, Bal pet and shard) and powder chests | those counts, hard stone compacted, powder |
| Diana | ritual drops while a spade is in your hotbar on the Hub, dug-out coins | burrows |
| Ghost | rare drop lines, gem sacks, Veil shards, 200-15,000 coin kills and bags of cash in The Mist | kills (from the Bestiary tab widget; without a Ghost line there, estimated from Scavenger coins), since Sorrow, max kill combo, average Magic Find |
| Dragon | one list per dragon: the loot on the ground after your fight, fragments and pearls from your weight, essence, minus your Summoning Eyes; **Count Leeched Dragons** counts fights without an eye | dragons |
| Experiment | the rewards on a finished experiment's menu (not when declined), XP bottles gained, minus bottles bought or used at the table | experiments (Superpairs), Enchanting Exp, bits spent |

Slayer, Fishing, Diana, Ghost and Dragon count only items on a public drop list that the mod downloads once and
caches; until it has loaded the panel says so. Sea creature lines, trophy fillets and Diana spades come from the same
source. Totals are saved in `config/geileraddons/profit-<tracker>.json`; old
Hunting, Slayer and Tree totals are imported once and their files are left as they were. `/ga profit <tracker> reset`
clears a session, `... reset total` the all-time total; `/ga huntprofit` and `/ga slayerprofit` still work.

</details>

<details>
<summary><b>Tree Broken Notifier</b> — a title when a tree comes down</summary>

<br>

Flashes a title across the screen when you fell a tree or one gives you a gift — so you can keep your eyes on the trees instead of on chat.

**Two separate titles.** Gifts get one, **TIMBER!** and **PETALFALL!** get another, each with its own wording, sound and pitch, so you can tell them apart without reading. They really are separate events — a felling can happen without a gift and can fire more than once for one tree — and each has its own switch if you only want one of them. A gift block that names its tree on several lines still only shows one title.

Alerts appear in Minecraft's fixed subtitle position, alongside standard titles. Duration and volume are shared; text size is controlled by Minecraft. Write `{tree}` anywhere in either message and it becomes Helix, Fig or Mangrove.

**Hide the chat spam.** Each side can suppress its own message: the whole gift block — bars, header, rewards line and all — or the TIMBER!/PETALFALL! line. Hidden gifts are still counted; hiding only affects what you see. Off by default.

</details>

<details>
<summary><b>Foraging Highlights</b> — Sea Lumies, Ruby Veilshrooms and Honeyhives</summary>

<br>

Boxes the things worth picking up on the Foraging islands, through walls, so you can find them in foliage.

**Sea Lumies** (Moonglade Marsh) are sea pickles, and a lone pickle is rarely worth the walk, so **Minimum Pickles** (default 3) only boxes the clusters. **Ruby Veilshrooms** (Torrhus Canyon) are boxed wherever they grow. **Honeyhives** (Torrhus Canyon) are boxed once they are full of honey; the hives that hang under a birch fence belong to protected trees and are left out. Full Honeyhives also get a waypoint: a label with the distance above each one.

Each target has its own switch and colour. The scan covers the chunks around you (up to eight) once a second and boxes the nearest 256 of each kind, and each target only works on its own island.

</details>

<details>
<summary><b>Temple Puzzles</b> — Forest Temple and Desert Temple</summary>

<br>

Solves the two temple puzzles on the Foraging islands. Each has its own switch.

**Forest Temple** (Moonglade Marsh): the floor terracotta has to match the wall. A number above each floor block says how many clicks it needs: **+2** is two right clicks, **-1** is one left click, and a block that is already right shows nothing.

**Desert Temple** (Torrhus Canyon): numbers the coloured buttons in the order to press them (the colour with the fewest glass blocks on the floor first), and draws an arrow from each statue to where it goes. The glass floor is read every five seconds, and the numbers go away once the door is open.

Both only draw while you are near their temple.

</details>

<details>
<summary><b>HotF Tree Helper</b> — the Heart of the Forest menu</summary>

<br>

The Forest counterpart of the HotM Tree Helper, for the Heart of the Forest menu. Everything has its own switch.

**Slots:** **Level On Slot** writes each perk's level on its slot (gold once it is maxed), **Highlight Perks** colours the slot behind it (green enabled, red disabled, gray locked) and **Tokens On Heart** shows your tokens on the heart.

**Tooltip:** hover a perk to see **Whispers Spent** (and the share of the total), **Whispers To Max**, **Whispers For Next Levels** (default 10, cut down to the levels the perk can still take) and **Whispers You Have**. They sit under the perk's cost line and use the currency that line names, **Forest Whispers** or **Desert Whispers**, so a Desert perk shows Desert numbers. Abilities and other perks with no whisper cost add nothing. Both amounts you hold are read from the heart item, so they are only known while the menu is open.

</details>

<details>
<summary><b>Tuner Solver</b> — the Tune Frequency menu</summary>

<br>

Puts the number of clicks on the colour, speed and pitch buttons of the Tune Frequency menu: **+3** is three right clicks, **-2** is two left clicks, and the number counts down as you click.

The target colour is the pane in the top row. The target speed is measured from how quickly that pane moves, in server ticks. The wait before the first move is ignored, so the speed button shows a number from the pane's second move. The target pitch is heard from the bass notes the menu plays; five notes at the current pitch mean it is already right.

</details>

<details>
<summary><b>Sweep Overlay</b> — see which logs the next swing cuts</summary>

<br>

Boxes the logs your next axe swing will cut. The count comes from your **Sweep** stat, which the mod reads from the tab list (if the overlay stays empty, make sure Sweep shows in your tab list with `/tablist`), and from the kind of tree: Fig, Mangrove and Helix each need different amounts of Sweep, and Hub and Park trees cut one log plus one per Sweep point, up to 36. Helix trees are cut one colour at a time, and the overlay follows that.

**Thrown Axe Overlay** does the same for the throwable axes: it follows the axe's arc up to 50 blocks, boxes the tree it will land in, and shows half as many logs in a dimmer colour. Works on the Foraging islands, the Hub and your Private Island. **Depth Check** (on by default) hides boxes behind terrain; the default colour is faint (alpha 24) and the box list is rebuilt every ten ticks.

</details>

<details>
<summary><b>Contest Timer</b> — a countdown to the next SkyBlock day</summary>

<br>

An always-visible, movable HUD element counting down to the next SkyBlock day, which starts every 20 real minutes. Useful for timing Safari critter tickets. Drag it with **Move Elements** in the menu. **Display** switches between the next-day countdown and Agatha's Contest, read from the tab list's Agatha's Contest widget (the day clock shows while that widget is absent). The day clock follows the SkyBlock epoch of the Hypixel wiki; the wiki gives no contest start time, so the contest text is whatever Hypixel's own widget says.

</details>

<details>
<summary><b>Theme</b> — one look for the whole mod</summary>

<br>

Everything the mod draws — the menu, the tracker panel, the notifier — reads from a single theme, so there's one place to change how it all looks.

Five colours define it: background, border, accent, text and muted text. Every hover tint, card fill and slider is worked out from those, so you can't end up with half of the GUI on the old scheme. Text sitting on the accent flips between black and white on its own, so a pale accent doesn't leave unreadable labels.

**Colours → Icon color** is a saved RGB tint for monochrome icons. It starts at the Theme Text color;
selecting a preset updates it to that preset's Text color, and you can edit it afterward. The Modern
menu no longer shows module icons on its cards; the toolbar buttons keep their own artwork.

**Click GUI → Style** picks the menu layout. **Modern** is the flat sidebar with module cards (see below). **Classic** shows one column per category with its modules listed below
(blue = on), a search field at the bottom centre with the GitHub, General settings, Theme settings and Move HUD elements buttons beside it, and a button
to switch between the Modules and Macros workspaces. In Classic, left-click toggles a module; right-click (or left-click on a module without a switch) opens its
settings in the Modern layout, and Esc or Back returns to the columns. Scroll over a column to scroll it; typing searches. Open Theme settings from the Classic
toolbar to change the style back.

**Text fields** behave the same everywhere: the Click GUI (search, text, number and hex fields), the Classic search, the
macro editor fields and picker search, the folder name dialog, the Item List search, the Storage Overlay search, and every
vanilla text box (chat, anvil rename, and this mod's picker screens). Click places the caret, drag selects, double-click selects
a word and triple-click selects everything (in the Item List search, double-click still switches slot search). Keys:
`Ctrl+A` select all, `Ctrl+C` / `Ctrl+X` / `Ctrl+V` copy, cut, paste (`Ctrl+Insert`, `Shift+Delete`, `Shift+Insert` also work in the
custom fields), `Ctrl+Z` undo, `Ctrl+Y` or `Ctrl+Shift+Z` redo, `Ctrl+Left` / `Ctrl+Right` jump a word, `Ctrl+Backspace` /
`Ctrl+Delete` delete a word, `Shift` with the arrows, `Home` or `End` extends the selection. Typing in a row is one undo step.
Pasted line breaks become spaces. Undo history lasts while the field keeps its text; setting the text from outside starts a new history.

**Click GUI → Lock GUI Scale** (on by default) draws the Modern menu as it looks at Minecraft GUI scale 2 at every GUI
scale, so its text stays sharp and its layout stays the same; windows smaller than 1280×720 use a scale-1 layout instead.
Turn it off to let the menu follow the Minecraft GUI scale.

Ten presets to start from: **Onyx** (near-black with hidden divider lines, and the default), **Tracker**, **Amethyst**, **Midnight**, **Forest**, **Aurora**, **Ember**, **Orchid**, **Ice Glass**, and **Rose Glass**. Every preset uses a near-solid background and faint lines to suit the flat menu; the two Glass presets stay see-through.

In-world colours — waypoint states, solver directions, device highlights — stay separate. Those are signals, not decoration, and a theme has no business repainting them.

</details>

<details>
<summary>Using the click GUI</summary>

<br>

- Modules are flat cards without outlines or icons: the name, up to two lines of description, and on the right a heart, an on/off **switch** and a small key box. Click the card to open its settings; the switch and key box keep their own actions. The switch is a filled pill whose white knob stretches as it slides (Theme → Motion sets the animation; None makes it jump). The key box shows the bound key, a dash when nothing is bound, and "…" while it listens for a key.
- The left rail shows only the main categories. Inside a category, module subcategories appear as titled sections with a divider above their cards: **Dungeons** has **F7**, **M7**, **Highlight**, **Room / Map**, and **General** (the Classic menu shows it as two columns, **Dungeons** and **F7**, the F7 column holding the F7 and M7 modules, Auto Terms, Terminal Times and Blessing Display); **Combat** (unreleased) holds the general combat modules in **Mobs** (Damage Indicator, Mob Highlight, Rare Mob Highlighter, Cocoon Alert, Lootshare Range), **Weapons & Damage** (Auto Clicker, Trigger Bot, Ragnarock, Gyro Wand, Legion Display, Quiver Display, Compact Damage, Hide Damage Splash), **Crimson Isle** (Ashfang Helper, Matriarch Helper) and **Profit Trackers** (Ghost, Dragon) (Slayer, Dungeons and Kuudra keep their own); **Hunting** has **Critter Safari** and **General**, with **Tiki Helper** under General; **Visual** separates **Player & Camera**, **Highlights & Effects**, and **Interface**; **Miscellaneous** separates **Chat & Party**, **Utilities**, **Inventory**, **Player**, **World**, **Display**, **Crimson Isle**, and **Fix**.
- Smooth heart icons on categories and module cards mark favorites. Favorite categories and modules
  sort to the top, with multiple modules ordered alphabetically. The **Favorites** entry at the top of the rail (and
  its column in the Classic menu) lists every hearted module from all categories; a search inside it only finds
  favorites. The Favorites entry itself cannot be hearted. The fixed GitHub, General, Theme, and
  Move HUD Elements toolbar buttons are not favoritable; their icons stay centered in their buttons.
- The heart and enable switch have separate non-overlapping click targets, and the heart, switch, and key box align on one control column. All menu text uses whole or half scales so it stays sharp at GUI scale 2.
- Settings are grouped into sections you can fold shut. It remembers which ones you closed.
- Colours open a proper picker: drag the square for shade, the strip under it for hue, the one below that for transparency, or type a hex code straight in.
- Small numeric ranges (maximum 50 or below) are draggable sliders with a live readout. Larger
  ranges use a direct text input so values such as delays and scan intervals can be entered
  precisely; press Enter to apply them.
- In **Dev**, **Debug** controls diagnostic logs and **Slot IDs** independently adds the runtime
	container slot index to each slot as a small badge with configurable label text color.
- **Move HUD elements**, the last toolbar button, opens a screen where you choose **All** or a populated module category from the compact selector at the bottom center. Its options open above the selector and scroll when the screen is short. Drag panels to move them and scroll over a panel to resize it; positions are kept as a share of the screen, so they survive resolution and GUI-scale changes. Previews use each HUD element's own styling and current data when available, with a representative sample otherwise. The editor adds no filled card behind them, though a HUD element's configured background still appears. Elements of disabled modules are hidden, and right-clicking a panel opens its module page. Moving the Slot IDs sample preview does not move the actual per-slot badges. Title alerts use Minecraft's fixed subtitle position and are not movable.
- The panel scales to your screen and reopens wherever you left it.

Folded sections and macro/function list states are remembered while the game is open, then start
collapsed after a restart. The compact category rail, module grid, and settings list each scroll inside
their own clipped area; the wheel scrolls the area under the pointer. The compact rail contains the nine
top-level categories. Subcategory headings and their module cards scroll together inside the main grid.
Module cards use four columns on wide windows (three, then two on narrower ones). A row of subcategory chips
(**All** plus that category's subcategories) sits above the grid and shows only the chosen subcategory; the choice
is remembered until the game closes, and searching always looks across every subcategory.
Category, per-category grid, and settings-list positions persist.

The top bar shows the mod version on the left, a search bar without icon or placeholder that starts at the card
grid's left edge, and seven toolbar buttons that end at the grid's right edge: **Macros** (a lightning bolt; it
switches workspaces), GitHub, **Discord** (the Discord logo in Discord blue; opens Discord Chat like `/ga discord`, or its
settings page while Discord Chat is off), General settings, Theme, Cosmetics (a top hat) and Move HUD elements, each with a
short tooltip. The
panel has no outline, shadow or screen dimming; one line runs under the top bar on the module side and one beside
the category list. **Miscellaneous** is shown as **Misc**. The General Settings and Theme modules have no module
cards; their toolbar buttons keep opening their settings. Scrollbars are thin and only show while you scroll.
A module's settings page keeps the category rail; its header is a flat "‹ Module name" row that goes back (Escape
does too). Fields have no outlines until focused, switches use the same liquid pill as the cards, and section
headers are flat. **General → Show Availability Notices** hides
inactive-reason text from cards and tooltips without hiding module names or descriptions.

Macros, Mob Highlight, and Block ESP each have an independent nested folder tree. New and legacy
entries belong to the root until moved. Deleting a populated folder promotes its entries and child
folders to its parent; folder names can repeat because UI state uses stable IDs. Inventory Buttons
are a spatial layout, not a multi-entry folder list.

</details>

<details>
<summary><b>Garden and Slayer trackers</b> — cooldowns, rates, timers, and alerts</summary>

<br>

**Unreleased.** Fresh configs leave Crop Fever Timer off; saved enable choices are preserved.
It starts a 60-second countdown from the observed Crop Fever message and clears it on the cure message.
Its settings preview uses the same scale, text color, background, and opacity as the live HUD. The
pest timer, spawn alerts, spray row and infested-plot warp moved out of **Farming Profit Tracker** into **Pest Timer**,
**Pest Spawn**, **Spray** and **Pest Finder** (its Teleport Hotkey replaces the old G warp key, which is gone). The tracker
keeps pest kills per hour and **Show Pest Fortune Timer**, a `Pest Fortune:` row after a Pesthunter hand-in (see Mod-ideas
batch 6; **Finnegan Perk** now sits in that group). Its held-item filter defaults to farming tools only. The
`PEST_SPAWNED` macro event follows each parsed spawn message. `PEST_COOLDOWN_READY` fires once after
the widget shows COUNTDOWN then READY.

Boss and miniboss alerts live in the separate **Slayer Alerts** module. The Garden and Slayer paths depend on live
widget, chat, scoreboard, entity, and island observations; they have not been verified in-game.

Five separate Slayer modules (all default off, none verified in-game) read the same nearby boss labels. They
stay off in dungeons, Kuudra, and outside SkyBlock. A boss is yours only when a nearby "Spawned by" label holds
your name, or, with no owner label in range, when it is the lone boss while your sidebar says "Slay the boss!";
other players' bosses never trigger a module's alerts, timers or tracers.

- **Slayer Alerts** alerts (chat, title, sound) when your boss spawns, with filters per boss type and editable text
  (`{boss}`, `{miniboss}`), and when a miniboss appears within 24 blocks while your quest is active. The miniboss
  alert shows only the miniboss name and skips ones already standing there when the quest became active. Each
  miniboss alerts once: it is remembered by its name tag and its mob until it has been gone for 10 seconds (unreleased).
  The miniboss alert sends no chat line, since Hypixel already posts one; **Chat Alert (Boss Only)** covers the boss.
- Boss name tags are paired with their mob once and kept on that mob, so the boss highlight, the Blaze attunement
  boxes and Damage Indicator no longer jump to a nearby mob of the same type (unreleased).
- **Slayer Boss Highlight** boxes your boss and minibosses (highlights follow the entity smoothly between ticks),
  with fill/outline colors and a range of 8 to 64 blocks. Other players' bosses are off by default. **Hide Sven Pup
  Name Tags** is off by default.
- **Enderman Slayer** shows a title and sound when a Yang Glyph is thrown, boxes the beacon while your boss holds
  it and while it flies (with a "Beacon" label), boxes the landed beacon with a five-second countdown, draws a tracer
  from your crosshair to flying and landed beacons, boxes Nukekubi skulls, and counts down the laser phase
  over the boss (client ticks, with a short grace if the boss label drops out of a scan).
- **Blaze Slayer** boxes the Inferno Demonlord's demons in the color of their shield attunement (Ashen black,
  Spirit white, Crystal blue, Auric yellow, Immune red), boxes each fire pillar near your fight in purple with a
  tracer, and shows the fire pillar label as a title for its last five seconds. While Slayer Boss Highlight boxes the boss, that box takes the attunement color; with it off, Blaze Slayer
  boxes the boss itself. **Hide Fight Visuals** (off by default) hides fire, smoke and lava particles within 20 blocks
  of your Inferno Demonlord and the burning flames on the boss and its demons, only while your fight is on.
- **Wolf Slayer** (Sven Packmaster Tier V, off by default) finds the Alpha Chief the boss possesses and marks it the moment it is known, with no damage needed. The possessed chief is the one the invisible boss body sits on; it gets a box, a "HIT <name>" world label, a tracer (on by default) and a title and sound. Hide Other Chiefs (off by default) stops drawing the three wrong chiefs and their name stands as soon as the pick exists (checked every frame while the boss is invisible), and every chief while the boss itself can be hit; it only stops the drawing, so their hitboxes stay and can still be hit or block a hit, and the don't-hit marks are skipped for hidden chiefs. Nothing is marked or alerted while the hidden selection runs or after the possession ends: the early flight guess only works in the window right after the chiefs reappear. While the boss is hittable (Vulnerable, or the last phase) the tracer and box go to the boss only. The other chiefs are marked "DON'T HIT" (hitting one triggers Spectrerush). In the first cycle of a fight the boss visibly flies at its target first, so the flight heading gives an early "incoming" mark. A soul particle on a chief and the chief's running speed are fallbacks. Over the boss it shows Vulnerable seconds, Protected percent and Bloodfrenzy stacks from the timer stand, with an optional alert at a stack count of your choice. Colours, tracer, sound and wall-hiding are settings. Not yet verified in a live fight.
- **Wolf Slayer Recorder** (research tool, off by default) records your Sven Packmaster fight for study: while a Sven quest is active it writes, every 5 ticks, every entity within 10 blocks of you (type, name, position, motion, health, flags, the entity data the server sent, worn items, riders), plus the sidebar, chat, action bar and your boss's entity id. **Record Any Slayer** records other slayer quests too. Files are local JSON lines in `config/geileraddons/slayer-recordings/<date>-wolf.N.jsonl` (the newest 6 fights, at most 40 MB each); nothing is sent anywhere. Zip the file after a fight to share it.
- **Vampire Slayer** warns on Twinclaws ice (with a delay setting), the Steak Stake marker, and when a Blood Ichor or
  Killer Spring appears, and draws boxes and crosshair tracers to those (and optionally the boss).
- **Slayer HUD** shows your own boss as a vanilla boss bar in the top-center stack (client side only; hidden when No
  Render hides the boss bar): **Boss Bar** (green, yellow below half, red below a quarter) titled `33M / 50M · 66%`, with
  notches where the boss's health-triggered phases begin. The maximum is the boss tier's real health, found from the first
  health read of the fight, and falls back to the highest health seen when the tier is unknown. **Phase List** (a movable
  element under the bar) lists the phases that trigger on health, each passed (`x`), next with the health left to it
  (`>`) or later (`-`): Voidgloom shields, Yang Glyphs, Nukekubi heads (70M on tier IV) and Radiation, Demonlord Demonsplit,
  Fire Pillars and DDR Apocalypse, Bloodfiend Mania and the Steak Stake window, Broodfather Web of Lies, Sven pups and
  Atoned Horror's double TNT. **Text Lines** shows the fight time, and **Kill Time Message** is a chat line with the
  spawn and kill time when the sidebar says "Boss slain!". Spawn time is shown only when the quest was seen before the
  boss. **Phase Timer** (on by default)
  lists the time in each phase under the fight time and in the kill-time line: Blaze Slayer shield attunements (Ashen, Spirit,
  Crystal, Auric, Immune) and Bloodfiend Normal, Twinclaws and Stake. Other slayers show none, since no phase signal is verified.

</details>

<details>
<summary><b>Slot Locking</b> — lock hovered slots and bind inventory slots to the hotbar</summary>

<br>

**Unreleased.** Hover a player inventory slot and press the configured **Lock Key** to toggle its
lock. A locked slot cannot be moved, swapped, or dropped. In a started dungeon run (from Mort's map message until you
leave) the drop key is not blocked for locked or bound slots, because it triggers your class abilities there. To bind a slot, hover an inventory slot,
hold the configured **Bind Key** (G by default), move to a hotbar slot, then release. The editor draws
the link between the two slots. Shift-clicking either linked slot swaps it using that hotbar slot's
number key; locked endpoints remain protected. Link colors, line style, slot protection, and saved
profiles are configurable. Binding is off inside the Storage Overlay: shift-click moves items into the storage as usual,
bound slots are not protected there and the key does not bind or clear bindings (tapping it still locks a slot).

</details>

<details>
<summary><b>Freecam, Fullbright, Auto Sprint, Block Overlay, Scrollable Tooltip</b> — view and quality-of-life modules</summary>

<br>

**Unreleased.** All are off by default and client-side only.

- **Freecam** (Visual → Player & Camera): detaches the camera. While on, W/A/S/D, Space, Shift and the mouse fly the
  camera at the **Speed** setting; your player gets no movement or look input and stands still. The camera entity stays your
  player, so attacks, item use and the block you target keep using the player's own position and aim, and nothing is sent to
  the server. Bind a key to the module to toggle it.
- **Fullbright** (Visual): every light level renders fully lit.
- **No Fog** is now part of **No Render** (Fog group, see below). If No Fog was on, its toggles and its on state carry over once.
- **Auto Sprint** (Miscellaneous → Utilities): holds sprint while no screen is open. Vanilla still stops sprinting when you are hungry, blind or sneaking.
- **Block Overlay** (Visual): replaces the vanilla block outline with a configurable outline and fill, with Devonian's settings:
  Highlight Entity, Block Outline Color, Block Fill Color, Outline Line Width, Outline Wire Phase, Outline Fill Phase and
  Dynamic Phase (through walls only in first person). Defaults are the saved Devonian values: outline `#14FEEA`, no fill, width 3, outline through walls.
- **Scrollable Tooltip** (Miscellaneous → Utilities): over an inventory item, the mouse wheel scrolls its tooltip up and down,
  Shift+wheel sideways, Ctrl+wheel scales it and Alt shortens the step. Settings: Allow Horizontal/Vertical/Scaling,
  Tooltip Lock In Place, Tooltip Ignore Scale, Tooltip Reset (on a new slot), Tooltip Start At Top and a Reset button.
  Scale and offset are not saved between sessions.
- **Storage Overlay** (Miscellaneous → Inventory): Skyblocker's storage overlay. Opening `/storage`, `/echest N` or `/backpack N`
- **Container Value** (Miscellaneous → Inventory, off by default): one movable HUD panel with the worth of the open container and its five most valuable items. Bazaar items count at their Bazaar sell price, other items at the estimated value including upgrades; your own inventory is not counted. Switches pick the containers: **Chests**, **Ender Chest**, **Backpacks**, **Dungeon Chests** and **Other Menus** (off by default). Auction House and Bazaar menus are never counted. Items without a SkyBlock id add nothing. Each item row shows the item's icon as the game draws it (skull skin, glint) and its name with its real colors and stars.
- **Click GUI Inventories** (Theme → Surfaces, off by default): chest menus and your inventory are drawn with the Click GUI panel and slots instead of the vanilla texture. Slots and clicks stay where they were; furnaces, anvils and other menus stay vanilla. **Hide Offhand Slot** and **Hide Crafting Grid** (off by default, only while the theme draws your inventory) remove the offhand slot, or the 2x2 grid with its output slot, arrow and "Crafting" label; hidden slots take no clicks.
  shows every Ender Chest and Backpack page you have opened on one scrollable screen, with your inventory below it. Click a page to
  open it (this sends `/echest N` or `/backpack N`), click the open page's slots as usual (Shift-click moves items), and type in the
  search box to hide pages with no item whose name or lore matches and dim the other slots. **Home** opens the vanilla Storage menu
  (upgrades, skins) and **Hide** shows the vanilla screen for the current page. A page appears once you have opened it; the
  `/storage` menu adds empty placeholders for the pages it lists. The cache is saved per account (`config/geileraddons/storage-overlay/`) live, about once a second while a page you opened changes (an item that cannot be saved in full is kept as a plain copy of the same item and count instead of blocking the save).
  Open pages are read on every tick, also while the vanilla screen is showing (Hide, Home), and each item is stored as read at that moment; a page you just opened shows its saved copy until the server sends the contents. The cache is read in the background after you join (not when you first open the screen, which used to freeze the game for about half a second), so pages you have opened before show after a restart. Placing
  or removing a backpack shows the vanilla menu once. The vanilla hotbar, health and XP bar are hidden while the overlay is up, since it shows your hotbar itself. Item Rarity Backgrounds also draw on the overlay's slots, and the vanilla chest background (with your own inventory) is hidden behind it. Picking up and placing items with your own inventory works normally; clicks outside the panels, and the drop, swap-hands and hotbar-number keys, do nothing while the overlay is up (the search box still takes typing). Settings: Style (Click GUI or Minecraft), Pages Per Row, Remember Search.

- **Borderless Fullscreen** (Miscellaneous → Utilities): while on, the game window loses its border and covers the monitor it is on; turning it off restores the border, size and position. It waits while Minecraft's own fullscreen (F11) is on and applies once F11 is off, puts the borderless state back if F11 was used, and maximizes the window again on restore if it was maximized.
- **Click GUI search**: the module search text is kept for two minutes after you close the Click GUI, then cleared.
- **Item List filter buttons** (star, sword, diamond ...): the tooltip now says what each filter keeps.
- **Zoom** (Visual > Player & Camera): hold the module keybind (C by default; rebind it with the key box on the module's card) and the field of view narrows. The module switch only says whether zooming is available; a press never toggles it. An old "Zoom Key" carries over.
  Scrolling while zoomed changes the distance (the hotbar does not change). Settings: **Mode** (Smooth eases in and out, Instant jumps),
  **Initial Zoom**, **Max Zoom**, **Scroll Speed**, **Smooth Speed** and **Cinematic Camera** (vanilla mouse smoothing while zoomed, for a steadier camera).
  Releasing the key zooms back out; opening a screen does too.
- **Inventory HUD** (Visual > Interface): a movable copy of your inventory on the HUD (place it in Move Elements), hidden while any screen is open. **Background** turns its box off.
  Settings: Style (Click GUI or Minecraft), Background Opacity, Show Hotbar, **Behind Vanilla HUD** (draws the panel under the vanilla hotbar and bars instead of over them) and **Disable Hotbar** (hides the vanilla hotbar; the panel then always shows its hotbar row with the selected slot outlined, and the health, armor, food, XP bar and the action bar move above the panel, following it as you move it). The panel has no blue top line.
- **Enchant Colors** (Enchanting): SkyHanni's enchant tiers in item tooltips: maxed enchantments are rainbow (or **Perfect Color**, optionally bold), above the
  good level gold, at it blue, below it gray, ultimates bold pink. All colours are settings. Only enchantments in the bundled table (`data/skyblock-enchants.json`) are recoloured.
- **Missing Enchants** (Enchanting): while you hold Shift over an item, its tooltip lists the enchantments it could still take in gray (from the item type on its last
  lore line; ones excluded by an enchantment it has are left out, and all unowned ultimates show as one "Ultimate").
- **Garden Plots** (Farming): in the Garden, a 5x5 plot grid appears beside your inventory, laid out like the desk's Configure Plots menu with the Barn in the middle.
  Open `/desk` > Configure Plots and close it once so the mod can read your plots (saved per account in `config/geileraddons/garden-plots/`; re-read every time
  you close that menu). Click a plot to teleport (`/plottp <name>`, `/plottp barn`); plots with pests blink red. Three buttons run `/desk`, `/warp garden` and
  `/setspawn`. Settings: Style (Click GUI or Minecraft), Close Screen On Click.
- **Garden Command Keybinds** (Farming, off by default): one key per Garden action, like Command Keybinds: Warp Garden (`/warp garden`),
  Set Spawn (`/setspawn`), Barn (`/plottp barn`), Desk (`/desk`) and Plot 1 to Plot 24 (`/plottp <n>`, the plot numbers of the
  Configure Plots menu). Every key starts unbound; keys work in the world view on the Garden only (not in chat or menus).
- **Sea Creature Cap** (Fishing, off by default): a movable `Sea Creatures: n/cap` line. A mob name tag (`[Lv..] Name`) that first
  appears within 6 blocks of your bobber in the 2.5 s after you reel in counts as yours, and stops counting when its tag is gone;
  it is red at the cap. **Cap** (default 5, 0 = no cap) is your setting, not read from the game. **Hide When None** shows the line
  only while a hook is out or creatures are alive. Off in dungeons and Kuudra.

Diagnostics are automatic while enabled under `Visual/` and `Miscellaneous/`.

</details>

<details>
<summary><b>Compact Tab List</b> — the SkyBlock tab list as compact columns, with sorted and restyled player names</summary>

<br>

**Unreleased.** Category **Visual**. Off by default. Only on SkyBlock.

- Redraws the tab list as compact columns: each widget becomes a section under its column title, empty rows are dropped,
  and the footer becomes an **Other** column (Active Effects with their count or the God Potion timer, Cookie Buff,
  Dungeon Buffs, Active Power Ups, Upgrades). Columns hold at most 22 lines.
- **Toggle Tab** (off): the tab key switches the list on and off instead of showing it while held. **Hide Hypixel
  Adverts** hides the store and server lines from the header and footer. **Hide Fire Sale Adverts** drops the Fire Sales
  section. **Hide Tab Background** removes the dark backdrop (the columns get a darker one).
- **Advanced Player List** (folded): **Player Sort** Rank (Default), SB Level, Name (Abc), Ironman/Bingo,
  Party/Friends/Guild or Random (kept for 20 minutes per player); **Invert Sort**; **Hide Player Icons**; **Hide Rank
  Color**; **Hide Emblems** (Ironman and Bingo keep a small icon; **Bingo Rank Number** adds the rank); **Hide Level**;
  **Hide Level Brackets**; **Level Color As Name**; **Hide Factions** (the Crimson Isle faction icon); **Mark Special
  Persons** puts **P** after party members and **F** after friends (friends come from the list Friends Autofill saved
  from `/f list`). In dungeons and Kuudra the order is left alone.

</details>

<details>
<summary><b>Tab Widget</b> — chosen tab-list widgets as movable HUD panels, on their own islands</summary>

<br>

**Unreleased.** Category **Visual**. Off by default.

- Shows the Hypixel tab-list widgets you switch on (Soulflow, Profile, Bank, Pet, Stats, Commissions, Powders, Pests, Visitors, Slayer, Dungeon Party, Trophy Fish and about 35 more, grouped General, Mining, Farming, Foraging, Combat and Dungeons) as movable HUD panels, one per widget, in the Visual category in Move Elements. Each widget is only shown on the islands it belongs to (**Island Filter**, on by default; off shows them everywhere), and only when the tab list shows it: turn the widget on in Hypixel with `/widget`. Each panel shows the rows like the vanilla tab list (the original coloured text, plus the player's head on the rows of the Players and Dungeon Party widgets when the server shows heads) with no background behind them; **Background** (off by default) adds a panel in **Background Color**. **Text Scale** and both background settings are shared. Every widget is off until you switch it on. Rows come from the tab list as the server sends them.

</details>

<details>
<summary><b>Custom Main Menu</b> — your own title-screen photo, a flying 3D desert behind menus, Click GUI buttons, and a cleaner title screen</summary>

<br>

**Unreleased.** Off by default, client-side only. Settings saved under its first name, Custom Panorama, carry over.

- **Title background**: **Photo** shows your own picture on the title screen and behind every other menu the desert would
  cover (see Menu background), slowly drifting, with a light dark layer so the
  buttons stay readable. Put it at `config/geileraddons/panorama.png` (a `panorama.jpg` or `.jpeg` works too). It is read
  only from your own config folder and never shipped with the mod. Photos larger than 2560 px are scaled down; files over
  12000 px on a side or 48 MB are refused. Without a usable file (or while it loads) the desert is shown. Replacing the
  file is picked up within two seconds. **Desert** uses the desert here too.
- **Menu background**: **Desert** replaces the panorama behind every other menu outside a world (options, world and server
  lists) with a 3D desert at golden hour drawn on the graphics card: a camera glides a six-minute loop over long ridges,
  crescent dunes, star dunes and flat sand sheets, with wind ripples up close, long soft shadows from a low sun, haze and
  distant mountains. Crest silhouettes blend over about a pixel and edges are smoothed in a second pass; ripples and grain fade where
  a pixel covers too much sand (far away or at a grazing view), so near dunes do not shimmer. Your Click GUI accent lightly tints the haze. Vanilla's menu blur
  still applies. **Vanilla** keeps Minecraft's panorama. Menus in a world keep the blurred game.
- **Scene** (Desert): what flies behind the menus. **Desert** is the original. **Ocean** skims sunset waves, **Beach** flies over sandy islands in shallow water, **Forest** over a tree canopy on rolling hills, **Clouds** above a drifting cloud layer. **Fluid** is a live 2D fluid: two slow jets stir it, and moving the mouse pushes it and adds its own dye. Fluid runs on the CPU (160 by 90 cells) and ignores Resolution.
  The settings panel shows only the chosen scene's settings; each number's default 1 is the original look.
- **Dune style** and **Dune height** (Desert): Mixed is the original desert; Gentle is calm, Towering is tall and wild, Long ridges and Star dunes favour one dune type, Rolling is soft hills. Dune height scales every dune (0.5 to 1.5). **Sand shadow** and **Sand light** are the desert's sand.
- **Sky** and **Sunset glow** (every scene but Fluid): the sky overhead and the glow toward the sun. Scene colours never apply to your photo.
- Ocean and Beach: **Deep water**, **Shallow water** and **Foam** colours, **Wave height** and **Wave speed** (0.25 to 2). Beach also has **Beach sand shadow**, **Beach sand light** and **Island height** (0.5 to 1.5; taller islands lift the camera).
- Forest: **Leaves dark**, **Leaves light**, **Dry patches** (the autumn-tinted spots) and **Hill height** (0.5 to 1.5).
- Clouds: **Cloud shadow**, **Cloud light**, **Cloud cover** (0 to 2) and **Cloud speed** (0 stops the drift, up to 3).
- Fluid: **Fluid dye 1** and **Fluid dye 2** (the two jets), **Mouse dye**, **Fluid background** and **Dye fade** (0.2 to 0.9, the share of dye kept each second; higher leaves longer trails).
- **Buttons**: **Click GUI** draws every vanilla button (title, options, pause menu, and any screen built from vanilla buttons)
  as a see-through rounded button in your Click GUI background colour, without a border; hovering tints it toward the accent.
  **Minecraft** keeps vanilla. Sliders and text boxes stay vanilla.
- **Resolution**: the desert is drawn at **Performance** 50%, **Balanced** 75% (default) or **Quality** 100% of the window and
  scaled up. Use Performance on weak graphics cards.
- **Animate**: off stops the camera on one view and stops the photo drift.
- **Minecraft logo**, **Version text**, **Copyright** (all off by default): show the title screen's logo (with the Java Edition
  banner and the splash text), the version line in the bottom-left (including mod counts other mods add) and the Mojang
  copyright line in the bottom-right.
- **Realms and icon buttons** (on by default): off removes the Minecraft Realms button with its notification icons, and
  the friends, language and accessibility buttons. In the pause menu it also removes Advancements, Statistics, Give
  Feedback, Report Bugs, Friends, Player Reporting, Mods and Server Links. Emptied rows close up. Applies when the
  screen is next opened.
- A small gear button in the title screen's bottom-right corner opens these settings in the Click GUI; closing returns to the
  title screen.

The desert's graphics memory is freed 10 seconds after the last menu background was drawn. If the shader fails to compile,
the module falls back to vanilla's panorama and records why. Diagnostics are automatic while enabled:
`Visual/Custom_Main_Menu.log`.

</details>

<details>
<summary><b>Hide Particles, No Render, Animation/Double Use/Disconnect Fix</b> — hiding effects and fixing server quirks</summary>

<br>

**Unreleased.** All are off by default and client-side only. Behavior follows NoFrills (no code copied).

- **Hide Particles** (Visual): **Hide All** (on by default, the old behavior), **Block Breaking** (the chips while mining) and
  **Explosions** (explosion, explosion emitter and gust particles, from the server or a local blast).
- **No Render** (Visual): one switch each for Fire Overlay, Food Bar, Armor Bar, Boss Bar, Effect Display, Recipe Book, Dead Entities
  (dead mobs and their health tags), Dead Poof, Lightning, Falling Blocks (not in the Rift), Entity Fire, Mage Beam (dungeons),
  Powder Coating, Guided Sheep (dungeons), Bone Plating (dungeons), Tree Bits (Galatea, Hub, Park), Nausea, Blindness (removes the blindness fog and darkening; the effect itself stays on you), Warden Darkness (removes the Darkness effect on your client), Night Vision (removes the Night Vision effect on your client: no brightened light and no bright red Nether fog), Exp Orbs, Stuck Arrows and Soul Weaver Skulls (the skulls from Soul Weaver's Gloves, dungeons only), plus a **Fog** group (Underwater Fog, Lava Fog, Air Fog for nether, world and effect fog, Distance Fog, Clouds, which hides the sky clouds, and **Hide Rain And Snow**, which removes their drawing, splashes and sound; all off by default).
- **Island LODs** (Visual, off by default, in development): draws the far terrain of SkyBlock islands beyond what the
  server sends, from a cache kept on your PC. While you play on an island it remembers the visible outer blocks of
  every chunk the server sends (one file per island in `config/geileraddons/island-lod/`, about a few hundred KB per
  island) and updates them when the server's terrain changes. The first visit only fills the cache: far terrain shows
  for the parts of the island you have already been near, and grows as you explore. Far terrain is lit by
  daylight only (it darkens at night like open ground, with no torch light or shadows under overhangs) and has the
  same soft corner shading as Smooth Lighting, so ledges, wall bases and inner corners keep their depth; it fades in over the fog;
  near you it stays until the real chunk has been shown for 0.75 s (so fast travel leaves no gaps and it does not flicker), and it disappears at once when you change islands. Your own Private Island and Garden are kept per SkyBlock profile; islands you
  visit as a guest are not stored. Nothing is uploaded. Settings: **Max Distance** (8-64 chunks, default 64) limits how far far terrain is
  drawn; **Face Shading** (darker sides and bottoms) and **Corner Shading** (smooth-lighting corners) can be turned off for flat colours;
  **Fade In** fades new far terrain in; **Extended Fog** pushes the fog out to the island edge (off: vanilla fog, far terrain fades into
  it); **Only Render LODs** hides the real terrain and draws the far terrain everywhere, also next to you.
- **Armor Transparency** (Visual): opacity sliders for Helmet, Chestplate, Leggings and Boots (100 = untouched, 0 = hidden), with
  **Own Armor** and **Other Players** switches. The Helmet slider also covers skulls and heads worn on the head (a head fades with the
  same opacity; a worn pumpkin or block hides at 0 but does not fade). A faded piece draws without its enchantment glint; elytra are not affected.
- **Legacy Textures** (Visual): **Block Server Pack** declines the Hypixel resource pack (the server is told it loaded, nothing is
  applied) and **Old Item Models** draws SkyBlock items with their plain vanilla model, with switches for Weapons And Tools, Armor,
  Heads and Other Items. Items whose base item is a placeholder get a matching vanilla look (for example a sword id shows an iron
  sword). Behavior follows NoFrills and Detexturify (no code copied). Not yet checked on Hypixel.
- **Poop Pop** (Invincibility Timers, on by default): when your own Bonzo Mask, Spirit Mask or Phoenix proc fires, a poop flies up
  like a totem pop (vanilla totem path, particles and timing) with a squish and a toot. **Poop Pop** switches it off, **Poop Volume**
  sets the sounds (0-1, default 0.8). Logged as `POOP` lines in `Dungeons/Invincibility_Timers.log`. Not yet checked in the game.
- **Animation Fix** (Miscellaneous): your own sneak and swim animation no longer plays twice. **Skyblock Only** limits it to SkyBlock.
- **Double Use Fix** (Miscellaneous): Blaze daggers no longer fire a second time when aimed at a block, and a fishing rod casts once.
  **Skyblock Only** limits it to SkyBlock.
- **Disconnect Fix** (Miscellaneous): corrupted entity-data packets (for example Tarantula slayer) are skipped instead of disconnecting you.

Diagnostics are automatic while enabled under `Visual/` and `Miscellaneous/`.

</details>

<details>
<summary><b>Hide Spam</b> — drops repetitive ability feedback from chat</summary>

<br>

**Unreleased.** Off by default, client-side only, chat only (the action bar is never touched). Behavior follows Skyblocker's chat filters; no code copied.
Hidden lines are only kept out of the chat box: every other feature (and other mods) still receives and reads them.

- **Hide Spam** (Miscellaneous, Chat & Party): sixteen toggles, all on once the module is enabled. Five match stacked
  lines with an optional ` (x2)` suffix too: **Attunement Strike** (`Strike using the ASHEN/AURIC/SPIRIT/CRYSTAL attunement
  on your dagger!`), **GEXP** (`You earned N GEXP from playing SkyBlock!`, with or without `+ N Event EXP`), **Sacks**
  (`[Sacks] +N items. (Last 10s.)`, also with removed items), **Slayer Kill Healing** (`Your Slayer Kill gave you N HP
  healing for N seconds!`) and **True Damage** (`You took N true damage from ...!`). Also hidden, one toggle each: **Blessings**
  (dungeons only: the `DUNGEON BUFF! ... Blessing of ...` line, the `Granted you ...` stat lines and other `Blessing of ...` announcements;
  player chat is never hidden, and Blessing Display keeps working because it reads the tab list), **Kill Combo**
  (`+5 Kill Combo ...` and the expiry line), **Teleport Pad** (warped / no destination), **Mimic** (`Mimic Killed!` and `Mimic dead!`,
  dungeons only, so a party line ending in it is hidden too), **Autopet** (`Autopet equipped your ...! VIEW RULE`), **Lottery** and
  **Sky Mall** (the new-day buff, new buff and "disable this messaging" lines; hidden in every area, including Galatea).
  The first four: **Ability Cooldown** hides `This ability is on cooldown for 5s.`
  and `No more charges, next one in 3s!`. **Blocks In The Way** hides `There are blocks in the way!`. **Ability Damage** hides the
  `Your Implosion / Molten Wave / Spirit Sceptre hit N enemies for X damage.` lines. **Heal And Dungeon Breaker** hides the heal lines and the
  Dungeon Breaker "mystical force" / "not enough charges" lines. Other modules (Item Cooldowns and so on) still see the lines.

Diagnostics are automatic while enabled under `Miscellaneous/Hide_Spam.log`.

</details>

<details>
<summary><b>Rare Drop Effect</b> — a pickup animation for chosen rare drops</summary>

<br>

**Unreleased.** **Rare Drop Effect** (Visual, Highlights & Effects, off by default): when a `RARE DROP!`, `CRAZY RARE
DROP!`, `RNG METER!` or similar chat line names an item from **Drops** (comma separated; default Judgement Core,
Necron's Handle, Implosion, Shadow Warp, Wither Shield), the item's icon spins while it grows above the crosshair, with
its name under it in gold, then fades. The icon comes from the Item List once it has loaded, otherwise a Nether Star.
**Size**, **Grow Time**, **Hold Time**, **Fade Time** and **Spin Time** (one turn) shape it. Diagnostics are automatic
while enabled under `Visual/Rare_Drop_Effect.log`.

</details>

<details>
<summary><b>Chat Stacking</b> — merges repeated chat lines</summary>

<br>

**Unreleased.** **Chat Stacking** (Miscellaneous, Chat & Party, off by default): when a chat line repeats within 60
seconds of its last copy, the older copy is removed and the new line ends in a grey counter, `(x2)`, `(x3)` and so on.
Lines in between do not break a stack. Blank lines and separator bars (`-----`, `▬▬▬`) never stack. Up to 256
different lines are tracked. Diagnostics are automatic while enabled under `Miscellaneous/Chat_Stacking.log`.

</details>

<details>
<summary><b>Hide Players, Hide F7 Boss Sounds, Boss Bar Percent</b> — quieter, cleaner boss fights</summary>

<br>

**Unreleased.** All are off by default and client-side only. Behavior follows Odin (Hide Players) and Devonian (the other two); no code copied.

- **Hide Players** (Visual): stops drawing other real players. **Hide All Players** hides everyone at any range; otherwise
  **Hide Within** (0-32 blocks, default 3) hides players that close. **Only Hide In Dungeons** limits it to dungeon runs.
  NPCs and yourself are never hidden, and a hidden player's name tag goes with them.
- **Hide F7 Boss Sounds** (Dungeons): in the F7 and M7 boss room only, drops sounds at volume 2 or louder plus the Wither's hurt and
  death noises. **Cancel Sounds Louder Than 1** also drops anything above volume 1; **Cap Loud Sounds At 1** plays those at volume 1
  instead of dropping them.
- **Boss Bar Percent** (Dungeons): adds the boss health to the boss bar name in any dungeon boss fight, for example `Maxor - 25.0%`.
  Dungeon bosses only; Kuudra is not covered.

Diagnostics are automatic while enabled under `Visual/` and `Dungeons/`.

</details>

<details>
<summary><b>Item Cooldowns</b> — cooldown numbers on ability items</summary>

<br>

**Unreleased.** Visual → Interface. Right-clicking an item whose lore has `Ability: <name>  RIGHT CLICK` and a `Cooldown: Ns` line starts
a timer for that item (the first such ability; the action bar's `-N Mana (<name>)` switches it to the ability that was really used on items with
several). The server's `This ability is on cooldown for Ns.` message sets the exact remaining time, and `You do not have enough mana` cancels a
timer that never started. Holding right click does not restart a running cooldown. **Mode**: **On Item** (a small number at the bottom right of the item, in the hotbar and in inventories),
**Box** (a movable HUD box with item icon and time) or **Both**. **Show Check When Ready** keeps a green check on the item and in
the box for **Check Stays (s)** seconds after it is ready. **Apply Mage Cooldown Reduction** shortens dungeon cooldowns for Mage.
Items are told apart by their SkyBlock id, so two copies of one item share a timer. If nothing shows, `Visual/Item_Cooldowns.log` counts every
reason a use was dropped (`noId`, `noAbility`, ...) and records the first action-bar texts that mention Mana but did not match.

</details>

<details>
<summary><b>Waypoints</b> — Skyblocker and Odin behavior</summary>

<br>

- **Waypoints** (Miscellaneous): groups of waypoints per island, drawn as a box, beam or outline (five types). The module's settings page has a **Waypoint Library** (also opened by `/ga waypoint`), built like the Macro Library: every island is a row with a switch, an island opens to its groups, a group opens to its waypoints, and each group and waypoint has its own switch. **New Group** creates a group on that island; **Add Waypoint At My Position** adds one. A group's **Options** hold Name, **Show Text** (the name and distance label of that group), Ordered, Through Walls, Type, Island (moves the group) and Export. A waypoint holds Name, Position (`x, y, z`), Color and Delete. **Import From Clipboard** and **Export All Groups** sit at the top. The search box filters the library, or any settings page you are on.
- **Ordered routes**: only the previous (red), current (white) and next (green) waypoint show, with a line to the next one. Settings: Activation Radius, Allow Skipping Waypoints, Allow Going Backwards, Line To Next Waypoint, Line Color, Line Width. With going backwards off you can still skip ahead by walking to a later waypoint. `/ga waypoint next|previous|reset` steps the route; the waypoint you are standing on is ignored until you leave it. **Beacon Beams** (Display, on by default) switches the beams off.
- **Share strings**: Import and Export use the clipboard in Skyblocker's `[Skyblocker-Waypoint-Data-V1]` format.
- **Chat Waypoints** (Miscellaneous, its own module): coordinates like `x: 10, y: 70, z: -20` sent to party chat (optionally guild or all chat) become a short-lived waypoint, one per sender. Settings: From Party / Guild / All Chat, Own Messages, Duration, Chat Waypoint Color, Show Distance, Text Scale, Max Distance. Older configs move their chat settings over automatically.
- Commands: `/ga waypoint add [name]`, `list`, `remove <name>`, `import`, `export`. Waypoints are saved in `config/geileraddons/waypoints.json`.

</details>

<details>
<summary><b>F7 and dungeon helpers</b> — Odin, NoFrills and NoammAddons behavior</summary>

<br>

- **Blessing Display** (Dungeons): HUD of the active blessings (Power, Time, Stone, Life, Wisdom), read from the tab list. Power and Time are on by default.
- **Tick Timers** (F7): Odin's boss-room timers as separate movable HUDs: Goldor (tick timer plus the Start timer), Storm Pad, Storm Lightning, Storm PY, and Storm Tick. Chat lines start them, server ticks run them. Settings: Display in Ticks, Display Symbol, Show Prefix and one switch per HUD.
- **Fire Freeze Timer** (F7, M3): a movable countdown from the Professor's guardian line (206 server ticks) to the moment you should use the Fire Freeze Staff (100 ticks left), then `Use Fire Freeze`. Chat starts it, server ticks run it. Settings: Display in Ticks, Display Symbol, Show Prefix. It was the Fire Freeze Hud inside Tick Timers; that switch is gone.
- **Relic Timer** (F7, M7): a green countdown for the 45 server ticks between Necron's death line and the relics spawning (Devonian's timer). The ticks are the server's per-tick pings, so server lag slows the countdown with it.
- **Wither Dragons** (F7, M7 phase 5): Odin's dragon tools: spawn timer (HUD and world label, Milliseconds / Seconds / Ticks), dragon boxes, **Statue Boxes** (off by default: a 3×3×3 box in the dragon's color at each dragon statue until its block turns to air; the box size is not verified in game), a tracer to the dragon that spawns first, dragon health, a spawn title, and optional chat lines (confirmation, time alive with personal bests, spawned, ice sprayed).
- **King Relic** (F7, M7 phase 5): marks the cauldron that matches the relic in your inventory with a beam and, new, a tracer; the place time is kept as a personal best.
- **Dragon Stack Aimer** (F7, M7, Archer / Berserk / unknown class): shows where to aim an arrow stack for the next dragon (a box and tracer at the aim direction) and a millisecond timer for when to start running. Settings: Account for Ping (median round trip of the last 30 seconds, from the shared ping measurement), HUD Display, Run Timer Offset, Aim Color, Aim Tracer Color (Devonian's aimer).
- **Terminal Simulator** (F7): Odin's simulator for the panes, rubix, numbers, starts-with, select-all and melody terminals, with a start menu (personal bests, reset, random). Open it with `/ga termsim [ping]` or `/ga termsim <panes|rubix|numbers|starts_with|select|melody> [ping]`, or enable the module (it opens the menu and switches itself off). Settings: Ping, First Click Prot. It runs entirely on your client: the simulator is a chest the server never opened, it sends no packet and no chat line, and a firewall drops any container packet while it is open. The Terminal Solver works inside it.
- **Dungeon Case Simulator** (`/ga case`, unreleased): a chest menu with floors 1 to 7 and a Master Mode toggle. Click a floor to open its best chest with the Chest Roll animation (Chest Roll itself can stay off) and win one drop, picked by the real first-roll chances of that chest without essence. Names and borders use the item's real rarity. **Auto Roll** (next to Cases per click, after you rolled a floor once) rolls that floor again after every roll, with the same number of cases, until you click it again or close the menu; the menu shows for 1.5 s between rolls so you can stop it. Each floor's tooltip counts chests opened, time in the animation and every drop; drops under 2% are marked ✦ and listed first. The counts are kept in `config/geileraddons/case-sim-stats.json`. **Cases per click** (1, 2, 3 or 5; left click for more, right click for less) opens that many at once: each case spins its own strip, one above the other, and the drops are shown side by side. It runs only on your client: nothing is sent to the server and no drop is real.
- **Compact Damage** (Combat): Skyblocker's damage numbers: `3,825` becomes `3.825k`, crits get a gradient. Settings: Precision, Normal Damage Color, Crit Damage Gradient Start / End Color.
- **Terminal Solver** (F7): Odin's solver with its custom GUI: the solved slots of the panes, rubix, numbers, starts-with, select-all and melody terminals as a compact grid you click, with Client Prediction, first-click protection, Rubix Mode, Rubix Replace Clicks (a wrong-button click on a rubix slot is sent as the button it needs), all colors, and Click / Completion Sounds. Three optional helpers, all off by default: **Aim Assist** (a click that misses a clickable slot by up to **Aim Assist Range** still presses it, up to 30 blocks; with two slots in range it picks the nearer one, and one of them at random when they are equally near), **Block Wrong Melody Clicks** (a melody button sends only while the pointer is lined up with the column, and only the lit row) and **Melody Auto Cursor** (the cursor jumps to the middle melody button when the terminal opens). Only the custom GUI render type exists; Odin's Odin and Normal render types were not ported. **Analyse Terms** (off by default, Analysis group) records every terminal you solve by hand, in a real run or in the Terminal Simulator, to a local file (`config/geileraddons/recordings/terminals/<session>.N.jsonl`, at most 20 MB, nothing is sent anywhere): the cursor path every frame, each click with the slot it hovered and whether it was sent, and the slot updates. The chat shows `Analyse Terms: PANES #7 ...` after each run. Turn Aim Assist off while recording. `python tools/analyze_terminals.py <folder>` turns the file into reaction time, click delays, cursor movement and target-choice numbers, to tune Auto Terms against.
- **Auto Terms** (F7, off by default, needs **Terminal Solver**): solves the panes, rubix, numbers, starts-with and select-all terminals for you like the person in the recordings: a reaction delay, the next slot chosen the way they chose (the nearest to the cursor about 70% of the time, reading order for the first click about 45%), a cursor that travels there with a human speed curve, rests on the slot and clicks a random spot inside it. Nothing is ever clicked that the solver would refuse, and it waits out First Click Prot. Settings: a switch per terminal (**Melody** is off by default: it is untested, from one unfinished recording), **Speed** (**Slow** is the recorded speed, **Fast** is 20% quicker, **Very Fast** 50% quicker; every delay scales, and **Speed Scale** fine-tunes on top), **First Click Delay**, **Cursor Start Delay**, **Click Time Base / Per Distance / Variation**, **Minimum Click Gap**, **Rest On Slot**, **Nearest Slot Chance**, **First Slot In Reading Order**, **Finish Rubix Tile At Once** and **Repeat Click Gap** (a rubix tile that says +2 is clicked twice in a quick burst before the next tile), **Move Cursor** (off = clicks without moving the mouse), **Landing Spread / Height Bias**, **Overshoot Chance / Size**, **Correction Chance / Primary Miss Size** (a long move first misses a little and is then corrected), **Path Curve**, **Tremor**, **Hover Drift**, **Click Shake** (the clicks of a burst land a few pixels apart), **Pause On Manual Click** (a click of yours stops it for that terminal) and **Chat Messages**. The cursor moves in a fast primary movement plus corrections, with a slight bow, tremor, drift and whole-pixel positions; on the melody terminal it waits on the right button before it lights and clicks a reaction time after. The timing, slot choice and landing defaults are the medians and spreads of 34 simulator runs recorded with Terminal Solver's **Analyse Terms**; the movement shape (misses, tremor, shake, burst gap, finish-tile chance) and Melody Reaction are typical human values until **Cursor Tracker** recordings refit them. Keep your hands off the mouse while it runs; it works in the Terminal Simulator too. Turn **Analyse Terms** on to record its runs (clicks are marked `auto`) and compare them with yours: `python tools/analyze_terminals.py <folder> --who auto` against `--who human`. It needs the Terminal Solver custom GUI, so it does nothing with Stop Melody Solver on for the melody terminal.
- **Cursor Tracker** (Dev, off by default): debug recorder for Auto Terms. While on, every terminal Terminal Solver shows (real or in the simulator) is written to the Analyse Terms file with your raw mouse stream (every move event with its time, every button down and up) and the slot the solver wants next (for melody: the button the pointer's row leads to and whether it is lit yet). Play ten or so of each terminal (a rubix with +2 tiles, a melody) and run `python tools/analyze_terminals.py <folder>`: the extra section reports the speed profile, speed peaks and corrections per move, path bow, overshoot, resting tremor and drift, rubix bursts, button press length and the melody pre-aim. Needs Terminal Solver on; Aim Assist changes which slot is sent, so leave it off.
- **Terminal Times** (F7): Odin's Terminal Times. **Terminal Times** prints how long each terminal took, from opening to solved, with a personal best per terminal type (saved in `config/geileraddons/terminal-personal-bests.json`, **Reset PBs** clears it). It reads the solved state from Terminal Solver, so that module must be on; the simulator keeps its own bests. **Terminal Splits** appends `(section s | phase s)` to each Goldor terminal, lever and device chat line and prints the section times and phase total when the core opens. Real time only; Odin's server-tick option is not ported.
- **Price Display** (Visual): Skyblocker's tooltip prices on Skyblock: NPC, George pet, Motes (Rift), Bazaar buy/sell, Lowest BIN and 1-day / 3-day average prices, plus **Show Essence Cost** (essence shop items priced in coins) and **Crafting Cost** (Off / Buy Order / Buy Instantly: the cheapest way to craft an item, from the NotEnoughUpdates item repository, downloaded once and cached under `config/geileraddons/neu-recipes.json`). The price data comes from `hysky.de` (the same service Skyblocker uses); **Refresh Prices** reloads it. **Enable Estimated Item Value** adds the item's estimated total value (the networth-calculator library Skyblocker uses, fed by the Hypixel items resource).
- **Item List** (Miscellaneous): a REI-style SkyBlock item and recipe viewer beside every inventory and chest screen. The grid (page arrows and a `1/5` counter on top, wheel flips pages) shows the NotEnoughUpdates repository: SkyBlock items, pets, enchanted books, mobs, NPCs and vanilla items; the eight filter buttons under it pick a kind, and the search bar sits below them. **Search**: words (name first, then id, then lore), aliases and acronyms (`hype`, `aote`), `"phrase"`, `/regex/`, `r:legendary`, `t:sword`, `%pet`, `is:craftable|forgeable|npc|bazaar|pet|mob|dungeon|soulbound|vanilla`, and stat compares such as `damage>200`; a gray suggestion completes with Tab or Right. **Calculator**: `1.5m*3+250k`, `1b/4`, `2 x 3`, `bz(enchanted diamond)*160`, `lb(hyperion)-lb(necron blade)` (`+ - * / ^ %`, `k m b t`, `bz lb npc` by id or name) show `= result`; Enter copies it. It is forgiving: `x`, `X`, `×` and `*` all multiply, `÷` and `:` divide, `**` is a power, and a missing closing parenthesis is fine. **Keys** (Controls, category GeilerAddons Item List): hover an item and press R for its recipe, U for what it is used in, F to favorite; left click opens the recipe, right click the uses. Ctrl+F focuses the search, Ctrl+O hides the list, Backspace goes back in the recipe window, Esc closes it. Favorites float top left. The recipe window (over the current screen, so a chest stays open) has a tab per recipe type (crafting, forge, NPC shop, trade, mob drops, Kat upgrade, essence upgrade), clickable ingredients with a back history, a cost breakdown (ingredient prices from the Bazaar, Lowest BIN or NPC, the total and what buying costs instead; a long name is cut so it never runs into its price), an essence upgrade also lists every later star with its cost and the total still to pay, and buttons for `/bz`, `/ahs`, the wiki, copying the id and `/recipe` (these close the window and the inventory so the screen the command opens is the only one). Hovered items get Price Display's lines. **Style** is Click GUI or Minecraft; **Craft Cost Prices** picks Buy Order or Buy Instantly. **Sort** is the button at the left of the toolbar (click for the next sort, right click for the previous): Best match, A-Z, Z-A, Price low to high, Price high to low; the price is the same Bazaar, Lowest BIN or NPC price the cost breakdown uses, items with no price go last, and the choice is saved with the favorites. **Rarity Backgrounds** (on by default) colors the slot behind each item and favorite with its rarity, in the square or disc style, opacity and legacy colors set in Item Rarity Backgrounds (it works even while that module is off). **Columns** (4 to 20, default 11) and **Rows** (0 fills the screen height, up to 30) set how wide and tall the grid is; items per page is columns times rows, and a capped grid moves the filter buttons and search bar up under it. The list is hidden when the window is too narrow (less than 8 columns of room, or fewer if Columns is lower). With the official Hypixel SkyBlock resource pack loaded (it downloads when you join Hypixel) items use its models, the same as in game. Without the pack, the 850 or so items NEU now lists as plain paper (Abiphones and many more, formerly skull items) get their old head texture or a stand-in item (data from PackDisabler, CC0); about 90 stay paper. Data comes from the NEU repository, kept in `config/geileraddons/neu-item-list.json.gz` and loaded in the background as soon as the game starts, so the list is ready seconds later and works offline; every item icon (heads and other custom items included, with their textures) is built in the background too and saved in `config/geileraddons/neu-item-stacks.nbt.gz`, so the next start restores them from disk instead of rebuilding (it is rebuilt when the repository has a new commit). One tiny GitHub request per start (and every 6 hours) asks for the repository's current commit (`neu-item-list.commit`); only a new commit downloads the zip (about 20 MB) again. Favorites are in `config/geileraddons/item-list.json`. **Inventory search**: double-click the search bar and it turns yellow; the typed words (all must match, `"quoted phrase"` stays one term, any case) then also search the name and lore of every item in the open inventory or chest, outlining matches in yellow and dimming the rest. Double-click again to switch it off.
- **Terminal ESP** (Dungeons): outlines the hitbox of each inactive Phase 3 terminal. **Show All Terminals** (on by default) also covers the other sections: from Goldor's opening line every terminal gets a marker at its known spot (**Unloaded Fill / Outline Color**) until its real stand loads. It draws no text of its own. A marker disappears when its loaded stand is renamed, when the `X activated a terminal!` line names a player who is standing next to it, or when chat shows its whole section finished; a stand that only unloads does not count, and a stand still reading `Inactive Terminal` brings its marker back. The marker size and spot are estimates and not yet checked in game. Settings: Style, Show Through Walls, Fill / Outline Color, Line Width, Flash On Click, Flash Color, Show All Terminals, Unloaded Fill / Outline Color.
- **Lever Aim Assist** (F7): helps with the two levers of each Phase 3 section (not the device). A lever is the block next to a `Not Activated` armor stand; pulled levers and levers out of **Max Reach** are skipped. Off by default. **Pull** turns the view part of the way to the nearest lever inside **Pull FOV** and then stops: **Pull Strength** is the share of the angle that gets closed, **Pull Speed** how fast. **Trigger Bot** turns the view onto a lever inside **Trigger FOV** with the Rotation Engine's settings and right-clicks it once the crosshair is on it, after a random delay between **Delay Min** and **Delay Max** (ms); a clicked lever rests for 1.5 s. Nothing is sent while a screen is open. Automatic aiming and clicking can get an account banned on servers that forbid it. The stand name is taken from Odin and not yet checked in game.
- **Auto Simon Says** (F7, off by default; Simon Says does not need to be on, unreleased): presses the Simon Says buttons that Simon Says has solved, in order, and never a button that is not next. **Mode**: **Aim Assist** pulls the view part of the way to the next button inside **Pull FOV** (**Pull Strength**, **Pull Speed**) and never clicks; **Trigger Bot** (default) clicks when your crosshair is on the right button inside **Trigger FOV**; **Auto** turns the view to each button with the Rotation Engine and clicks it. Every click waits a delay drawn between **Click Delay Min** and **Max** (90-160 ms) and only within **Max Reach**. **Auto Start** (on): in Auto mode, while the device has not been started (no sequence and no start press seen), it turns to the start button and presses it. Auto aims straight at the button face (no walking pitch limits). **SS Skip** (off by default): after you press the start button yourself, it presses it twice more, each after a gap between **Skip Gap Min** and **Max** (115-145 ms), while you keep looking at it; looking away cancels it. With **Block Wrong On Start** on in Simon Says, set **Max Start Clicks** to at least 3. Works in `/ga sim ss`. It pauses while Auto Mask is running.
- **Auto i4** (F7, off by default; i4 helper does not need to be on, unreleased): while you stand on the 4th device plate, turns the view to the aim spot of the current emerald (the yellow sphere of i4 helper) and right-clicks the held bow once the view is within **Aim Tolerance** degrees of the sphere's centre (aimed straight, no walking pitch limits), after a reaction delay between **Reaction Min** and **Max** (80-150 ms) and the bow's `Shot Cooldown` from its lore. A miss is shot again after the cooldown. A movement or jump key stops it until you let go. **Bow Only** (on) skips it unless you hold a bow. **Prefire** (on): while no target is lit, it aims at the orange sphere nearest the crosshair (the spots of the targets still to come) and shoots it, so the next emerald is hit as it lights up; a lit target always comes first. Works in `/ga sim i4`. It pauses while Auto Mask is running.
- **Auto Mask** (F7, off by default): after a Bonzo's Mask or Spirit Mask proc in a dungeon, casts the first fishing rod in your hotbar once (**Cast Rod**, so an autopet rule on the rod can swap to Phoenix) and switches back, runs `/stats`, clicks the other mask (Spirit after Bonzo, Bonzo after Spirit) in the inventory part of that menu and closes the screen if it is still open. If the click picks the mask up instead of equipping it, it is put straight back. Each step waits a pause between **Step Delay Min** and **Max** (180-320 ms); it gives up after **Give Up After** seconds. While it runs, Auto Simon Says, Auto i4 and the Lever Aim Assist trigger neither turn the view nor click.
- **Rare Drop Rat** (F7, off by default): a rat grows in the middle of the screen and shakes when Necron's Handle (also Shiny), the Implosion, Shadow Warp or Wither Shield scroll or the Fifth Master Star drops: from a drop chat line (`RARE DROP!` and similar) or when the item shows in a dungeon reward chest or a Croesus chest preview, once per item and chest. **Size**, **Grow Time**, **Hold Time**, **Fade Time** and **Shake** set the animation. It is drawn above an open chest screen, otherwise on the HUD. The image is `assets/geileraddons/textures/gui/rat.png` (128x128); without that file nothing is drawn. Try it with `/ga chat RARE DROP! Necron's Handle`.
- **Auto Croesus** (F7, off by default): claims your Croesus chests. Set **Start/Stop Key**, open the Croesus menu and press the key. It opens each run with no chest opened, claims the most profitable chest (the same prices as **Croesus**), walks back with the menu's own **Go Back** arrow and moves through the pages with **Next Page**. It never closes the menu itself. If the menu closes during a run, it left-clicks the Croesus NPC under your crosshair to reopen it (up to 3 tries in a row) and carries on from the Croesus list; it stops when Croesus is not under the crosshair, when you open another screen (pause menu, chat) or when the menu does not come back. **Min Profit** skips runs whose best chest is worth less (they stay unclaimed). **Use Chest Keys** also opens the next best chest when its profit minus the Dungeon Chest Key price is at least **Key Min Profit**. **Use Kismet** rerolls Bedrock once per run when its profit is below **Kismet Below** (a run whose Kismet Feather is
already struck through on the Croesus list, or whose reroll button says it was used, is never rerolled again), on the **Kismet Floors** (comma separated, `M7` by default, empty for all). Every kind of click has its own random delay range (run, chest, claim, Go Back, next page, Kismet). The Entrance and short floor titles (`F7`, `Master Catacombs - F7`) count as their floor; a title whose floor cannot be read is never rerolled while **Kismet Floors** lists floors. Pressing the key again stops it; an unknown screen, or a menu that does not change within **Menu Timeout**, stops it too.
- **Melody Message** (Dungeons): sends a party message when you open the Melody terminal and, optionally, `Melody 67%` / `Melody 33%` as it progresses. Messages can be edited (`/pc ...`, `{percent}`).
- **Trapped Chest ESP** (Dungeons): boxes every trapped chest in a dungeon, which is where the Mimic hides. Settings: colors, Line Width, Range, Depth Check.
- **Chest Roll** (Dungeons): a case-opening animation for dungeon reward chests. When a chest of a tier you enabled (Wood, Gold, Diamond, Emerald, Obsidian, Bedrock; Emerald and up by default) opens, and again after every reroll, a band of rarity-colored cards scrolls past a center line over a blurred backdrop (the world and HUD are blurred, the band keeps its look), with tick sounds that sharpen on the last three cards, and lands on the chest's most valuable item. The cards are real SkyBlock items (Wither armor, scrolls, master stars and so on, drawn from the Item List repository; enchanted books are the plain books they are in game), so the Item List data must have loaded; an item it does not know is drawn as a plain icon. The reveal is short: the band closes while the item grows from small to big with a spin, a glow and a ring in its rarity colour, a sound by rarity (from a plain pickup to a totem and firework for Legendary and Mythic), then its name, rarity and description (its lore), the price (Croesus price data) and the other items in the chest fade in below; then the normal chest screen is shown (no click is held back). Click or any key skips ahead. A chest rolls once: reopening it, or looking at it in Croesus after the run, does not roll again (a chest is remembered for three hours by its tier and contents; a reroll has new contents and rolls). The chest screen stays dark from the moment its loot appears until the roll starts, so the loot never shows for a frame (at most 1.5 s, in case the roll never starts); a chest that already rolled, or a screen with no loot yet, is not darkened. The Croesus profit list waits until the roll has finished. In a Croesus run preview, a chest of a rolled tier that has not been rolled yet gets no best-chest mark and no profit row, and its tooltip shows the loot and price lines as scrambled text; both come back once that chest has rolled. The **Test Roll** button plays a Bedrock roll over the game view without any chest. The filler cards come from the loot pool of the floor (the floor of the run you are in, else the floor you last opened in Croesus); every floor F1 to F7 and M1 to M7 and every chest tier ships with the mod, read from the Hypixel SkyBlock Wiki (first-roll chances). **Spin Seconds** (2 to 8), **Reveal Seconds** (0.5 to 4, default 1.6), **Blur Background** (its strength is the Menu Background Blur option in Options > Video Settings; at 0 there is no blur), **Play Sound** and **Volume** adjust it.
- **Arrow Align** (Dungeons): shows how many clicks each arrow frame still needs (green under 3, gold under 5, red otherwise) and can block clicks on frames that are already right (Shift overrides).
- **Speed Display** (Miscellaneous): a movable HUD line with your speed stat (Devonian behavior).
- **Quiver Display** (Combat, unreleased): a movable HUD line with the quiver name and the arrows left, read from the `Arrows Remaining` lore line of the arrow or feather item in your inventory (Odin behavior). Hidden while no such item is found.
- **Inventory Capture** (Dev, unreleased): a debug key (the key field also accepts mouse buttons), set on the module page, that saves every item of the open menu and your inventory (slot, container, item id, count, name and lore) to `config/geileraddons/captures/inventory-<time>.txt`, so it can be sent to someone who needs to see where things are. It works while a container screen is open and is off until you bind a key.
- **Command Keybinds** (Miscellaneous, unreleased): one key per preset command, after Odin: Pets (`/pets`), Storage, Armor Wardrobe (`/wardrobe`), Equip Wardrobe (`/equipment`), Loadouts (`/loadout`), Stats, Dungeon Hub (`/warp dungeon_hub`) and Potion Bag. Every key starts unbound; a key works in the world view only (not in chat or menus).
- **Kuudra** (its own Kuudra category, unreleased; data and behavior ported from the IQ mod, Apache-2.0, see `docs/provenance/external-sources.md`). The six modules only act on the Kuudra island and follow the run phase (supplies, build, eaten, stun, DPS, skip, boss) that Elle's chat lines set, so a mod started mid-run shows nothing until the next line. **Kuudra Info** boxes Kuudra (the highest size 30 magma cube) and shows his health over him and on a movable HUD line (on tier 5 at 25k or less it can show the 240M scale). **Pearl Waypoints** (supplies) shows the timed pearl landings of the lobby area you stand in, with the throw time above each; once a teammate calls a missing pre in party chat ("No Equals!", "No Triangle!", "No xCannon!" and so on), landings marked for that pre (`pre` in `pearl_waypoints.json`) appear and landings marked `hideForPre` for it disappear; **Supply Helper** (supplies) marks each supply crate ("Pick Up!") and the piles to deliver to, drops a pile once its "SUPPLIES RECEIVED" stand is up, and shows how many seconds into the run each supply was collected. **Kuudra Waypoints** shows the bundled safe spots in the supplies phase and the DPS and skip spots in the boss phases. **Build Helper** (build) shows builders and build percent on a HUD, colours each unfinished pile from red to green by progress, and shows "Go to stun" at the **Stun Percent** (default 93, off at 0) on tier 3 and up. **Danger Zone Alert** shows "Jump!" in the fight phases when the block under you is yellow, orange or red terracotta (a tentacle danger zone).
- **Mouse Lock** (Farming, unreleased): while on, the mouse cannot turn your view, so a farming run keeps its angle. Switch it on from the module page, with its keybind, or with `/ga mouselock` (after SkyHanni's mouse lock). **Visitor Message Hider** (Farming, unreleased) hides the `NEW VISITOR ... has arrived on your Garden!` chat line.
- **Rare Crop Title** (Farming, unreleased): in the Garden, a `RARE CROP!` or `VERY RARE CROP!` drop line shows a title and sound with the item name (after SkyHanni's Burrowing Spores notifier, for any drop). **Composter Display** (Farming, unreleased) shows the composter's time left, organic matter, fuel and stored compost on a movable HUD, read from the Composter widget in the tab list, and warns (at most once per 5 minutes) when organic matter or fuel falls under **Low Organic Matter** (default 20,000) or **Low Fuel** (default 3,000); 0 turns a warning off. Enable the Composter widget in the tab list for it to have data.
- **Garden Keybinds** (Farming, unreleased): set a key for Attack, Use Item, Left, Right, Forward, Back, Jump or Sneak and only that key drives the control while you farm (after SkyHanni's Garden custom keybinds). It is active in the Garden with a farming tool (hoe, dicer, chopper, knife, cutter, mousemat or pest vacuum) in hand and no screen open; **Exclude Barn** keeps normal keys in the barn and greenhouse and **Require Farming Tool** can be switched off. A control left empty keeps its normal key, and a key you give to one control stops driving the control it normally drives. **Visitor Shopping List** (Farming, unreleased) shows the items you still need for your Garden visitors, read from the Items Required of each visitor menu you open and dropped when the visitor leaves the tab list; with a chat, inventory or other screen open, left-click an item row to copy the amount you are missing and run `/bz <item>`; you click the result, Buy and Custom Amount yourself and press Ctrl+V in the sign (the mod never clicks for you). The card lists only the items you still need to buy (no visitor names), with a count of visitors and how many you can already serve, the Bazaar Instabuy cost of each item in millions of coins at the right of its row and the total in the header. **Show Icons** (on by default) draws each item's icon (the plain crop with the enchanted shimmer, for example a melon slice for Enchanted Melon) and prices it from the Bazaar by the name turned into its id (`Enchanted Melon` is `ENCHANTED_MELON`, a few renamed ones like Nether Wart map to their Bazaar id); an item the Bazaar does not list shows `?` for the cost, and a crop with no known icon shows none. Neither needs the Item List data. The card ignores clicks while the Click GUI, Move Elements or another GeilerAddons screen is open. After a click-to-search, the matching item in the Bazaar result gets a green box for two minutes. It does not count sacks. **Greenhouse Helper** (Farming, unreleased) colours the status slot in the Crop Diagnostics menu (green harvestable, yellow drops, red otherwise) and the water slot when watered, and counts down to the next growth stage (green, yellow under 10 minutes, gold under 3, red under 1) with a chat notice and sound when it is ready; the timer is saved per profile, so it keeps counting after a relog. **Only Show When Ready** hides the timer until the stage is ready. **Phantomleaf Solver** (on) reads the bass-drum hint after you break a Phantomleaf, boxes the spots it can be on at Y 74 with a beam, and clears them when it is found or the hint fails. **Composter Display** (Farming, unreleased) lists the composter's time left, organic matter, fuel, stored compost and when it runs empty, read from the tab list and the Composter Upgrades menu (open it once, it is saved per profile; until then the last row asks you to open it). **Outside Garden** shows the same card outside the Garden (its own element in Move Elements). **Composter Warning** warns under 20 minutes before it runs empty (at most every 2 minutes). **Notification When Low Composter**: **Enable**, **Show Title**, **Min Organic Matter** (default 20,000) and **Min Fuel** (default 10,000); each low notice repeats at most every 5 minutes. **Crop Milestones** (Farming, off by default) shows the milestone progress of the crop your farming tool farms: tier, count out of the next tier, time left, crops per minute and blocks per second, each a toggle under **Milestone Text** (also crops per second and hour and the percent). Counts come from `/cropmilestones` (open it once) and then grow with your tool's counter. Settings: **Show Without Tool**, **Warn When Close** (a countdown title), **Time Format** (largest unit), **Maxed Milestone** (count to tier 46), **Block Broken Precision**, **Seconds Before Reset**, **Overflow Display** and **Overflow Chat**.
- **Ghost Vision** (Visual): in the Dwarven Mines, boxes the ghosts (creepers below Y 100) and removes their charged swirl. Settings: Style, Fill / Outline Color, Remove Charge Effect, Show Creeper (off by default; draws the invisible ghosts as normal creepers) (NoFrills behavior).
- **Croesus** (Dungeons): after Odin's Croesus. In the Croesus menu it tints runs by state (green unopened, gold opened, red none left), hides claimed runs and outlines runs with a used Kismet Feather. In a run's chest preview and in an opened chest a list above the chest screen (tier-colored name, profit, items) shows what each chest is worth, sorted by profit; place and scale it in Move Elements. The two most profitable chests are marked. **Second Chest Needs Key Profit** (on by default) marks the second one only while its profit still covers a Dungeon Chest Key; turn it off to mark the top two like Odin. **Price Source**: **Odin 7-Day Average** (default; from `lb.odtheking.com`, the key from the 3-day file, re-downloaded when an hour old), **Live Sell Offer** or **Live Instant Sell** (Bazaar plus lowest BIN from `hysky.de`, the data Price Display uses, refreshed about every minute; an item without a live price keeps its 7-day value). Chest Roll shows the same prices. **Include Essence** (on by default) can leave essence out of every profit. The list drops to profit only when it would not fit the screen. A Chest Count HUD in the Catacombs shows the unclaimed chests and warns above a threshold (default 55). **Refresh Prices** reloads the averages.
- **Simon Says** (Dungeons): marks the buttons in order (first, second, then the rest). The solution and the SS skip follow Odin's Simon Says exactly: the order is recorded as the lanterns turn off; in the first round after the start button a list of two is reversed and a list of three drops the one before the last; pressing a button moves the highlight past it; a grid reset or a finished round ends that first round. The order shows while the device still plays it, as boxes where the buttons will appear. **Block Wrong Clicks** blocks every grid click that is not the highlighted button (sneak to override, or **Invert Shift**). **Block Wrong On Start** with **Max Start Clicks** (default 4) blocks extra start-button clicks in the first round unless you sneak; Goldor's entry line resets that count. **Announce Progress** sends `SS n/4` (the round length) when you click the round's last button, **Announce Reset** sends `SS Reset!` when the start button restarts a device in progress, and the device blocks cannot be broken.

</details>

<details>
<summary><b>Gyro Wand, Mimic Announcer, Terracotta Timer, Spring Boots, Ragnarock, Wardrobe and Loadout Keybinds</b> — Odin ports</summary>

<br>

**Unreleased.** Behavior and settings follow Odin (no code copied).

- **Gyro Wand** (Combat): shows the Gyrokinetic Wand's 10-block area where it will land and turns to the cooldown color for 30 s after a cast.
  Settings: Range Color, Show Cooldown, Cooldown Color, Depth Check, Fill (off draws only the two outline rings).
- **Mimic Announcer** (Dungeons): sends `Mimic Killed!`, `Prince Killed!` and `Bat Killed!` to party chat. Settings: Send Mimic / Prince / Bat Message.
- **Terracotta Timer** (Dungeons): in the F6 boss, counts down each terracotta's respawn (15 s, 12 s in Master) above its pot.
- **Spring Boots** (Miscellaneous): shows the jump height while you charge the boots (a HUD line and a red box that high above you).
- **Ragnarock** (Combat): alerts when the axe is cast or cancelled and shows the strength gained. Settings: Cast Alert,
  Cancel Alert, Strength Gained, Announce Strength In Party.
- **Wardrobe Keybinds** (Miscellaneous): with the Wardrobe menu open, keys change page (Right/Left), unequip, or equip set 1-9.
  **Prevent Unequipping Equipped Set** keeps the equipped set on. **Loadout Keybinds**: the same for the Loadout menu (Right/Left,
  and keys 1-9, 0, -, = for the twelve loadouts). **Pet Keybinds** (unreleased): the same for the Pets menu (Right/Left page, an optional Unequip key, and keys 1-9 for the first nine pets on the page); **Prevent Unequipping Equipped Pet** shows a message instead of despawning the pet that is out, and **Close If Equipped** also closes the menu. Bind keys in the module page (click the field, press a key; **Esc**, Backspace or Delete clears it); mouse buttons are not supported.

Diagnostics are automatic while enabled under `Dungeons/`, `Visual/` and `Miscellaneous/`.

</details>

<details>
<summary><b>Snap Tap</b> — last-pressed movement key wins</summary>

<br>

**Unreleased.** Miscellaneous → Utilities. While enabled, holding two opposite movement keys (A/D or
W/S) moves you in the direction of the key pressed most recently instead of cancelling out; releasing
that key resumes the one still held. It is one on/off switch for both pairs, off by default, with no
hotkey. Jump, sneak, and sprint keys are not changed. This is client-side input handling only, but many
servers treat last-input-priority movement as an unfair advantage, so check the server rules before
enabling it. Diagnostics are automatic while enabled in `Miscellaneous/Snap_Tap.log`.

</details>

<details>
<summary><b>Custom Scoreboard, Animations, Particles, and Camera</b> — client-side visual controls</summary>

<br>

**Unreleased.** Custom Scoreboard replaces the vanilla sidebar locally with an editable list of
native scoreboard rows and custom text lines. Add, edit, remove, enable, and reorder rows in its
editor. The default uses a black rounded-glass background and a smooth bundled font; font and
background options are available. **Line Spacing** (0 to 16, default 1) sets the gap between rows. Move and scale the HUD element with **Move Elements**. See the
[Custom Scoreboard and fonts guide](docs/scoreboard-fonts.md) for storage and bundled font details.

Font import supports local `.ttf` and `.otf` files up to 20 MiB. Portable config profiles include the
selected layout but not user-imported font files. **Animations** adjusts first-person item position
with X/Y/Z sliders, yaw/pitch/roll rotation sliders, actual item-size scale, and swing controls. With **Change
Empty Hand** on, the bare hand takes the same Scale as a held item, shrinking around its fist. Held player and mob
heads sit at the same height as other held items instead of below them.
**Particles** clears existing particles and suppresses new ones while enabled. **Third Person Camera**
adjusts rear third-person distance, collision clipping, and whether your name appears. **Crosshair In
Third Person** (off) also draws the crosshair while you are in F5. While enabled,
F5 cycles between rear third-person and first-person; front-facing view is unavailable. Its optional
**Free Look** is off and unbound by default; once you pick a key it is held to look around temporarily, and
releasing it restores the normal camera view.

</details>

<details>
<summary><b>Player Names and Player Size</b> — local self settings and hosted player profiles</summary>

<br>

**Unreleased.** **Player Names** applies hosted aliases and static or animated colors to names that
appear in the hosted profile. The local **Your Name** settings can edit your own alias, solid color, or
gradient. **Player Size** has a local own-size control and can apply optional hosted size profiles to
other players. Hosted sizes of other players apply even while the Player Size module is off (the
**Use Hosted Sizes** setting still turns them off); your own model, including any hosted size for you,
and local per-player overrides need the module on. All model size changes are client-side and do not
change hitboxes or server state.

Player Names transforms matched username tokens at Minecraft's shared font text-preparation, width,
substring, split, and wrapping paths, in addition to its targeted chat, tab, name-tag, scoreboard,
tooltip, and roster hooks.
This covers ordinary vanilla and plugin text drawn through Minecraft's `Font`, including Auction House
item names and seller lore, incoming `@username` mentions, scoreboard rows, and names shown while
typing in editable fields. Matching is case-insensitive against each profile's source username and
uses full username-token boundaries, so `From Alice:` and `@Alice,` can match Alice without matching
`Alice2` or a longer word. Matches may span component styles or formatted-character runs; styles,
clicks, and hover metadata are retained. String font inputs recognize legacy `§` formatting codes
while matching names. Formatted component translations and supported hover text are handled; a name
available only through an unresolved server-side score, selector, or NBT lookup cannot be identified
or rewritten. A mod that draws text through a renderer outside Minecraft's Font paths may also need a
specific hook.

Displayed text in a chat input can show an alias while the stored input stays unchanged; chat messages,
commands, account identity, and network traffic use the original values. Animated gradients flow
continuously through the glyphs at the configured speed (0.25 cycles per second by default), and chat
keeps its wrapping stable while colors animate. **Replace Names** and **Apply Name Styles** control name
behavior independently. Player Size has its own module toggle. Like hosted sizes, hosted names and
colors of other players apply even while Player Names is off; your own name (hosted entry and the
**Your Name** settings) needs the module on.
These are source-level coverage claims; live Hypixel screens have not been visually verified.
The owner-editable active source is `26.2/src/client/resources/data/player-presentations.json` on this
repository's `main` branch; the loader requests the corresponding
[raw GitHub file](https://raw.githubusercontent.com/dasdadassadwt/geileraddons-26.2/main/src/client/resources/data/player-presentations.json).
The hosted profile and bundled active profile currently contain `{"schemaVersion":1,"players":[]}`.
The separate `26.2/src/client/resources/data/player-presentations.example.json` is an inert format example
and is not loaded by the runtime. Add entries to the active `players` list with a required Minecraft account
`name` (the source username key) and any of the optional fields below. `alias` is the replacement
display name. `color`
uses `#RRGGBB`; choose either `color` or `gradient`, which accepts two to eight color stops. Add
`animation` to a gradient to scroll it across the name; omitting `animation` leaves the gradient
static. `speed` is cycles per second and defaults to 0.25. `alias`, styling, and `size` are
independent. Size values are limited to `0.1`–`4.0` and only
change the locally rendered avatar model, not its hitbox or server state.
The profile loader caps responses at 256 KiB and parses the document incrementally before building
the Gson tree. It rejects duplicate object members, nesting deeper than 8 levels, more than 32,768
JSON tokens, or more than 16,384 value nodes. This also bounds arbitrary nested legacy `effect`
metadata before it is retained. For example:

```json
{
  "schemaVersion": 1,
  "players": [
    { "name": "ExamplePlayer", "alias": "Example", "size": 1.25, "color": "#55FFFF" },
    {
      "name": "AnotherPlayer",
      "gradient": ["#55FFFF", "#FF55C8", "#FFFF55"],
      "animation": { "mode": "scroll", "speed": 0.25 }
    }
  ]
}
```

No player names are supplied yet; a valid local cache or the bundled empty profile remains
available if download or parsing fails. When Player Names is enabled, the loader
reads local data and fetches asynchronously, caps profiles at 256 KiB,
and retains the last valid copy on failure. Successful downloads are cached locally and refreshed
every six hours; failures retry after fifteen minutes. The schema's optional `effect` field is
legacy opaque metadata and has no potion or gameplay behavior; use `color`, `gradient`, and
`animation` for name appearance.

</details>

<details>
<summary><b>Cosmetics</b> — wings, horns, cat ears, a halo, tails, auras and body shape</summary>

<br>

**Unreleased.** Open **Cosmetics** with the top hat button in the Click GUI's top bar (right of Theme); there is no
module card or on/off switch. The menu shows your player on the left and the categories on the right, each a dropdown
that starts closed (click its row to open it; **Capes** holds the mod's own capes, **Minecraft Capes** the official
ones), with a card per cosmetic and a live picture in your colors. Click a card to wear it or take it off (a tick marks what you wear); one per
slot. The gear on a card opens that slot's settings: style, **Use Style Colors** or your own **Color** and
**Second Color**, **Size**, **Height**, **Depth** and the slot's animation speed (0 stops it). Drag the player
to turn it (left and right all the way round, up and down a little); the mouse alone no longer moves it. Drag
the scrollbar or use the wheel; the card list keeps its scroll when you open a slot's settings, come back or
reopen the menu (until the game closes).

- **Wings:** All 12 wings render as smooth, flat curved high-resolution planes (`256×256` alpha PNGs, zero voxel
  blockiness), mounted high on the back with flapping, movement sweep, and faster air beats: Angel Wings, Devil Wings,
  Dragon Wings, Fairy Wings (translucent with glow veins & sparkles), Phoenix Wings (flickering flame tips & embers),
  Mechanical Wings (armored blades & clockwork gears), Crystal Wings (translucent faceted shards & glowing core), plus
  five new styles: **Green Neon Dragon Wings** (emissive neon veins & quick neon color presets), **Mystic Feather
  Wings** (painted cyan/magenta/gold feathers), **Constellation Wings** (twinkling star asterisms & glowing purple
  lines), **Purple Lightning Wings** (crackling electric plasma & sparks), and **Chroma Wings** (glowing wireframe
  outline that cycles smoothly through rainbow HSV hues while **Use Style Colors** is on, or locks to your chosen
  **Color** when off).
- **Head:** Demon Horns (curl forward, loop over and sweep back), Cute Horns, Ram Horns (spiral back and down
  and end pointing forward) and Cat Ears (leaned out, twitching now and then). Unicorn Horn (a spiral with a pulsing glowing tip and an
  occasional sparkle).
- **More head pieces:** Bunny Ears (two-part ears that bounce, flop and twitch), Fox Ears (pointed ears with a dark
  tip that twitch and swivel, and perk up every few seconds) and Deer Antlers (branching antlers that sway). They
  share the Head slot with the horns and cat ears. Bunny ears, fox ears and antlers also give a short shake about
  every 12 seconds (faster with a higher speed). **Size** on any head piece grows it from where it stands on the
  head; it no longer lifts it.
- **Hat:** its own slot, so a hat can be worn together with ears or horns. Top Hat (still, bounces with steps), Royal
  Crown (gold ring, velvet cap, gems that glint in turn), Witch Hat (the bent tip lags behind head turns and
  walking), Propeller Beanie (the propeller spins faster when moving and much faster in the air), Flower Crown
  (petals and leaves flutter; **Size** grows the flowers and leaves, the ring stays on the head), Over-Ear Headphones (the cups pulse to a beat)
  and Pizza on a Stick: a headband with a metal clamp holds a fishing rod that arcs forward over your face, and a
  pepperoni slice hangs from it on a string. The slice always hangs straight down, swings when you start, stop,
  turn or jump, twists on its string, steams and drips cheese; the rod flexes. While worn your arms flail forward
  at the slice (up toward it in the air), you lean toward it while walking, your head follows it while you stand,
  and sweat drops fly off now and then. Arms that aim, block or swing keep their normal pose, and first person is
  unchanged. Pizza on a Stick keeps its own colors and ignores Color and Second Color; **Size** grows the rod and
  slice, **Motion Speed** 0 freezes it. The player Ich_liebe_Pizza1 wears it built in (shown like a hosted piece while Show Hosted
  Cosmetics is on; a hosted profile for that player replaces it). Color is the main part (band,
  gold ring, petals, cups), Second Color the rest (brim, velvet, leaves, headband); gems, buckle, flower hearts and
  the propeller keep their own color. A worn helmet (any head item) hides the hat. The slot's **Motion Speed** 0
  freezes it.
- **Halo:** spins and bobs. More halos: Broken (a cracked gold ring with a flickering glow, chips hanging in the
  break and splinters falling off), Cyber (a cyan-to-magenta neon band with bracket arcs, data blips and an occasional
  glitch), Spiked (a thorned iron ring with a red glow that beats like a heart), Orbiting Runes (glowing runes and
  twinkling stars circling on a dotted ring of light) and Dual (half gold with a beating wing, half crimson with
  flickering flames; it rocks instead of spinning). **Tail:** Straight, Curled, Fluffy, each swaying in its own way.
  More tails: Dragon (scaled, spiked, heavy sway, lags behind turns), Fox (big fluffy, slow swish) and Devil (thin
  whip with a spade tip).
- **Aura:** Glow Aura (glowing sparks rising around you) and Stink Aura (green haze with buzzing flies), plus
  Music Note Aura (3D notes drifting round you, spinning and hopping to a beat), Frost Aura (small snowflakes swirling
  down while ice crystals grow, shrink and glint around your feet) and Cherry Blossom Aura (whole five-petal
  blossoms and loose petals tumbling and swaying down to the floor, fading near it).
  Storm Cloud (a drifting grey cloud over your head with rain and now and then a lightning flash; it floats higher
  on its own when tall ears, horns or a hat would poke into it), Flame Ring
  (a slowly turning ring of flickering flames round your feet with rising embers) and Heart Aura (small pixel
  hearts floating up round you, shrinking and fading, in your two colors).
- **Pet:** a small companion that moves around you: about every 10 seconds it hops to its next spot, from your left
  shoulder to the floor, your head, the other side of the floor, your right shoulder and the floor in front of you
  (it skips your head while you wear a hat or head piece, and holds on to your shoulder while you are in the air):
  Baby Dragon (flapping wings that glide while you move,
  paddling arms and legs, swaying tail), Ghost (rippling skirt), Bee (buzzing see-through wings), Slime Cube (hops and
  squashes, the inner cube lags the shell), Axolotl (waving gills, paddling legs, undulating tail), Owl (flapping
  wings, swivelling head), plus four new companions: **Kitsune** (multi-tailed fox/wolf with 3 fanned swaying tails,
  emissive neon rune markings, and 1-click Purple Neon / Red Neon / Blue Neon / Blossom presets in Pet settings),
  **Wither** (floating 3-headed mini Wither with glowing eyes and drifting smoke), **Enderman** (slender silhouette
  with glowing purple eyes and orbiting ender sparks), and **Creeper** (classic camo Creeper with 4 stepping feet).
  The pet trails behind when you walk, swings round when you turn, faces where it travels,
  drifts back and settles when you stop, and blinks and looks around on its own; it snaps back after a teleport.
  Color is the main body, Second Color the accents (dragon wings, bee stripes, axolotl gills, slime core...).
  Speed 0 freezes the animation cycles (the pet still follows you).
- **Face** (on the head's hat layer): Pixel Sunglasses (a glint sweeps over the lenses now and then), Fox Mask
  (kitsune markings, ears that twitch, a mask that sways a little with you), Plague Doctor Mask (gold-ringed
  lenses, a beak that nods with your steps) and a Bandana (polka dots, loose ends that flutter more as you move).
- **Back** (flush behind the body, so a chestplate only hides half a pixel of it; wings sit further out and can
  overlap): Adventure Backpack (bounces and lags with your steps, bedroll and pocket flap swing), Katana in its
  sheath (sways and rattles), Jetpack (flickering flames: a small one idle, big ones in the air, with smoke), Turtle
  Shell (a slow bob) and an Electric Guitar on a strap (swings with your steps). Their speed setting scales all of
  it; 0 holds the pose. Colors: the first color tints the main parts, the second the black parts; gold, steel,
  wood and flames keep their own color. The fox mask's second color is its fur.
- **Skirt:** Pleated Skirt, Ruffled Tiered Skirt, Long Flowing Skirt (clean front slit that opens with your stride),
  Tutu (translucent tulle), Kilt (swinging pouch with a gold clasp) and Maid Skirt (apron, scalloped cutout white lace
  hem, bow with fluttering tails). Rendered as smooth UV-mapped curved cloth meshes with `256×128` dual-channel cloth
  textures instead of blocky voxels. The waistband follows the **Waist** and **Belly** sliders like the shaped torso
  and bent armor and sits outside leggings; below the waist one piece of cloth follows your legs, the hem bounces,
  flares and sways, and Sway Speed 0 stops it. Color tints the main fabric, Second Color the accents; lace and the
  gold clasp keep their own color.
- **Trail** (slot `trail`): effects left behind in the world where you walk, then fading after one to two seconds;
  nothing spawns while you stand still. Flame Footprints (`flame_footprints`), Flower Steps (`flower_steps`, they
  sprout and wilt), Sparkle Trail (`sparkle_trail`), Rainbow Ribbon (`rainbow_ribbon`, a continuous strip behind
  your back that breaks into loose pixels at the tail), Bubble Trail (`bubble_trail`, drift up and pop) and Ender
  Sparks (`ender_sparks`). Color and Second Color are the sprite's main and secondary parts (flame edge and core,
  petal and stem, star and core, bubble rim and film, spark and shadow). The ribbon's **Color** is its top band and
  **Second Color** its bottom band; the bands between sweep the hue from one to the other the long way round, so the
  default red to violet is the rainbow and blue with white is a blue-to-white ribbon. Size scales the sprites,
  Height lifts them, Depth moves them back, the speed (default 1) drives the twinkle, flicker and wobble (0 freezes
  them; the trail still fades). Only players you can see in third person are recorded (your own trail needs the
  F5 view), and the trail pauses while swimming, gliding or dying.
- **Cape** (slot `cape`): replaces the vanilla cape and moves exactly like it (same lean, flap and sway, hidden
  under an elytra, pushed out a little by a chestplate), rendered as a smooth high-resolution textured `10×16×1` plate:
  Dragon Scale Cape (`dragon_scale`), Starfield Cape (`starfield`, twinkling stars), Royal Cape (`royal`, velvet with
  ermine trim), eight new cloaks — **Chinese Samurai Cloak** (`chinese_samurai`), **Chinese Pattern Cloak**
  (`chinese_pattern`), **Ace Guild Cloak** (`ace_guild`), **Japanese Temple Cloak** (`japanese_temple`), **Japanese
  Cat Cloak** (`japanese_cat`), **Koi Glitch Cloak** (`koi_glitch`), **Dragon Cloak** (`dragon_cloak`, dual-channel
  recolorable filigree with 1-click Obsidian / Ice / Fire presets), and **Lava Cloak** (`lava_cloak`, glowing magma
  cracks) — plus **Custom Cape** (`custom`, local-only). Click **Upload / Edit Custom Cape…** in Cape settings (or
  drop an image file onto the Cosmetics menu) to upload via file picker, drag-and-drop, or `Ctrl+V` clipboard paste,
  drag on the `10:16` canvas to pan, scroll or slide to zoom, toggle Fill/Fit/Flip H and the Inner Lining (Dark Mirror, Edge Color or Charcoal on the inside), and save up to 24
  custom capes locally in `config/geileraddons/cosmetics/capes/` (`library.json` + downscaled `≤ 512×512` PNGs).
- **Minecraft capes** (Cape slot): Minecraft's own capes, downloaded from Mojang when first shown and cached in
  `config/geileraddons/cosmetics/mojang-capes/`. Opening the menu reads which capes your account owns and marks them
  **Owned**. **Clicking an owned cape wears it on your real Minecraft account**, and taking it off there (the worn card or
  **None**) hides your real cape. Capes you do not own are a GeilerAddons cosmetic only. Your session token is sent only
  to `api.minecraftservices.com` and is never logged. Changing the real cape is not yet checked with a signed-in account.
- **Body:** **Chest**, **Waist** and **Belly** sliders reshape your skin's torso. **Belly** makes the body fat: a
  round belly, a wider torso and thicker arms and legs. Worn chestplates and leggings bend to the same shape, trims
  and enchant glint included, and armor on the arms and legs thickens with them. Players on an older GeilerAddons
  version see a hosted body with a belly as unshaped.

In a slot's settings, **Color** and **Second Color** drop down a picker under the row (color square, hue bar, hex field) and apply at once; click the row again or press Esc to close it.

Cosmetics the owner gave you in the hosted profile show as worn in the menu. You can change them on your side:
pick another style in that slot to replace the hosted piece, or click the worn card (or **None** in the slot's
settings) to switch the slot off, which hides the hosted piece for you. **Hosted (...)** in the slot's settings
goes back to the hosted piece. This only changes what you see.

New cosmetics start at the owner's tuned placement (for example wings at size 0.5). Your own picks are seen
only by you, since there is no server that shares them; **Show others' cosmetics** (bottom of the player
panel) hides cosmetics from the hosted profile. Everything is client-side and changes nothing on the server.

Hosted format, for the owner: inside a player entry of the hosted player profile, `effect.cosmetics` maps a slot
(`wings`, `head`, `halo`, `tail`, `aura`, `hat`, `face`, `back`, `pet`, `skirt`, `trail`, `cape`) to a piece:
`style` (`angel`, `devil`, `demon_horns`, `cute_horns`, `ram_horns`, `cat_ears`, `unicorn_horn`, `bunny_ears`,
`fox_ears`, `deer_antlers`, `top_hat`, `royal_crown`, `witch_hat`, `propeller_beanie`, `flower_crown`,
`headphones`, `pizza_rod`, `straight`, `curled`, `fluffy`, `glow`, `stink`, `storm_cloud`, `flame_ring`, `heart_aura`,
`music_notes`, `frost`, `cherry_blossom`; wings also `dragon`, `fairy`, `phoenix`, `mechanical`, `crystal`,
`green_neon_dragon`, `mystic_feather`, `constellation`, `purple_lightning`, `chroma`; tails
also `dragon`, `fox`, `devil`; for `pet`: `baby_dragon`, `ghost`, `bee`, `slime_cube`, `axolotl`, `owl`, `kitsune`,
`wither`, `enderman`, `creeper`; for `skirt`: `pleated`, `ruffled`, `long`, `tutu`, `kilt`, `maid`; for `trail`:
`flame_footprints`, `flower_steps`, `sparkle_trail`, `rainbow_ribbon`, `bubble_trail`, `ender_sparks`; for `cape`:
`dragon_scale`, `starfield`, `royal`, `chinese_samurai`, `chinese_pattern`, `ace_guild`, `japanese_temple`,
`japanese_cat`, `koi_glitch`, `dragon_cloak`, `lava_cloak` (`custom` is local-only); for `halo`: `halo`, `broken_halo`,
`cyber_halo`, `spiked_halo`, `orbiting_runes`, `dual_halo` (optional: left out, it is the plain `halo`)), and optional
`color` / `color2` (`#RRGGBB`), `size` (0.25 to 2.5), `up` and `back` (pixels, -12 to 12) and `speed` (0 to 4);
a left-out field uses the tuned default. `"body": {"chest": 0.5, "waist": 1}` (0 to 1) shapes the body. Example:
`{"name": "Player", "effect": {"cosmetics": {"wings": {"style": "devil"}, "halo": {}, "body": {"chest": 0.3}}}}`.
The `face` slot takes `sunglasses`, `fox_mask`, `plague_mask` and `bandana`; the `back` slot takes `backpack`, `katana`,
`jetpack`, `turtle_shell` and `guitar`. Everyone with the mod sees hosted cosmetics. Older mod versions ignore `effect`. A bad piece is skipped and
logged; the rest still applies. `./gradlew cosmeticPreviews` renders every cosmetic, the menu cards and the bent
armor to `26.2/build/cosmetic-previews/`; `./gradlew cosmeticPreviewsE` adds shaped and walking skirt sheets.

</details>

<details>
<summary><b>Local utilities</b> — supply requests, timer, clock, and lobby watch</summary>

<br>

**Unreleased.** `/ga ep [amount]` and `/ga sb [amount]` detect the first carried stack whose root
custom-data ID is `ENDER_PEARL` or `SUPERBOOM_TNT`, then request only the amount needed to reach the
target. The defaults are 16 pearls and 64 Superboom TNT; an optional positive integer changes the
target. For example, `/ga ep` with 15 pearls requests one, and `/ga sb` with 32 Superboom TNT
requests 32. At or above the target, neither command sends a request. `/ga timer` and `/ga timer get` show countdown status;
`/ga timer set`, `pause`, `resume`, and `reset` control it. The countdown is saved to `%USERPROFILE%\.geileraddons\shared-timer.json`, so it resumes after a restart and every running game instance (each Modrinth profile) shows the same timer within a second; a timer that ran out more than a minute before the game started shows as complete without alerting. Debug aids: `/ga chat <text>` shows a client-side chat line (`&` colour codes work) and runs every chat listener on it as if the server sent it; `/ga testlever` places three client-side levers with `Not Activated` stands in front of you (Lever Aim Assist then works outside F7, in singleplayer or anywhere; the server never sees the levers, so a pull only exercises the aim) and `/ga testlever clear` removes them. Its **Timer Settings** are under General,
not a separate module.
Completion sends
`[Timer] Countdown complete.` in client chat and plays a sound by default; its text, chat/title/sound
outputs, and title duration are configurable. System Clock uses the operating system's local timezone
and defaults to white `HH:mm:ss` text with no background. Its settings are shown directly without an
extra dropdown; choose 12/24-hour time, show or hide seconds, and configure text and background.
**Performance HUD** (Miscellaneous → Display) is a movable panel with your ping, the server TPS, your FPS
and memory use (used / maximum MB of the Java heap, with a percentage).
Show Ping, Show TPS, Show FPS and Show Memory each switch one stat off; **Background** turns the box off; Style is a Click GUI themed panel (default) or
plain text in a chosen color. Ping is a real round trip: one ping packet every 2 seconds, timed to the server's reply
(the tab-list latency always reads 0 on Hypixel). The measurement is shared: it runs while Show Ping, Dragon Stack
Aimer's Account for Ping or Dojo Helper needs it, and all of them read the same value (unreleased). Ping and TPS read `--` until the server has
answered (TPS is the same client-observed estimate as the TPS chat command, read from the server's time packets).
**Lobby Sniper** lets you add multiple player names, enable or disable each entry, and choose a custom
title. It matches names case-insensitively against the current lobby roster and alerts once per
presence interval.

</details>

### Carnival, Dojo Helper, Collection Tracker and Spotify (Miscellaneous)

All four modules are off by default and have not been verified in a live client yet.

**Carnival** ports SkyHanni's whole Carnival category. It works in the Hub's Carnival area (the sidebar location
row must say Carnival).

- **Fruit Digging** (on by default): greys dug and destroyed cells, labels clues over the board (treasure `<=`,
  anchor `>=`, mine counts, fruit guesses with their current value), boxes the solver's best next dig and says which
  shovel to use, and shows two movable panels: Remaining Fruit and Fruit Digging Solver (rounds, cell, shovel, bomb
  chance). The solver samples possible boards from the clues; SkyHanni's own solver loses its clues to a Kotlin
  `buildList`/`size` mix-up, which is fixed here, so recommendations here use the clues.
- **Zombie Shootout** (off by default, as in SkyHanni): colored hitboxes per helmet (leather, iron, gold,
  diamond), a time-left label over each zombie, an optional highest-value-only filter, a red box and tracer on the
  lit lamp, and a Lantern Timer panel.
- **Show Goals**: a panel of this SkyBlock year's Carnival goals that are not done yet. Open **Carnival Goals** once
  to read them; completion lines in chat tick them off.
- **Double Click to Start**: right-click a game master again within 5 s of its option prompt and the game starts
  (it sends the same dialogue answer SkyHanni sends).
- **Reminder Daily Tickets**: while Foxy's Chivalrous Carnival perk is active (read hourly from the public Hypixel
  election data), a chat line every 5 minutes until you claim; click it to warp to the Carnival. SkyHanni walks you
  to the Carnival Leader instead; this mod has no Hub path graph.
- **Token Shop Helper**: inside an event token shop (Fishing Festival, Spooky Festival, Season of Jerry), a panel
  lists the upgrades still to buy, their token cost, your tokens and the other shops' remaining totals (from NEU's
  `carnivalshops.json`, downloaded once and cached). SkyHanni puts this into slot 8 of the shop; here it is a panel.

Data: `config/geileraddons/carnival.json` (goals, last claim day, shop levels) and `carnival-shops.json`.

**Dojo Helper** ports Skyblocker's Crimson Isle Dojo helpers, one switch each (all on): **Force** (time-left labels,
red boxes on negative zombies), **Stamina** (wall holes, green when moving towards you, orange when moving away),
**Mastery** (time until each block turns red, corrected for ping and arrow flight, tracer to the next block),
**Discipline** (boxes the zombies your held sword can hit, in that sword's color), **Swiftness** (the newest wool
block), **Control** (where to aim at the Wither Skeleton, green while you look at it) and **Tenacity** (fireball
paths and their landing blocks). Skyblocker makes zombies glow; this mod draws boxes. It only runs on the Crimson
Isle between Master Tao's start line and the CHALLENGE COMPLETED/FAILED line.

**Collection Tracker** counts chosen items per tracker. Click **Create Tracker**, open it, name it, then **Add
Items**: a search window over the mod's item list opens (same search as the Item List module); click results to
tick them and press Done. Each tracker has its own Island Filter, price mode, HUD switches and an idle time
(default 120 s). **Manage Folders** sorts trackers into folders, as macros are sorted.

- **Counting:** items arrive from two sources, as in SkyHanni. Sacks: Hypixel's `[Sacks] +N items. (Last 30s.)`
  line lists every item in its hover text; the tracker reads those rows (items sent to sacks appear up to 30 s
  late; a very long list ends in "and N other items", which cannot be counted). Inventory: items appearing in your
  own inventory while no container is open. Moving items out of chests, storage, trades, shops or crafting does
  not count, and sack lines within 10 s of a sack menu are ignored.
- **HUD:** one panel per enabled tracker with items, on every SkyBlock island it is allowed on. It is active for
  **Pause After Idle (s)** after a tracked item arrives; otherwise the time row reads `(paused)`. Rows show the item icon, count, items per hour (after the first
  minute), and optionally the unit and total value; then active time, earnings and coins per hour.
  **Show Totals** switches between this session (since game start or a reset) and all-time totals.
- **Prices** are estimates from the price data the mod already downloads: **Instant Sell** (top Bazaar buy order),
  **Sell Offer** (lowest Bazaar sell order), **Lowest BIN**, or **Bazaar, else BIN**. Items without data say so;
  prices older than 15 minutes are marked stale.
- **Time** only counts while the tracker is active, so time spent elsewhere or idle does not lower the rates.

Data: `config/geileraddons/collection-trackers.json` (trackers, folders, totals).

**Spotify** shows what Spotify plays: cover, title, artist, progress bar and time, play controls and up to five
custom buttons. Click them while chat or an inventory is open. In an inventory the panel draws over the Item List and
other container overlays. Click the progress bar to jump to that point in the song. Settings: style (Card, Compact, Minimal), width, accent color,
background, hide when paused, and a switch per element. Position and scale come from Move Elements.

- **Source: Web API** needs your own Spotify app: create one at developer.spotify.com, add the redirect URI the mod
  prints on **Log In** (`http://127.0.0.1:8888/callback` by default), paste its Client ID, then press **Log In** and
  finish in the browser. Since February 2026 Spotify's Development Mode apps need the app owner to have Premium and
  allow 5 users, which is why the mod cannot ship a shared app. Playback controls (play, pause, skip, seek,
  shuffle, repeat, volume) need Premium; without it the HUD shows "Premium needed for controls".
- **Browser Playback** (off by default, Windows source) also reads a browser's media when no Spotify app is
  playing, for the web player. Windows does not say which site plays, so only media with an album name counts.
- **Source: Windows** reads the Windows media controls through a hidden PowerShell process: no login and no
  Premium, but only play/pause, skip and seeking on the progress bar; Like, Add to Favorite Songs, Shuffle, Repeat, Volume and Restart are greyed out. The cover is
  retried each second until Spotify provides it, and when Windows reports no song length the time shows only the
  elapsed part.
  **Auto** uses the Web API when logged in, else Windows, and sends play/pause/skip through Windows when the Web
  API refuses them.
- **Custom buttons:** Like/Unlike (Liked Songs), Add to Favorite Songs (saves the song to Liked Songs, never removes it;
  shows `Fav*` once saved), Shuffle, Repeat, Volume -/+, Restart Song, Open in Spotify, Block
  Artist (mod) and Block Song (mod). Spotify has no API to remove a song from your taste profile or to stop
  recommending an artist or song. The block buttons keep a list in this mod and skip matching songs when they
  start; Spotify itself is not changed. **Clear Blocklist** empties it.

Data: `config/geileraddons/spotify-token.json` (login, never logged) and `spotify-blocklist.json`.

### Friends Autofill (General settings)

**Friends Autofill** is not a module: it is always on, with a switch in General settings (gear icon, **Autofill**
group, on by default; unreleased). It adds your Hypixel friends to the Tab suggestions of commands that
take a player name: `/msg`, `/w`, `/tell`, `/visit`, `/pv`, `/boop`, `/trade`, `/invite`, `/ah`, `/p <name>`,
`/p invite|transfer|kick|promote|demote`, `/f add|remove`. The server's own suggestions stay; friends are merged in.
It learns names from `/fl` pages (run `/fl` and flip the pages once), `You are now friends with`, `Friend > Name
joined.` and drops names on `You removed ... from your friends list!`. **Clear Friends** forgets them all.
Data: `config/geileraddons/friends.json` (names only).

### Discord Chat (Miscellaneous)

**Discord Chat** reads and writes the Discord server's channels inside the game. Open it with the **Discord** button
in the top right of the chat screen (setting **Chat Button**; mouse only, so the arrow keys and Enter stay with the chat box) or `/ga discord`. Channels are on the left: every text
and announcement channel a normal member can see, plus forums (marked `»`), grouped by category. Read-only channels
(such as announcements) show messages but no input. A forum lists its posts, newest activity first; click one to read
and reply, or **New Post** to start one (type the title, Enter, then the first message). Mentions show names
(`@name`, `@role`, `#channel`, dates) and emoji show as images, Discord's custom emoji included. Messages refresh every **Refresh Seconds** (default 3) while the screen is open; scroll up
for older ones. Click an image to open it in the browser.

- **Sending:** type and press Enter. Your message shows in Discord under your Minecraft name with your skin face
  (through a webhook named `GeilerAddons Bridge`, so Discord marks it `APP`). `@everyone`, role and user mentions are
  sent as plain text and never ping.
- **Emoji:** type Discord's shortcodes, such as `:v:` (✌️), `:joy:` or `:flag_de:`; they turn into emoji when sent.
  Typing `:` and two letters opens suggestions (Up/Down, Tab or Enter picks one, Esc hides them). **Emoji** opens a
  picker with search, the server's own emoji and Discord's categories. Skin tones work by name (`:thumbsup_tone3:`).
- **Attachments:** Ctrl+V pastes a copied image (Snipping Tool, Print Screen) or a file copied in Explorer, **Shots** picks one of your latest
  screenshots, **File** opens a file dialog, and files dropped on the window are attached. Up to 10 files and 10 MB
  per message; click a file chip to remove it.
- **Voice input** (unreleased): **Mic** records your microphone (click **Stop**, 60 seconds at most), turns it into
  text with [whisper.cpp](https://github.com/ggml-org/whisper.cpp) on your PC and puts it in the message box. It never
  sends by itself, and the recording is deleted right after. Set it up in the Discord Chat screen's **Settings** (or the
  module settings):
  - **Detect Whisper** looks at the linked paths, the install folder and your PATH, and links what it finds.
  - **Install Whisper** (Windows x64, click twice) downloads whisper.cpp from github.com and the `ggml-base` model from
    huggingface.co (about 157 MB together), checks both against fixed SHA-256 hashes, puts them in
    `%USERPROFILE%\.geileraddons\whisper` (shared by all your game instances) and links them. Nothing is downloaded
    without these two clicks.
  - Or install it yourself and use **Choose Whisper Program** and **Choose Whisper Model**.

  **Voice Language** is `auto` or a code such as `en`. The screen's buttons carry emoji icons; the message bar shows
  only the icon, with its name on hover.
- **Setup (server owner):** create an application and bot at discord.com/developers, turn on **Message Content
  Intent** (without it other people's messages arrive empty), and invite the bot with only View Channels, Read Message
  History, Send Messages, Attach Files and Manage Webhooks. Give the bot token to trusted players only.
- **Setup (player):** open the screen, **Settings**, paste the token, **Save**, then **Test**. The Server ID defaults to
  the GeilerAddons server.
- **Risk:** anyone who has the token controls the bot and can post under any name. If it leaks, reset it in the
  developer portal and hand out the new one.

Data: `config/geileraddons/discord-token.json` (token and server ID; never logged, not part of config profiles or
exports). Emoji images are Twemoji (CC-BY 4.0), loaded from jsDelivr; the shortcode table (`geileraddons/discord-emoji.json`,
5,940 names) comes from the MIT-licensed discord_emoji project, licence in `geileraddons/discord-emoji.LICENSE.txt`. Not verified in a live client yet.

### Crimson Isle helpers (Combat and Miscellaneous)

All three are off by default and run only on the Crimson Isle. Ashfang Helper and Matriarch Helper are in **Combat**,
Reputation Helper in the **Crimson Isle** group of **Miscellaneous**. Unreleased and not yet
verified on Hypixel.

- **Ashfang Helper** (every switch off): boxes Ashfang's blazes by type, marks **Gravity Orbs** and **Blazing Souls**
  with a distance label, can hide the fight's particles, full-health blaze names and damage numbers, and shows two
  movable timers: **Freeze Cooldown** after a Cryogenic Blast hit and **Reset Time** until the next blaze reset.
- **Matriarch Helper**: in the Belly of the Beast, highlights Heavy Pearls and draws a line through them, lowest first
  (or **Order By Shortest Distance**) and on to the exit (**Simple Line** stops at the last pearl).
- **Reputation Helper**: a movable list of today's faction quests, minibosses and Kuudra tiers. It reads the
  **Faction Quests** and **Reputation** tab widgets (enable both with `/tab`), the Town Board menus, kill and quest
  chat lines, trophy fish catches and your inventory for fetch quests. **Hide Completed** (on), **Show List Only While
  Hotkey Is Held** (off), **Show Locations** (Always, Only With Hotkey by default, Never) for quest markers, and the
  Dojo test of an accepted quest is marked in the Challenges menu. Rescue mission: open the Rescue page on the Town
  Board so the tier is known; **Path To The Rescue Agent** and **Show The Hostage Course** draw the way (**Path
  Variant** for Barbarian S tier, **Look Ahead**, **Rainbow Color** or **Single Color**). There is no course for Mage S
  tier. **Background** turns the list's box off. **Reset Daily Data** forgets the day. Data: `config/geileraddons/crimson-reputation.json`, per profile. Quest
  data is downloaded from a public list on GitHub.

### Video Panel (Visual)

Off by default. A movable HUD panel that plays a video file from your PC, muted and looped. You need
[ffmpeg](https://ffmpeg.org) installed: it is found on your PATH, or pick it with **Choose ffmpeg Program** (**Use
ffmpeg From PATH** undoes that). **Choose Video File** picks the video; **Panel Width** and **Quality** (Low, Medium,
High) set size and sharpness; **Background** turns the box around it off. The chosen paths stay in `config/geileraddons/local-paths.json`, which is never exported
or synced. The mod downloads nothing.

### Account Switcher (Miscellaneous)

Off by default. Shows the signed-in account (face and name) in the top left of the title and multiplayer screens. Click it
to list the other Microsoft accounts of the launcher that started the game; click one to switch to it, or anywhere else to
close the list (the wheel scrolls a long one). It works with launchers that keep an `accounts.json` beside an `instances`
folder, and looks only above this game's own folder. The file is read when the list opens and never written; only each
account's name, id, game login token and expiry are read (the Microsoft refresh token is skipped), and nothing is stored,
logged or kept after the list closes. An expired account is greyed out: open the launcher to refresh it. Switching only
works outside a world. Anyone who can run mods on your PC can read such files; only enable this if you want the mod to.

### Session Login (Miscellaneous)

Off by default. Signs the game in from a pasted session token, with or without Account Switcher; both use the same
`SessionSwitcher`. **Never share your token: whoever has it can use your account.**

- While the module is on, `account/SessionButton.kt` adds a **Session** button to the title screen's top-right corner,
  which opens the screen below (added once per title screen).
- `gui/SessionScreen.kt` is that screen. **Fetch token** copies the current account's token to the clipboard and shows
  its first characters and, decoded from the token, when it expires. **Login** signs the game into the account the
  pasted token belongs to ("Logged in as <name>"); a rejected token shows a red notice and keeps what you typed.
- `account/TokenLogin.kt` does the work: it looks the token up at Mojang off the render thread, decodes the JWT expiry,
  builds the account and hands it to `SessionSwitcher` on the client thread (`account/TokenLoginChecks.java` covers the
  pure decode helpers). The swap is in memory only — no refresh token is kept, a restart restores the launcher's
  account, and the token is never stored, logged or shown in full. Anyone who can run mods on your PC can read a token
  you paste here.

### Config Sync (Miscellaneous)

**Config Sync** keeps this mod's settings, and any other files of the instance you pick, in one secret GitHub Gist,
for players who move between PCs. At launch the mod downloads the Gist before any mod (this one or others) reads its
settings; when the game closes it uploads the picked files if anything changed. The local files stay and are used
whenever GitHub cannot be reached.

- **Connect**: copy a GitHub token, then click Connect. The mod reads the token from the clipboard, checks it with
  GitHub and saves it in `%USERPROFILE%\.geileraddons\config-sync.json`, outside the synced folder. Connect turns the
  module on. A classic token needs the `gist` scope; a fine-grained token needs the account permission
  **Gists: Read and write**.
- **Choose Folders**: a folder browser of the Minecraft instance folder. Each file and folder has a tick box; ticking a
  folder syncs everything in it, also files added later. Open a folder (click its name) to untick single files or
  subfolders; its box then shows a dash. By default only `config/geileraddons` is ticked, and it can be unticked too.
  The footer counts the ticked files and their size against the Gist limit (7 MB zipped). **Save** keeps the choice;
  **Cancel** or Escape drops it. The choice travels with the backup, so a new PC picks it up with the token.
- **Status**: whether sync is connected, the Gist ID, whether uploads are on this session, and the last result.
- **Upload Now**: upload at once instead of at close.
- **Download Next Launch**: the next start replaces this PC's settings with the GitHub copy; uploads stop until then.
- **Disconnect**: removes the token from this PC and turns the module off. The Gist stays on GitHub.
- Turning the module off stops uploads and the launch download.
- A status box under the buttons shows what sync is doing: `Checking GitHub…`, `Reading config files…`, `Packing…`,
  `Uploading 412 / 1203 KB (34%)` with a progress bar, `Sent; waiting for GitHub…`, then the last result or
  `Failed: <reason>`. The bar counts bytes leaving the PC; the launch download happens before the menu exists, so
  its result shows there afterwards.

Rules:

- Only one copy is kept: each upload replaces the Gist's files. The Gist is found by its description
  `GeilerAddons Config Sync`, so a new PC needs only the token.
- At launch, the GitHub copy wins when it changed since this PC last synced. The replaced local files are saved to
  `%USERPROFILE%\.geileraddons\config-sync-backup.zip` first.
- If GitHub cannot be reached at launch, or holds a newer copy that this session has not loaded, nothing is uploaded
  this session, so an out-of-date PC never overwrites the backup.
- A copy saved by a newer GeilerAddons version is not loaded; update the mod first.
- Never uploaded, even when ticked: the folders `mods`, `saves`, `logs`, `crash-reports`, `screenshots`, `versions`,
  `libraries`, `assets`, `natives`, `.fabric`, `debug`, `downloads`, `backups` and `.git` (greyed out as
  `never synced`); any file with `token`, `secret`, `password`, `credential`, `session` or `account` in its name (logins
  of this and other mods); programs and scripts (`.jar`, `.exe`, `.dll`, `.bat`, `.cmd`, `.ps1`, `.sh`, `.vbs`);
  this mod's `exports/`, `captures/`, item list and NEU caches, shard price history and player presentation cache;
  `config.json.*` backups and temp files.
- Files deleted on one PC are not deleted on the other.
- A mod that writes its settings after the game starts closing is caught at the next close.
- Backups made before the folder browser load into `config/geileraddons` as before; the next close uploads them in the
  new layout.
- Launch waits at most 6 seconds for GitHub, closing at most 8 seconds.

### Bazaar order alerts

**Bazaar** (Miscellaneous, off by default) watches your bazaar buy orders and sell offers. When another player
outbids one (a higher buy order, or a cheaper sell offer), or places an order at exactly your price (matched), you
get a title (`Outbid!` or `Matched`, with the item, how many coins you are behind, and how many items in how many
orders are priced better than yours, for example `+0.1 coins, 253x in 1 order`), a ping and a chat line. A small
movable panel (`Bazaar`) lists only the orders that are outbid or matched and hides when none are.

- Orders are picked up from the Bazaar chat lines when you place, fill, claim, cancel or flip them. Opening
  **Your Bazaar Orders** (or Co-op Bazaar Orders) replaces the list with exactly what the menu shows, so open it once
  after enabling the module, after a restart on another PC, or when the panel looks wrong.
- The order book comes from Hypixel's public bazaar data, fetched every **Refresh (s)** seconds (20 to 120, default
  20) while you have open orders. Hypixel updates it about every 20 seconds, so an alert can come up to about 40
  seconds after the other order was placed.
- A price from the chat line is the total divided by the amount, so it is treated as accurate to about a coin over the
  amount until the orders menu gives the exact price.
- **Show All Orders** (off by default) lists every order on the panel with how many were sold or bought so far
  (`12/873`): outbid in red, filled in green, still open (or matched) in yellow, expired in grey. Up to 10 rows.
  Hypixel sends no message for a partial fill. The count updates from the orders menu, a claim, the filled
  message, and the public order book when yours is the only order at its (menu-confirmed) price.
- **Highlight Outbid In Orders Menu** (on by default) puts a red box on every outbid order while Your Bazaar Orders
  (or Co-op Bazaar Orders) is open. It shows once the prices for those orders have loaded.
- Settings: **Refresh (s)**, **Show Outbid Amount**, **Show All Orders**, **Title**, **Sound**, **Chat Message**, **Alert When Matched**, **Highlight Outbid In Orders Menu**.
- Shard orders get their bazaar id from the shard name. Expired orders and fully filled orders never alert.
- Each order alerts once when it gets worse; it alerts again only after it was fine in between. Filled orders never
  alert.
- Local data: `config/geileraddons/bazaar-orders.json` (your open orders: side, item, product id, price, amount, filled).

### Bazaar Volume

**Bazaar Volume** (Miscellaneous, off by default) turns the glass pane above the product on a bazaar product page
(slot 4, above the item) into a sign. Hover it to see how many units are insta-bought and insta-sold per day and
per week. The numbers come from Hypixel's public bazaar data (the rolling 7-day totals); per day is the 7-day total
divided by 7, because Hypixel sends no day-by-day history. They load up to about 20 seconds after you open the
first product and refresh every 2 minutes while a product page is open. Only the open product's numbers are kept;
nothing is fetched at launch or before you open a product page. Enchanted books and shards carry no item id in the
Bazaar menu, so their id comes from the name (`Sharpness VII` is `ENCHANTMENT_SHARPNESS_7`); when no id or no data is
found, the sign says so. The sign is drawn only on your screen; the
real slot stays a glass pane. With Fancy Auction House skinning the Bazaar, the product page is drawn by the skin and
the sign does not show.

### Bazaar Buy Presets and the lucky wheel

Neither has been verified in a live client yet.

**Bazaar Buy Presets** (Miscellaneous, off by default) adds amount buttons beside the Bazaar's buy amount sign. A
button only writes the number onto the sign; you press **Done** yourself, and the mod sends nothing. **Amounts**
(default `64, 160, Max`, up to five) is a comma-separated list. **Max** is the per-order limit read from the menu
before the sign (256 for unstackable items, otherwise usually 71,680) and is hidden when that limit is unknown.
Numbers above a known limit are hidden. Sell and price signs get no buttons.

**`/ga spin`** opens a lucky wheel. Add up to 24 entries and edit each name and chance on the same screen. The
chances always add up to 100%: a new entry gets an equal share, and changing or removing one rescales the others in
proportion. Click the wheel to spin; the winner is drawn by chance first and the wheel then lands on it. **Style**
switches between **Pastel** and **Click GUI** colors. Entries are saved in `config/geileraddons/spin-wheel.json`.

### Mod-ideas batch (enderman sounds, rare mobs, lootshare, Cata runs, equipment, simulators)

All new modules are off by default and have not been verified in a live client yet.

**Mute Enderman Sounds** (Miscellaneous) has one switch per sound: **Mute Ambient**, **Mute Scream** and **Mute
Stare** (on), **Mute Teleport**, **Mute Hurt** and **Mute Death** (off). Item teleports can use the same sound as
enderman teleports. The folded **Islands** list chooses where it applies (all on). Where the island is unknown,
the sounds are muted.

**Sound Hider** (Miscellaneous, off by default, unreleased) changes any sound you pick. **Add Sound** opens a searchable
browser of every sound with **Recent** (the last 20 sounds played) on top; click a sound to add it (muted at first).
Each sound is a row under **Sounds** with **Mute**, **Volume (%)** (0 to 200) and **Remove Sound**. The game's audio
caps every sound at full volume, so above 100% a sound gets louder only if it was quieter than full. The list is saved
with the module settings.

**Spirit Bear** (Dungeons) is a movable HUD line for the Floor 4 and Master 4 boss. It counts the lamps that light
as mobs die (`Bear: 7/30` in M4, `/25` in F4), counts down the 3.4 second spawn after the last lamp, then shows
`Alive!`.

**Rare Mob Highlighter** (Combat) boxes preset mobs on their own island, with a switch and colour for each:
Zealot, Special Zealot (holds an End Portal Frame), Endstone Protector and Ender Dragon (The End); Arachne and
Arachne's Brood (Spider's Den); Ashfang, Barbarian Duke X, Mage Outlaw, Magma Boss, Bladesoul and Vanquisher
(Crimson Isle); Minos Inquisitor, King Minos, Manticore and Sphinx (Hub); Scatha (Crystal Hollows). Options:
**Tracer**, **World Label** (name and distance), **Screen Title**, **Sound** and **Send Party Chat Message** (off;
sends the mob and its coordinates, at most once per mob and once every 10 seconds, only in a party). Zealot and
Arachne's Brood are common: they get a box but no title, sound or message. Special Zealot, Vanquisher, Scatha and
the four Diana mobs alert only when Hypixel's own spawn line for you arrives within 10 seconds of the sighting (for
example `A special Zealot has spawned nearby!` or `You dug out a Minos Inquisitor!`); other players' copies are still
boxed but stay quiet.

**Cocoon Alert** (Combat, off by default, unreleased, not yet checked on Hypixel) has three switches, all on:
**Slayer Boss Warning** (title and sound when you cocoon your Slayer boss), **Sea Creature Warning** (title, chat line and
sound when you cocoon a rare sea creature) and **Cocoon Overlay** (mob name and a countdown of about 6.4 s to the hatch,
red to green, over each cocoon once you have had it in plain sight within 32 blocks; off in the Rift).

**Legion Display** (Combat) shows HUD rows for Legion (real players within 30 blocks, up to 20) and Bobbin'
Time (fishing bobbers within 30 blocks, up to 5) with the bonus your armor levels give. **Only Show A Row While You
Wear The Enchant** (on) and **Range Sphere** (off), a 30 block sphere around you. **Fill** (off) adds a faint fill;
without it only the lines that show the shape are drawn.

**Lootshare Range** (Combat) draws the 30 block lootshare sphere around the Rare Mob Highlighter's chosen
uncommon mobs (the highlighter itself can stay off) and around rare sea creatures. The sphere turns green while you
are inside, and has the same **Fill** switch. A label shows `Lootshare: hit` once the client saw you damage the mob, otherwise `not hit`. It never
says that you qualify for the loot; arrow and magic hits may be missed.

**`/ga cata [level] [name]`** prints the Catacombs XP needed (default: your next level, levels past 50 included)
and the S+ runs needed on every floor and Master floor, with the XP of the next run. It reads the profile for the
Catacombs Expert Ring (carried or in the accessory bag), the highest Hecatomb on your items (assumes you wear it),
the Catacombs Explorer shard, floor completions and today's remaining daily bonus runs, and the public election
data for a mayor XP bonus. The answer lists what was applied, what you do not own and what could not be detected
(the global dungeon XP boost is never applied). Hypixel publishes no formula, so treat the result as an estimate.
The lookup uses the same profile service as `/ga dstats`.

**Equipment In Inventory** (Miscellaneous) puts necklace, cloak, belt and gloves into your inventory, right of your
player model and in line with your armor. They take the offhand slot's place; the offhand moves one slot right (and
the recipe book button a little further). The column has no background of its own, only the Item Rarity Backgrounds
color when that module is on. Hypixel only sends equipment inside its own menu, so open `/equipment` once; the items
are then remembered per account and SkyBlock profile (the Rift separately) in `config/geileraddons/equipment/`.
Clicking the column runs `/stats`.

**Device Simulator** (Dungeons) practices i4 and Simon Says.

1. Stand where you want to practice, face where the wall should be and run `/ga sim setpos`. The spot is saved per
   singleplayer world, and one for your island.
2. Run `/ga sim ss [ping]` or `/ga sim i4 [ping]`. Ping is 0 to 1000 ms. Without a number the sim uses
   **Artificial Ping (ms)** (0 to 300, default 0), which delays every click result in both sims.
3. `/ga sim stop` ends it. Finishing, leaving the area, changing world, disconnecting, turning the module off or
   standing on a sim block also ends it and removes the blocks.

It works in singleplayer. **Use On Hypixel** (off) also allows your own Private Island, never a guest island. The
blocks exist only on your client. Simon Says only replaces air; the i4 wall may cover ground and other plain blocks
(never chests or other blocks with contents) and puts them back. If something is in the way, the sim refuses to start. While
a sim runs, your clicks, mining, swings, drops and attacks are not sent to the server. Do not stand on the sim
blocks. Mods on Hypixel are used at your own risk, and this island mode has not been tested live.

- **Simon Says:** four rounds with the device's tick timing. The start button toggles start and reset, so pressing
  it three times quickly gives the skip, as on Floor 7.
- **i4:** stand on the gold plate. The wall is placed exactly as on Floor 7 (bottom row one block below your feet,
  15 blocks ahead). The bow is simulated: left or right click shoots; a click inside the cooldown fires when it ends.
  Arrows move 3 blocks a tick and fall like Hypixel's. A Terminator shot is a main arrow plus side arrows 5.5 degrees
  out that leave one tick later from half a block lower. **Shoot Three Arrows Like A Terminator** (on) and **Shot
  Cooldown (Ticks)** (5 with Terror armor, 7 without). The next target lights on a 10 tick grid and leaving the plate
  resets the run.
- **i4 Boss** (both on): **Goldor Death Tick** shows the 3 second Goldor death tick on the Tick Timers Goldor HUD
  (needs Tick Timers and its Goldor Hud on). **Mask Proc Alert** makes the first three death ticks proc Bonzo, Spirit
  and Phoenix through Invincibility Timers (its sound and alert, never its party message, and never Auto Mask). You
  never take damage or die.
- **Auto Restart** (off): after a finished run, and after a wrong Simon Says button, the sim restarts by itself. Every
  start then waits for a 3, 2, 1 countdown on screen. The sim blocks already stand during the countdown, so you can
  line up your camera; clicks do nothing until Go. `/ga sim stop` cancels it.

Times are shown after each run and personal bests are saved in `config/geileraddons/device-sim-personal-bests.json`.
Turn on **i4 helper** or **Simon Says** to use that solver inside its simulator. The Simon Says solver sends no party
messages from the simulator.

**New defaults.** New players start with updated HUD positions and module settings. Which modules are enabled, the
menu theme and automation or chat settings keep their old defaults. An existing config is never changed;
resetting to defaults uses the new values.

### Mod-ideas batch 2 (secret hitboxes, map split, hunting methods, scoreboard and item animations)

All new parts are off by default and have not been checked in a live client yet.

**Bigger Secret Hitboxes** (Dungeons) makes dungeon secrets easier to click: **Levers**, **Chests**, **Wither
Essence** and **Redstone Key** skulls get a full block hitbox, and **Buttons** fill the face they sit on but keep
their depth, so they do not reach further out. Only aiming and clicking change; you walk into the blocks exactly as
before. The block outline (selection box) shows the enlarged hitbox, so you see what a click hits. Only inside dungeons. A skull is matched by its profile id, or by
the profile id inside its texture when Hypixel sends the head without one.

**Map Auto Split** (Dungeons) needs **Dungeon Map**. It dims the rooms other classes do, so the map shows your job in a
run without duplicate classes. Mage, Archer and Healer rush blood together; Mage takes the first room outside blood
and then stays in blood (both are shown for Mage only). Berserk and Tank clear from the entrance; Archer and Healer
leap to the free parts of the map (Archer to the part farthest from the entrance, Healer to the part farthest from
both). Work is counted in seconds: 2 per secret, 3 per room cell for the mobs, plus 0.6 times the
puzzle's solve time (Ice Fill 20, Teleport Maze 10, Creeper Beams 15, Tic Tac Toe 10, Water Board 25, Boulder 20,
Three Weirdos 5, Higher or Lower Blaze 20, Quiz 30, Ice Path 15, Bomb Defuse 20, other puzzles 15), 5 for a trap and
3 for a miniboss; a room not identified yet counts 2 secrets per cell. Archer and Healer also count 15 seconds of
blood rush. The map's doors link rooms (rooms that only share a wall are not linked). Each class grows an area from
its start, then rooms move between classes until all four clearers have about the same time. A class's rooms
always stay in one area: each of its rooms is next door to another of its rooms or at most one room away (the
entrance, blood and Mage room join areas, since everyone walks through them). A group reached through one other
room counts 21 seconds and each grid cell of spread 10 seconds, so compact areas come before perfectly even work. Berserk and Tank then share the
heaviest pair of rooms where their areas meet (each counts half). On uneven maps one class can end up with
clearly more work than another. Every grid cell no known room covers counts
as a typical room nobody has seen yet, so the split leaves room for it. A room no known door leads to yet is
nobody's job until one does. Once blood is on the map, no unseen cells are left and every clearer has
rooms, the split is kept for the run instead of redrawing as rooms change. The split uses only the
map, so every player sees the same one, and two players of one class see the same rooms. Rooms you share (where Berserk's and
Tank's areas meet) get one outline around the whole room per class colour (**Shared Room Borders**). **Dim Other Rooms** sets how
dark the other rooms get; a room darkens as one piece, the gaps between its cells included. **Hide Other Rooms** (off
by default) leaves the other classes' rooms off the map entirely: no cells, doors (also none pointing into them),
question marks or room text. **Class Borders** (off by default) draws one outline per class around the rooms that
class does, in the class colour, so the whole split is visible at once; shared rooms get the stacked per-class border.
With Class Borders on, other rooms are not dimmed, so puzzle, trap and fairy colours stay readable. Rooms found in loaded chunks count even when the map does not show them. Until blood is on the map, the unseen
cell farthest from the entrance is taken as blood (the dungeon size comes from the floor), so the split works on a
partly loaded or legal map. **Reveal Unopened Rooms** gives the full split from the start. Your class comes from the party data
or, solo, from the tab list.

**Hunting Methods** (Hunting) has its own screen, opened with `/ga hunting` (or `/ga hunt`), `/ga hunting <fortune>`
(sets Hunting Fortune first) or **Open Hunting Methods**; it has no Click GUI toolbar button. Every huntable
shard is a row with its item icon: coins per hour after bazaar tax, lost per hour against the best one, sell offer,
insta-sell, 3-day and 7-day averages, kills per hour and shards per kill. Click a column header to sort (again to flip),
type in the search box to filter by shard, mob or place, set **Hunting Fortune** (100 fortune doubles the shards) and
pick **Sell Offer** or **Insta-Sell** at the top. Click a **Kills/h** or **Shards/kill** cell to type your rate; Enter
or a click elsewhere saves it to `config/geileraddons/hunting-methods.json`, Esc cancels. The list starts empty:
**+ Add shard** opens a picker with a search box over every hunting shard (from the NEU attribute list); a click adds
it with no rate yet. Right click a row to remove it. Shards you get the same way (for example the three Tiki shards) can be grouped: click
their names to select them, then **Group (n)** at the top. The group gets a header row with the combined coins per hour,
and it is ranked (and compared in Lost/h) as one unit; its members are listed under it. Click the header's **Kills/h**
to type the group's total kills per hour: members without their own rate split what is left after the members that
have one, evenly (shown as `~n`). A member's own rate always wins. A new group is named after its mobs; click the
header's name to rename it (Enter saves, up to 64 characters), and the Hunting Profit Tracker shows that name.
Right click a group header to ungroup; removing
members down to one dissolves the group. Groups are saved in `hunting-methods.json` (`groups`, and `group` per shard).
A file from before this change (every Critter Safari shard) is
emptied once on load. Shards can still be added in the file by bazaar id (`SHARD_...`), then **Reload file**. Prices come from Hypixel's order book; while that is not loaded, the Bazaar data Price Display uses fills in
(the status then says `bazaar data`). Icons are the shard heads from the Item List. Shards without a rate or a price
show `—` and sort last. Hover a shard name for its mob and place. Hypixel gives
no price history, so the averages use the prices this client saw on each day while the module was on
(`shard-price-history.json`, 8 days).

**Shard Fusion** (Hunting) has its own screen, opened with `/ga fusion` (or `/ga fuse`) or **Open Shard Fusion**. It
ranks shard fusion routes of 1 to 5 fusion actions by profit from the live bazaar order books, using the bundled
recipe list. It only shows information: it clicks, buys and sends nothing. Pick how inputs are bought and the output
is sold at the top (**Buy Order → Sell Offer**, **Insta Buy → Sell Offer**, **Insta Buy → Insta Sell**, **Buy Order →
Insta Sell**). Insta prices walk down the visible order book, so several units cost what the book really asks, and a
shard used twice in a route is priced at its combined amount. Filter by an input shard (only routes that use it) or an
output shard, by the number of fusion actions (**Any**, 1 to 5), and turn on **Crocodile X** to count its 20% chance
to double reptile yields. **Tax %** (default 1.25) comes off every sale; **s/fusion** (default 10) is your pace, and
Profit/h is the slowest of your pace, the inputs' buy volume and the output's 7-day sales. Each output shard is one
row with its best route for the sort in use (click **Profit**, **Profit/h**, **Profit %** or **Sales/7d**); the ▸
arrow opens its other routes, one per number of fusion actions, ranked the same way. Hover a shard name for its recipe.
Click a route to see it on the right: type a **Target amount** to get the shopping list and numbered fusion order for
that many shards. The list is repriced and an input is swapped for a fusion where that is cheaper (shown as **Saves**).
**Copy route** puts the list on the clipboard. **Pin to HUD** shows the same list and fusion order on a movable
**Shard Fusion** HUD panel (place it in the HUD editor) as priced when you pinned it, and turns the module on if it is
off; **Unpin HUD** or `/ga fusion unpin` removes it. The pin lasts until the game restarts. Mode, sort, action filter, Crocodile X, tax and pace are saved; the
searches and target reset when the game restarts. Prices come from the same Hypixel request Hunting Methods uses,
reading every shard's full book while the screen is open. Icons are the shard heads from the Item List. Recipe data:
SkyShards (MIT), shipped with its licence in `geileraddons/fusion/`.

**Fusion Keybinds** (Hunting, off by default): **Repeat Fusion** repeats the previous fusion when pressed in a Fusion
Box menu, **Confirm Fusion** confirms it in the Confirm Fusion menu. One click per key press. Both keys start
unbound and must differ: setting one to the other's key clears it again with a chat warning.

**Animations** pull-out (group **Pull-Out**): **Pull-Out Style** Vanilla, Rise (comes up from below), Spin (turns in),
Pop (grows in) or Swing In (swings in from the side), and **Pull-Out Speed**. It plays on the main hand when you
switch hotbar slots. A style other than Vanilla replaces vanilla's lower-and-raise.

### Mod-ideas batch 3 (Profile Viewer, Custom Party Finder, Fancy Auction House)

All three are off by default and have not been checked in a live client yet.

**Profile Viewer** (Miscellaneous): `/pv [player]` (or `/ga pv [player]`, which works even with the module off) opens a
player's SkyBlock profiles. While the module is off, `/pv` is sent to the server as a plain command packet. Tabs along the top:
**Basic Info** (the player's 3D model, drag to turn it; profile and game mode, SkyBlock level in Hypixel's colour for
its band of 40, skill average, purse, bank, networth, fairy souls and every skill including Hunting with a progress
bar; hover a skill for total XP and XP to the next level, hover networth for the total, the value without soulbound
items and that value in euro at the live Booster Cookie price: 325 gems per cookie, 675 gems for 4.99 EUR),
**Dungeons** (Catacombs, hover for Catacombs XP and the XP of all classes; secrets and secrets per run, each class,
and completions and fastest S+ per floor F0 to F7 for normal and Master Mode; each class shows its progress to the
next level in percent and the XP still needed, hover for XP into the level), **Inventories** (inventory, armor and
equipment, the accessory bag in pages of five rows with arrows, personal vault, potion and fishing bag, quiver, sack
of sacks, and the **Ender Chest** and **Backpacks** as titled cards like the Storage Overlay, centred, with a filter
box that greys out other items), **Wardrobe and Loadouts** (every wardrobe armor set and
equipment set as a column, and each named loadout with its armor, equipment, pet and power stone; from the profile's
`loadout` data, older `wardrobe_contents` still read), **Collections** (one tab per collection category with
co-op totals, the tier and amount; hover for each co-op member's share and the next tier), **Pets** (filter box, scroll
bar; every scroll bar in the viewer can be clicked and dragged), **Mining** (Heart of the Mountain tier 1 to 10 and progress, Core of the Mountain, free and total tokens, pickaxe
ability, mithril, gemstone and glacite powder, nucleus runs and crystals two per line, fossils, fossil dust,
mineshafts and corpses, and the perk tree drawn as Hypixel draws it: Core a redstone block, the selected ability an
emerald block, other abilities coal blocks, maxed perks diamonds, started perks emeralds with their level, locked
perks coal), **Foraging** (Heart of the Forest tier 1 to 8 with the same details and tree, Forest and Desert
Whispers now and ever, Hina chapter of 7, fish family of 38, fig and mangrove tree gifts), **Hunting and Attributes**
(Hunting level, shards owned, each attribute with its shard's own item, level and maximum, in a scrolling list with a
scroll bar; hover for syphoned and owned shards; the filter box searches attribute and shard names, locked ones
included), **Farming** (level with the profile's own cap, Jacob's
contests, cap and Double Drops perks, medals, personal bests as short numbers coloured by the best medal won for that
crop, hover for the exact count, and the Garden next to it; any line cut to fit shows in full on hover), **Fishing**
(items fished, treasures, sea creature kills, and every trophy fish and the 12 trophy frogs with a tick per tier
caught, each with its item; hover a trophy fish for its count per tier), **Crimson Isle** (faction, both
reputations, Matriarch pearls, Kuudra runs per tier, each Dojo test with its grade, total points and belt), **Rift**
(motes, lifetime motes, visits, Enigma souls, Montezuma cats, timecharms, Wither eyes, Grubber stacks), **Slayers**,
**Bestiary** (milestone, tiers and maxed mobs per island, hover for every mob), **Minions** (highest crafted tier of
every minion and unique crafts, co-op members included), **Missing Accessories** (the next upgrade of accessories you
own and the accessories you have none of, cheapest lowest BIN first), the Garden part of **Farming** (level,
plots, visitors served and unique visitors, composter upgrades, every crop's milestone, upgrade and amount collected),
**Museum** (value, appraisal,
donations per category with a bar, hover for the missing items cheapest first, special items) and **Misc** (essence,
kills and deaths, Chocolate Factory).

Garden and Museum come from the SkyBlockPV backend, because the profile proxy does not serve them. It signs in the way
a server checks you when you join: your game tells Mojang's session server that you joined a random server id (your
access token goes only to Mojang, as on every server join), then the backend receives only your player name and that
id and asks Mojang. The backend token it returns stays in memory for the session. Nothing is sent before you open the
Garden or Museum tab (or Basic Info, which loads the museum for the networth); the backend sees your name, your IP address and the profiles you look up. Turn off **Garden and
Museum** in the module settings to never contact it. Bingo is not available: neither service serves it. Farming and taming levels stop at the profile's own cap (50 plus the Jacob's perk or the pets sacrificed).
Bestiary, minion, accessory, attribute and perk tree data come from the NotEnoughUpdates repository, downloaded once a
day to `config/geileraddons/neu-constants/`; Missing Accessories also needs the Item List data. Under the panel:
the profile picker, a name box with **View** to look up someone else, and a button that opens the player's page on
sky.shiiyu.moe (after a confirm). Hover an item for its full tooltip. Networth adds purse, profile bank, personal bank, the estimated value of every item (inventory, armor, wardrobe,
equipment, Ender Chest, backpacks, accessories, vault and bags), every pet (priced from the level 1, 100 and 200 prices
of its type and rarity, with skin, held item and candy), sacks, essence and, with **Garden and Museum** on, the museum
donations (borrowed items are counted once, where they are now). It needs Price Display's price data; it shows `needs
Price Display` otherwise. Hover it for the total, the value without soulbound items, each category and the euro value. Players who turned
their inventory API off show no items and no networth. Items the converter cannot read fall back to the Item List
icon with the item's own name and lore. Data comes from the same profile proxy as Party Finder Stats. A lookup is
kept for 30 seconds, so reopening `/pv` is instant; your own lookup skips the Mojang name step, and every item
container is read in the background as soon as a profile is chosen. A profile request that gets no answer is retried after 7 seconds, profiles are downloaded compressed, and `/pv` no longer waits behind queued Party Finder lookups. The frame and tabs show at once while the data
loads. Collection categories come from Hypixel's public collections resource and co-op member names from Mojang's
session server. Trophy frog tiers come from the profile's SkyBlock level tasks (`TROPHY_<FROG>_<TIER>`).

**Custom Party Finder** (Dungeons): replaces the Party Finder menu with a list of parties: leader, dungeon and floor,
note, requirements, the five member slots with class and level (colored like Party Finder Listings) and the classes
still open. Floors show as codes (`F7`, `M7`, `E`), also on the Catacombs Gate and floor
picker cards. Long names, notes and the red reason a party cannot be joined are cut to fit instead of overlapping, and
the header's floor and page give way to the buttons. Your own party is pinned on top. Click a party to join; parties you cannot join show the reason in red
and do nothing. The search box filters by leader, member, note or floor; the mouse wheel scrolls. Top buttons:
**Settings** (search settings), **Create** (or **De-list** while your party is listed), refresh, page arrows and
**Vanilla**, which shows the normal menu until it closes. **Member Stats** (on by default) loads each member's
Catacombs level and secrets when you hover their party. The header shows the floor being searched and the page; click
it to open Search Settings and pick another floor. Scrolling eases smoothly with a scroll bar, and scrolling past the
last party (or above the first) turns to the next (or previous) page. The menus around it (Catacombs Gate, Search
Settings, Select Floor and Type, Create Party, Dungeon Classes, Catacombs Profile, Dungeon Rules and Tips, and any
page whose Go Back leads to the Catacombs Gate or Party Finder) get a themed card view of the menu's own grid, with
**Vanilla** too. Kuudra's Party Finder is left alone.

**Fancy Auction House & Bazaar** (Visual): restyles the **Auctions Browser** (category rail, 6 by 4 listing cards with price and
time left as one decimal such as `5.9h`, search, reset, back, and the sort, rarity and BIN filter buttons showing only
the chosen option; page arrows; the mouse wheel and the up and down keys turn pages; a scroll bar beside the listings
shows where the page sits) and the **auction page** (big item, price lines, a Buy, Bid, Cancel or Collect button that is greyed
out when you cannot use it, and **Edit Bid** on bid auctions). **Highlight Cheap BIN** outlines BIN listings priced
under the 3-day average in green (needs Price Display's data). **Bazaar** (on by default) restyles the Bazaar's
category and product pages in the same style: a large category rail, product cards with short buy and sell prices
(`Buy 13.9k`, `Sell 13.4k`; the exact price is in the tooltip), and the bottom-row buttons with their item icon (in two
rows when they do not fit one). The panel grows with the screen. After a click the last page stays on screen until the
next one's items arrive, so nothing blinks out. Every other AH and Bazaar page (the Auction House main menu, Manage
Auctions and Bids, Bazaar orders and product groups, and the amount and confirm pages right after one) gets large
cards laid out over the menu's used columns and rows: items up to twice their size and names wrapped onto up to three
lines that end in "…" only when still too long. The Custom Party Finder's side pages use the same cards. The Bazaar amount and price signs and
the AH bid and search signs get a themed dialog in place of the sign (the vanilla sign is not drawn): you still
type into the sign and **Done** sends it; the AH search lists matching items from the Item List, and a click fills
in the name. Items in these screens, Party Finder, Hunting Methods, Profile Viewer, Chest Roll, Collection Tracker and
the item picker show the **Item Rarity Backgrounds** square when that module is on. Every control clicks the real menu slot (right
click works where Hypixel uses it), hovering shows the real tooltip, and **Vanilla** shows the normal menu until it
closes.

### Mod-ideas batch 4 (screenshot copy, cata in Profile Viewer, attribute costs, hunting profit, clickers)

All modules here are off by default and have not been checked in a live client yet.

**Screenshot Copy** (Miscellaneous): every screenshot (F2) is also put on the clipboard as an image, so Ctrl+V pastes
it into Discord or a browser. A chat line says whether it worked. Minecraft runs Java's desktop toolkit headless, so on
Windows the copy runs a short hidden PowerShell call; elsewhere it needs a non-headless toolkit.

**Profile Viewer, Dungeons page**: a **Cata target level** box sits at the top right. Type a level from 1 to 99 and
press Enter to see the `/ga cata` answer (XP needed, S+ runs per floor, boosts applied, missing and unknown) over the
floor table, built from the profile already loaded. Only the mayor bonus is read once per screen; clear the box to
hide the card.

**Attribute Menu Helper** (Hunting): in the Attribute Menu, each attribute's tooltip shows the shards and coins to the
next level (or to unlock) and to max. The shards left for the next level come from the item's "Syphon N shards" line;
later levels use the NEU levelling table. A panel left of the menu lists the cheapest attributes on the open page to
level up, to max and to unlock (**Rows Per List**, default 3). Coins use the instant-buy price (the lowest sell offer),
or buy orders when nobody sells. Shard prices refresh every two minutes while the module is on, so the numbers show
as soon as the menu opens.

**Hunting Box Value** (Hunting): in the Hunting Box, a panel left of the menu lists every shard on the open page with
how many you own and what they sell for, most valuable first, and the page total. Values are after the bazaar tax and
use instant sell (the highest buy order), or the lowest sell offer with **Sell Offer Prices**. Only the open page
counts; shards with no bazaar price say "no price" and add nothing.

**Hunting Profit Tracker** (Hunting) is one of the **Profit Trackers** described above. By default only shards added
in `/ga hunting` count; the header is the group (or mob) of the shard gained last.

**Hunting Axe Blocker** (Hunting, off by default): blocks right clicks with any item whose name contains
"Huntaxe", so they are never sent to the server. Turning the module on does not block yet: right click a Huntaxe in
your inventory to switch blocking on or off (a chat line says **BLOCKED** or **ALLOWED**; that click does nothing else).
It starts unblocked every time the game starts.

**Auto Clicker** (Combat): while **Hold Key** is down, clicks **Left Click**, **Right Click** or a
**Custom Key** at a random rate between **Min CPS** and **Max CPS** (default 9 to 12). Each gap varies by about 12% and
now and then a short pause is added, so the clicks never keep a fixed beat. It never clicks with a screen open.

**Trigger Bot** (Combat): left clicks while the crosshair is on a living mob, after a reaction
delay between **Reaction Min** and **Reaction Max** (default 120 to 220 ms), at the same random CPS model (default 8
to 11). Real players, yourself and armor stands are never targets. Skyblock creatures are player entities without an
account behind them, so they count as mobs, and so do invisible mobs (many Skyblock mobs are an invisible base entity
under their model). **Choose Mobs** opens a mob browser with every mob type: tick the ones it may click on; none
ticked means every mob. The ticks are stored in **Mobs**. Skyblock mobs built from player entities have no mob type of
their own, so they are only clicked while no mob is ticked. With a **Hold Key** set it only works while that key is
down; **Wait For Attack Cooldown** waits for a full swing.

Hypixel's rules forbid automated clicking; Auto Clicker and Trigger Bot can get an account punished.

### Mod-ideas batch 5 (menus, autofill, arm, mob health)

All unreleased. The General switches are on by default.

- **Enter Confirms Signs** (General, **Menus**): Enter closes a Hypixel input sign (amount, price, search) and sends it.
  Ordinary signs keep Enter as a new line. Not yet checked on Hypixel.
- **Quit To Desktop Button** (General, **Menus**): a **Quit to Desktop** button under the Esc menu closes the game with
  one click.
- **Pet Candy Number** (General, **Menus**): a pet that used Pet Candy shows the count in the top left of its slot.
- **Call Autofill** (General, **Autofill**): on SkyBlock, Tab after `/call` suggests Abiphone contact names. The list holds
  every known contact, not only the ones you own. Not yet checked on Hypixel.
- **Show Arm With Item** (Animations, off by default): your arm is drawn holding the main-hand item. The hand stays on
  the item through swings, drawing a bow, eating and pull-outs and is resized by **Scale**, so it can float. Blocks are
  held at their side. The arm is drawn over the item, so the hand is never hidden behind it. Not for maps, while using a
  spyglass or while invisible.
- **Damage Indicator** (Combat, off by default; replaces Mob Health Display): big floating name and health on the
  selected bosses: Slayer bosses, dungeon bosses (F1 to F6 and their Master Mode versions), Nether, Diana, Garden pests,
  Rift, End, Spider's Den, Hub and Jerry's Workshop bosses and the Dummy. Health is colored by the share left (dark
  green, green, yellow, gold, red). Bosses whose fight starts after a line of dialogue show a countdown until they can
  be hit.
  - **Boss Name**: Hidden, Full Name (default) or Short Name.
  - **Select Boss**: one switch per boss group.
  - **Hide Damage Splash** and **Hide Nametag** (both off) hide the damage numbers and the normal name tag near a
    selected boss.
  - **Damage Over Time** (off): the damage and healing of the current second and the last five seconds below the boss.
  - **Shuriken Indicator** and **Twilight Indicator** (on) show when an Extremely Real Shuriken or Twilight Arrow Poison
    hit the boss; **Compact Status Effects** (off) shows their icons instead of the names.
  - **Time to Kill** (on): how long a Slayer boss took to die, shown for 4 seconds over the death spot.
  - **Spider Slayer**: **Text When Invincible** (on). **Ender Slayer**: **Laser Phase Timer** and **Health During
    Laser** (off). **Vampire Slayer**: **HP Until Steak**, **Mania Circles** and **Percentage HP** (off).
  - Phases are shown before the name: Demonlord in halves or thirds with its shield type above, Voidgloom in thirds
    (tier 4 in sixths) with its hit shield, Magma Boss by size, Thorn in lives, Sven pups and the Atoned Horror's TNT.
  - The boss counts only while it is in sight within 70 blocks, unless the fight needs otherwise (Magma Boss, dungeon
    bosses).
- **Hide Damage Splash** (Combat, off by default): hides every damage number anywhere in SkyBlock.
- **Pet Experience Tooltip** (Miscellaneous, off by default): adds the progress to level 100 below a pet's own progress
  lines, as a percent and a bar with the experience and the experience needed (for example `12,676,615/25.3M`). Below
  Legendary the level is gold, as the pet levels on to 100 at any rarity. Bingo pets count to the Common level 100.
  - **Enabled** (on), **Show Always** (on; off shows the lines only while Shift is held) and **Dragon Egg** (on: the
    Golden, Jade and Rose Dragon count to level 100 until they pass it, then to 200).
- **Wormhole Finder** (Fishing, off by default): while you wear Froggles on the Lotus Atoll or the Crimson Isle, the
  arrows near you are matched to the wormhole they point at. Every matched wormhole gets a purple box and a `Wormhole`
  label; a line leads to the nearest one until you reach it.
  - **Departure Alert** (on): the title `Wormhole closed!` when a nearby wormhole leaves (at most every 3 seconds).
- **Pest Spawn** (Farming, off by default): when pests spawn, a title such as `2 Pests Spawned in 4!`.
  - **Chat Message Format**: Hypixel Style (default), Compact (one line; click it to `/plottp` there) or Disabled (the
    spawn lines are hidden). **Show Title** (on). **Spawn Sound**: Default, Muted, Custom (the sound below, repeated)
    or Plumber (a short tune). **Sound Settings**: Notification Sound, Pitch, Repeat Frequency, Repeat Amount, Test
    Sound.
- **Pest Finder** (Farming, off by default): **Display** (off) lists the total and each infested plot (click a row
  with chat open to teleport there); **Show Plot in World** (on) draws the infested plots' borders (red while you stand
  in one) and a `2 pests in 4` label, as set by **Plot Visibility Type** (Border, Name, Both). **When to Show**: Always,
  Vacuum or Lasso in hand (default), Vacuum in hand, Lasso in hand; **Show After Holding** keeps the borders for a few
  seconds after you switch items. **No Pests Title**. **Teleport Hotkey** (unbound; set it in Controls) teleports to
  the nearest infested plot, with **Always Teleport**, **Back to Garden** and **Ignore Single Pest Plots**.
- **Mute Vacuum** (Farming, off by default): mutes the pest vacuum's right-click sound in the Garden.
- **Pest Timer** (Farming, off by default): `Last pest spawned: 8s ago`, the pest cooldown from the Pests widget and,
  if chosen under **Pest Timer Text**, the average time between spawns (spawns after an AFK gap longer than **AFK
  Timeout** do not count). **Only When Holding**: Farming Tool (on), Vacuum, Lasso; none ticked shows it always.
  **Pest Cooldown Warning** warns **Warn Before Cooldown End** seconds early and when it ends (chat, title, sound);
  **Repeat Warning** repeats it every second until the cooldown ends or you open the wardrobe or loadouts. **Custom
  Pest Cooldown** counts a set time from each spawn instead (**Custom Cooldown Time**, or the Finnegan time while
  **Finnegan Pest Eradicator** is on). **Pest Spawn Time Chat Message** and **Sound Settings**.
- **Pest Waypoint** (Farming, off by default): left click with a pest vacuum and the tracker's particle trail is
  extended to a `Pest Guess` waypoint with a beam and a line (yellow with `(plot middle)` when it points at a plot's
  middle). **Hide Particles**, **Draw Line**, **Differentiate Plot Middle**, **Show For Seconds** (15).
- **Spray** (Farming, off by default): **Spray Display** shows the spray on the plot you stand in and its time left
  (**Show If Not Sprayed**); **Spray Expiration Notice** says in chat when sprays run out (also those that ran out
  while you were away); **New Spray Notice**; **Draw Plot Border** while a Sprayonator is held. Sprays are saved per
  profile.
- **Bonus Chance Display** (Farming, off by default): your Bonus Pest Chance from the Stats widget, struck through when
  inactive; **Display Format** Compact or Full.
- **Pest Trap** (Farming, off by default): **Warnings** for Trap Full, No Bait and Unplaced Traps (each off by
  default) from the trap widgets, as **Warning Message** Chat, Title (default) or Both, with **Warning Sound** (clear it
  for none) every **Warning Interval** seconds (30). **Release All Hotkey** (unbound) releases all in a trap menu.
- **Stereo Harmony** (Farming, off by default): the vinyl playing on your Stereo Harmony and the pest it boosts, with
  the crop it drops (**Show Crop Icon**; named in text for now). Shown while you hold a farming tool unless **Always Show**; **Hide when None**.
  The vinyl is read from the Stereo Harmony menu or a held vacuum and saved per profile.
- **Mantid Kill Display** (Farming, off by default): `Mantid Bonus: 7/20` from pest kills while wearing Mantid armor
  (each kill lasts 10 minutes) and when the next ones expire (**Group Similar Expiry**, 30 s). **When to Show**:
  Using Mantid Reforge (default), Always on Garden, Wearing farming Armor, Holding farming tool, Holding vacuum.

### Mod-ideas batch 6 (skill levels, pest fortune, skin changer, dungeon recording)

All unreleased. None of these has been checked on Hypixel yet.

- **Skill Level Number** (General, **Menus**, on by default): in **Your Skills** (`/skills`) each skill shows its level
  in the top left of its slot.
- **Pest Fortune** (Farming Profit Tracker, both on by default): clicking **Empty Vacuum Bag** in the Pesthunter menu
  starts a timer for the fortune and duration the item lists (30 minutes, 60 with **Finnegan Perk**, if it lists none).
  **Show Pest Fortune Timer** adds the `Pest Fortune:` row to the panel; **Pest Fortune End Alert** warns when it runs
  out. The timer survives a relog, and opening the menu while the bonus reads inactive clears it.
- **Skin changer** (Cosmetics menu, **Skin** button). This changes your **real Minecraft skin**, which everyone sees.
  Add a skin with **Pick PNG**, by dropping a PNG on the menu, by typing a player name and pressing **Copy Player**, or
  with **Save Current Skin** (the skin your account wears now; a change made in the last minute may not show yet).
  Skins must be 64x64 or 64x32 PNGs; up to 50 are saved. Saved skins are a grid of cards, each with a slowly turning 3D
  player in that skin (64x32 skins and cards cut by the list edge show a flat front picture); hover a card, or click
  it, to see that skin on the big player on the left (drag to turn). Click a card to wear it (the worn one is outlined). Per card: **Wide**/**Slim** arms, **Name** (type the
  new name in the name box and press **Rename**; **Name** again cancels) and **Del** (two clicks). **Reset To Default Skin** takes two clicks. Before wearing or resetting, the skin you have on is saved as
  **Previous skin**; if that fails, nothing changes. Other players or lobbies may show the new skin only after a rejoin.
  Saved skins live in `config/geileraddons/cosmetics/skins/` and are left out of profile exports and Config Sync.
- **Wardrobe** (Cosmetics menu, **Wardrobe** button, unreleased). Type a name and press **Save Current** to save what you
  wear as a preset: every slot's style and settings (colors, size, height, depth, speed) and the Chest, Waist and Belly
  sliders. Click a preset to wear all of it; a style that no longer exists is skipped. **Name** renames it (type the new
  name, press **Rename**) and **Del** deletes it (two clicks). Up to 40 presets, saved in
  `config/geileraddons/cosmetics/wardrobe.json`.
- **Dungeon Auto Record** (Dungeons, off by default): records your own boss fight from boss entry until it ends or you
  leave: position, view, keys, hotbar slot, your attack and use clicks with what they hit and the held SkyBlock item id,
  phases, boss lines and terminal progress (player names replaced). Nothing is sent anywhere. The newest 10 runs, at most
  20 MB each, stay in `config/geileraddons/dungeon-recordings/` and are left out of profile exports and Config Sync.
  - **Draft Route From Last Run** (`/ga dungeonrec draft`) adds Dungeon Guide steps (clicked blocks, places you stood
    still, places you teleported from) to boss phases of that floor that have **no steps yet**; other phases are left
    untouched and listed in chat.
  - **Show Last Run Path** (`/ga dungeonrec show`) draws the path you walked, through walls, during that floor's boss
    fight; **Hide Path** (`/ga dungeonrec hide`) removes it. **Path Color** sets its color.
  - File format, for reviewing a run with other tools: [docs/dungeon-auto-record.md](docs/dungeon-auto-record.md).

## Macros workspace

The **Macros** button (lightning bolt) in the Click GUI toolbar switches to a second workspace with its own
categories; **Modules** switches back. Its modules, kill list, statistics and view state are saved in
`.minecraft/config/geileraddons/macros-workspace.json`, separate from `config.json`. The pathfinder, rotation engine and
Area Killer are a port of the CC0 "Area Killer" mod (see `docs/provenance/external-sources.md`).

> These macros move, turn and click for you. Using them on a multiplayer server can break that server's rules.

- **Pathfinder** (category Engine). It has no target field: `/ga pathfind <x> <y> <z>` (or another module) starts a
  trip, and the module switches itself off when the trip ends. `/ga pathfind stop` stops it, and `/ga pathfind snapshot
  [radius]` writes the walkable surfaces around you to `.minecraft/config/geileraddons/macros/snapshots/latest.json`
  (feet positions only, no other blocks). Settings: sprint mode, allowed moves (diagonals, jumps, wade, swim, jump
  boost, sprint-jump, max drop), search (scan radius, search time per tick), style (route randomness, straight routes,
  waypoint spacing, waypoints off centre) and memory (route map, save world, learn area). The same rules apply to the Area
  Killer's routes. The pathfinder never enters the Area Killer's gate zone.
- **Rotation Engine** (category Engine). How the view turns for every macro, with one engine. Settings with a low and a
  high end are range sliders with two thumbs: every turn (or click, or mob) draws its own value between the two. Each turn
  draws its own peak speed (*Speed*) and lasts within *Turn time*; from rest a combat turn starts after a *Reaction
  delay*. Humanized turns bend, sometimes overshoot and come back, hesitate, vary their speed and let the aim drift
  slightly; the two teleport activities never overshoot or drift. Pitch is only used as far as the target needs it, so
  on flat ground the view stays level. Also a distance curve, presets (built in: Human, Relaxed, Fast, Precise; your
  own can be saved and deleted) and Instant Rotations (hold to enable).
- **Failsafe Engine** (category Engine, always active, unreleased). Shared safety checks for macros (used by Tiki Macro).
  Settings cover the master switch, server rotation checks (*Ignore rotation below* default 3.5 deg so 0.1–3 deg micro
  corrections are ignored, *Snap-back tolerance* 4 deg, *Snap-back grace* 250 ms, *Warn on snap-back rotation* — instant
  reverts warn and continue, sustained rotations stop and alert), hotbar slot swap checks (*Hotbar slot swap check* and
  *Warn on snap-back slot* on server-forced slot packets — instant reverts warn and continue, sustained swaps stop),
  *Stop on menu open*, *Stop on manual key input*, *Unexpected teleport check* (default > 3 blocks), *Stop on unexpected
  world change*, *Stop on death*, sustained *Player watching alert* (alerts without stopping only when a real player looks
  at you within *Watcher radius* and *Watcher look cone* for *Watcher stare duration*, ignoring brief glances), and sound
  plus title alert volume and pitch.
- **Area Killer** (category Area Killer). Turn the module on (or bind its key) to hunt the mobs on its kill list on your
  side of the gate; it never crosses the gate and stops if you end up in its zone. The gate is one straight row of
  blocks along x or z plus a safety margin. Settings cover the weapon and click rate, aim zones, the Black Hole
  finisher, approach and chase distances, the failsafe, teleport jumps and etherwarp, the world overlay and the stats
  card (a HUD element you place with Move Elements). Commands, all under `/ga`: `/ga areakiller start|stop|status|gui`,
  `/ga areakiller add [mob]`, `remove <mob>`, `list`, `gate <x1> <y1> <z1> <x2> <y2> <z2>`, `margin <0-3>`, `slot <1-9>`,
  `radius <4-64>`, `overlay <true|false>`, `rest [set|clear|<true|false>|radius <blocks>|delay <seconds>]`, and
  `/ga addmobkill [mob]`. The *rest point* (`rest set` stores where you stand) is one setting for the macro, not one for each
  area: with nothing in reach for the delay (4 s) the player walks there and wanders within the radius (4 blocks), a few
  seconds at a spot, until a mob loads in. *Turn before walking* (default 100) holds the keys only for a view further off than that;
  between 30 degrees and it the macro runs on along the view on W alone while the view turns, with no A, D or S. Mobs far above or below
  count extra when the next one is chosen (a block of height past the first is 2.5 blocks of walk), so a flat walk beats a climb. *Painted areas* (`/ga area`) say where the macro may walk: `/ga area paint <name> <radius 1-16> <allowed|preferred|forbidden|wall|rest|etherpad|erase>`
  (also `/ga brush <name> <type> <radius>`; `/ga brush off`) arms a brush and every right click stamps it on the ground round the block you look at (`/ga area paint off` puts it down). Green is
  allowed ground, gold preferred (routes lean toward it), red forbidden, purple a wall (shuts every height of its column), blue a place to rest (walkable; with nothing to hit the macro walks to one of them instead of the rest point), and cyan (`etherpad`, unreleased) an Etherwarp landing pad whose visible blocks are varied between passes by Tiki Macro. Preferred is the stronger of the two walkable paints: a preferred step costs 0.55 of a plain one. Painted ground is drawn as joined planes. Once any ground
  is painted allowed or preferred the macro stands on painted ground only; with only forbidden or wall paint the rest stays open. The
  area being painted, shown (`/ga area show <name>|off`) or used is drawn in the world. `/ga area use <name>|none` picks the one the
  Area Killer starts with (it reads it at the start), `list`, `info`, `clear` and `delete <name>` manage them; they are files under
  `config/geileraddons/areas/`. The gate is optional now: with no gate the painted area, or nothing, limits the macro
  (`/ga areakiller gate clear` removes a saved one; the gate the source shipped as a default, x -120, is dropped from saved files).
  With *Teleport jumps* on, a mob the feet cannot get to - out of a pit onto a platform, across a gap - is reached by a hop of the
  teleport item's length (a right click, no sneak): a fan of looks, steeply up as well as level, is tried and the one that lands nearest
  the mob is taken (the fall puts the player on the ground). Near mobs (under *Etherwarp min distance*) get the hop first, far ones the
  warp first. With the Etherwarp Sim on, the hop length is the sim's 8 blocks plus one per tuner, not *Jump distance*.
  The Etherwarp Sim works without the Etherwarp module being on (right click without sneaking is the Instant Transmission, which now
  works on the floor too: the ray is cast from the eyes and the body is lifted to where it fits). Route jumps and hops click once the view is
  within 5 degrees of the way, and the walk goes on while the view turns. *Jump cost* (Pathfinder, Movement, 100 %) makes routes prefer stairs to
  jumping up; a jump of more than one block costs extra. The stats card uses the tracker panel style (*Card background*).
  The plain right click (Instant Transmission) puts the player in the middle of the block it ends in. *Auto detect item* (Area Killer and
  Pathfinder, Travel; on by default) finds the Aspect of the End / Void or etherwarp item on the hotbar and takes its slot and how far it
  goes (8 or 57 plus one per Transmission Tuner) from the item; off, *Teleport slot* and the distances are used. The Pathfinder has its own
  Travel group (teleport jumps, etherwarp, slot, distances). A route is not skipped by a teleport while other mobs are near it: they are
  killed on the way. Two or more mobs within reach make the player stand and fight them, turning the view between them. Mobs on another
  level wait while there are mobs on this one. Doors and gaps one block wide get a point in line with them a little before, so the route goes
  through straight. The jump key is never pressed twice within 8 ticks where the player may fly (no creative flight toggled by a walk).
  *Scan radius* goes up to 1024, 0 for no limit (routes are planned within 96 blocks); the Area Killer has its own (default 128, `/ga areakiller radius`) and the Pathfinder's counts only for a `/pathfind` trip. *Max teleport drop* (default 4) is the most a plain teleport may leave the player above the ground it lands on, so a hop never carries them off a ledge. *Hop gap* (3 ticks) and *Etherwarp gap* (8 ticks), each with up to two more at random, are the least time between two clicks of the teleport item; a click is a press and release in one tick, never a hold. The Pathfinder keeps out of the Area Killer's gate only with *Respect Area Killer gate* on; it searches again every 2 s while its route stops short of the place, tries a teleport on the second time it is stuck, and says so when there is nowhere to stand near the place. The Area Killer searches the nearest eight mobs at once (the first three of its plan, or for nearest-first the three that cost least by distance, a mob with neighbours within three blocks counting up to three blocks nearer), searches again for a far mob only after it has moved a tenth of its distance (one to three blocks), and gives a search less time while a long route is being walked and more when there is none. A new target order has to be 40 percent cheaper to replace the kept one. Round 11: the default target order is *Human* - it costs each mob by the walk to it from the map of the ground (not the line), leaves out mobs that are a detour (a walk over 2.5 times the line and over 25 blocks) or cannot be walked to, prefers what is ahead of the way it is going and crowds, and does not switch for a small gain; a mob it could not get to is left alone 6, then 15, then 40 seconds. *Scan radius* 0 means no limit (up to 1024); routes are planned within 96 blocks. The view leads and the keys follow it: W alone while the view turns, sideways keys only on a line that needs the exact heading, the keys held for at most half a second and only when the view is over 100 degrees off, and the camera goes to a mob only when it lies within 25 degrees of the way it is walking and can be seen. Every warp is checked with the Etherwarp Sim (the green block) when planned and again at the click with the real view, and no teleport crosses a painted wall or forbidden cell; along a route it warps only when 35 or more blocks are left, no listed mob is within 20 blocks and the landing takes at least 80 percent of the flight off the walk. Off the path replans first; a teleport escape needs a second off-path within four seconds or a real stall.
  There is no drop limit to set: routes may drop up to 40 blocks, so a jump boost that put the
  player on a high ledge does not leave them there. *Target pattern* orders the mobs in range as a short
  tour that weighs the walk against the turning (Human, the default for new configs, Nearest, Least turn, Sweep, Cluster, Near random); the plan is kept until a
  mob joins or leaves or a tour is clearly cheaper, so it does not flip. When a mob dies the next one of the plan starts in
  the same tick, and while a route is searched the player keeps walking toward it instead of standing. *View cone* (default
  70 degrees) makes the next target come from the mobs in front of you (or within 5 blocks of you, on any side) while there are any, and *Turn before walking*
  (default 60 degrees) holds the movement keys until the view has turned to the way it is going, so it does not back-run or
  strafe at a mob behind it; on a straight run only W is held. *Assume one tap*
  counts a hit that would kill as a kill at once, and *Plan the next mob while fighting* works out the next route early; the
  next mob and its route are drawn in gold in the world overlay. In singleplayer `/ga spawnmob <count> <radius> <mob>` spawns
  mobs on the ground around you. Without a mob, `add` and `/ga addmobkill` take the
  creature under your crosshair (up to 64 blocks). A kill list entry is an entity id (`zombie`) or the words of a name
  (`name:treasure hoarder`) for a server's own creatures. What the macro has read of the world and learned about the
  area is kept under `.minecraft/config/geileraddons/macros/worlds/` and is never exported.
- **Dojo Macro** (category Crimson Isles). While on, it plays each Crimson Isle Dojo test you start whose *Play* switch
  is on, from the `Test of ... OBJECTIVES` line to CHALLENGE COMPLETED/FAILED; it does not start tests. The arena floor is
  read once when the test starts (up to 32 blocks round the player) and then kept current from block changes. While it
  waits or walks the view looks ahead, a little below the horizon, never straight down, and glances a little to the side
  now and then. Pressing any movement, jump, sneak, sprint, attack, use, drop, inventory or hotbar key, a mouse click, or
  opening any screen stops it and switches it off; turning the camera does not (a key already held at the test start counts
  once you let go of it). Walks hold W with the view leading
  and sprint on longer stretches. **Swiftness**: the view looks ahead and down at the next wool block; a big turn is made
  standing still first (smaller ones turn while walking); a two-block gap backs up for a run-up, then sprint-jumps from the
  edge; on landing it pushes back against a slide that would carry it off; wool placed before the test was tracked is found
  by a look round the feet. **Tenacity**: sprints a smooth circle on an outer ring so fireballs break the edge, looking where
  it runs; it runs the next second and a half ahead against every fireball in the air and bends out of the way early; the
  ring shrinks as it breaks. **Force**: picks zombies by points over effort and stays on its target unless another is clearly
  better, sprints to stand so the hit knocks them off the platform, also out along its four arms, never hits negative
  zombies. **Mastery**: keeps the bow drawn,
  plans the order for the most points (one target at yellow rather than missing one; of equal plans the one that turns
  least) and lets go when the block turns red, aiming well inside the block for arrow drop. **Discipline**: sprints to the
  nearest zombie a sword in the hotbar can hit (anywhere on the platform, also at its rim), switches to that sword and hits
  it; with none it stands and waits. **Control**: aims at the helper's predicted point (auto) or ahead by *Control
  prediction* (0 to 500 ms); when the server lags the aim eases to the new point instead of flicking. It side-steps arrows
  flying at it, dodges mobs within 4.5 blocks sideways toward the most floor, and otherwise walks back to where the test
  started. **Stamina**: looks at the hole of the next wall and lines up with it; for a raised hole it simulates the jump
  (with your Jump Boost and your ping) and jumps so it is at the top of the jump as the wall arrives, holding W toward the
  hole; when no hole can be reached in time it backs away and closes in on the best one. Tenacity and Control keep *Edge
  margin* (default 1 block) from the edge; Force, Discipline and Stamina use the whole platform and only keep the body on it.
  A walk holds its keys and goes along an edge instead of stopping at it. Each test has its own rotation preset. A server teleport or turn, a world change or leaving the
  Crimson Isle stops it and switches it off.
- **Tiki Macro** (category Hunting, off by default, unreleased). Hunts Sneaky, Shrieky and Cheeky Tikis on Torrhus Canyon
  (automatically skipping the impossible Torrhus Tiki at `-735, 128, 268`) using a physics-verified multi-modal 3D
  pathfinder plus optional recorded rough curve guidelines (`.minecraft/config/geileraddons/tiki/routes/<name>.json`),
  the shared Tiki Helper puzzle solver, the shared Rotation Engine and the shared Failsafe Engine. For every target Tiki
  it plans end-to-end arrival-guaranteed sequences while selecting the next live Tiki by shortest path (`pickBestTarget`,
  preferring nearby walks/drops and clean short hops before distant Tikis, breaking ties by cluster density) and
  ranking per-target options by travel time and grounded reliability: already within unobstructed skull reach (solves on
  the spot), close-range natural `WALK` (using `PathWalker` directly with straight-line walk-in facing the Tiki when
  unobstructed), controlled cliff `FALL` (within 7.5 blocks horizontally), perturbation-checked standing `AOTV_HOP`
  (preferred over crouching for short `< 13.5`-block Etherwarps, avoiding flat walkable overshoots), direct 1-hop
  multi-face Etherwarp, a dedicated fast 2-hop corridor Etherwarp solver (`plan(ew+ew)` over Tiki ledges and midpoint
  canyon ridges), unified multi-modal A* (`depth 5`, `36` expansions — deepened to `depth 6`, `140` expansions during idle puzzle/combat pre-planning) combining `WALK` (cave exits, obstacle avoidance, and cave-mouth approaches), controlled cliff `FALL` (within `9.5` blocks horizontally),
  dynamic goal-centered ray-discovered non-leaf `ETHERWARP` ledges (capped at `30` blocks normally or up to `44` blocks
  from above / flat open terrain, with `±0.75° / ±0.65°` angular visibility checks rejecting 2-pixel crack aims, lateral bypass shelves around pillars when sight is blocked, filtering trapped pits, and penalizing
  consecutive Etherwarps/`AOTV_HOP` steps), single `AOTV_HOP` ledge climbs, whole-route gravity-simulated
  open-air Tiki-to-Tiki `AOTV_CHAIN` curves & 3D overhang escapes (`out -> open-air climb -> air-drift roof land / final downward AOTV / mid-air EW` from beneath caps or canopies, scaling hop budget dynamically up to `10` hops across `14–145` blocks, usable directly from open-sky stepping stones inside A*, and preferred over chained Etherwarps in open sky while
  close `<= 26–30`-block small-turn single warps and enclosed caves keep Etherwarp), and
  capped exact-Tiki recorded corridors. Full-path routes to the next live Tiki are pre-planned incrementally on the client thread in `5 ms` slices while solving the puzzle and fighting the current Tiki.
  Leaves (and thin blocks resting atop leaves) are excluded from every landing, vantage, and rescue-catch check.
  Every HUNT plan terminates on a LOS-verified standable floor positioned on the approach/front side of the exact target
  Tiki in the ideal `1.25–3.65`-block standing ring (avoiding jammed `< 1.1` and far edge tiles, varying near-tie
  tiles across repeated trips), while every EXPLORE
  plan launches with pure right-click AOTV spam toward the Torrhus island centroid on fresh lobbies / low spawn (or toward
  loaded non-trapped open-sky vantages, blocking `y < 122` canyon pit dives even from low spawn) before falling back to `AOTV_HOP` / `WALK` / capped Etherwarp (locking remote `APPROACH-LIVE` targets to prevent two-way ping-ponging). Once a Tiki is chosen the macro commits to it and finishes the whole route, including approach legs through Island LOD terrain toward Tikis that are not loaded yet: it only retargets when that Tiki is taken or gone, backed off after two failures, or when another Tiki is already in skull reach on the last edge; a stall re-plans the same Tiki before any re-ranking, and saved pair routes are ranked by real travel time. Normal standing
  Etherwarps use your Rotation Engine preset while airborne AOTV curves and falling Etherwarp catches engage smoothed
  aerial profiles (`LookControl.lookAtWarpPoint` tracking falling crouch eyes every frame at `1.27` height with
  adjacent-platform fallback acceptance) for responsive clicks (*AOTV spam gap* default `85–115 ms` for `8–10 CPS` flight, *Etherwarp gap*
  default `1` tick, skipped when airborne or chaining from AOTV), alongside packet-confirmed ceiling-safe Instant Transmission
  chaining (eye-height aligned aiming, predicted post-click origins, strict synthetic hop count, pipelined up to `3` on straight segments / `2` on moderate curves / `1` on corners and Etherwarp prep, with mid-air horizontal touchdown steer), pre-aimed and
  pre-sneaked (`45 ms` post-click safe delay) same-frame `AOTV → Etherwarp` handoff, lag-tolerant teleport departure
  checks with automatic single retry on lag-eaten clicks, forward-progress curve advancement, smooth `55°` turn-first corner walking, fast fail-instead-of-stare recovery, and right-click AOTV bounce recovery if an airborne Etherwarp misses instead of firing a second
  rescue Etherwarp. While running, the world overlay draws only the forward remaining committed route color-coded by step type (`WALK`
  polyline, remaining `AOTV` waypoints, `ETHERWARP`/`FALL` target pads), previews pre-planned next routes while solving/fighting, and renders predicted-vs-actual teleport debug markers alongside the active Tiki target (recorded training graphs
  show only while recording outside training, or via `/ga tiki route show`). Record guidelines passively with `/ga tiki record start [name]` (`/ga tiki record stop|status|undo|clear`)
  The hunt decision shares one `12 ms` planning budget per tick and resumes where it ran out; when a full pass finds no plan it backs off `0.4 s` (doubling to `2 s`), caches failed Tikis for `3 s` and checks at most three unseen clusters. A loaded live Tiki within `8` blocks that has a plan is taken before any ranking, and a teleport that lands more than `2.5` blocks off its prediction (or an Etherwarp with no visible aim) stops the route and re-plans from where you stand. The camera is released on arrival. Display settings: **Simple route graph** draws every recorded edge as one simplified single-colour line (culled beyond `96` blocks) and **Debug in chat** echoes the macro's decisions to chat (at most one line per `150 ms`; status and per-tick lines stay in the log).
  or use guided live-Tiki training with `/ga tiki train start [name]` (`/ga tiki train skip|stop`), which tracks lobby spot state (`loaded live -> remembered live -> unseen -> all`) and locks onto each target without flicker flips while overriding **Tiki Helper**'s tracer to point straight to the training beacon (no distracting graph lines drawn during training). Manage routes with
  `/ga tiki route show|hide|info|list|use|delete-node|delete-edge|clear`. `/ga tiki train all [start [name]]`
  records every ordered pair of saved Tikis (26 Tikis make 650 pairs): go to the yellow start beacon, travel to the green
  target, and press the restart key (default **R**, *Tiki Train All: Restart Current Pair*) or `/ga tiki train restart`
  to discard a bad run, including one finished in the last 2.5 s; progress is saved per route
  (`train all status|reset`). `/ga tiki train spawn [name]` (`train spawn status`) does the same from the fixed Torrhus
  spawn (-720, 94, 141) to every Tiki: `/warp torrhus`, stand on the spawn, and travel to each beacon. Every finished
  pair also saves its own route (`<route>.pairs.json`); while hunting, the macro looks up the route from the Tiki or spawn
  you stand on to the target and uses it as a guide, checking it live with the same rules as any recorded route. If a
  block is in the way (blocks in Torrhus come and go) the recorded flight is checked against the current terrain and a
  blocked hop is bent a little around the new obstacle (a tree broken while recording and grown back), keeping the
  recorded style; a route that starts out of reach is joined at the first recorded spot you can reach, and spawn routes
  are always tried. Only when no bend works it skips that route for 5 to 20 s and plans live instead; saved routes
  are never deleted. Scouting for unseen Tikis is one continuous flight: climb, then hop toward the island middle (or the
  side with the most unseen spots) in one go and land only at the end. `/ga tiki route pairs [rebuild]` fills in routes for pairs trained earlier (`rebuild` re-derives all
  of them from the route graph). Recorded walks longer than 30 blocks are ignored. Travel copies the style recorded in
  `train all`: a spam flight straight at the Tiki in hops of about 11.8 blocks (climb, level, then a steep dive; a 1-2 hop
  arch under 25 blocks), finishing with an Etherwarp only when high enough (at least 4 blocks above the Tiki, within 40
  blocks); a single Etherwarp is used only when no spam arch is possible, walking is only the last short settle, and the
  same situation always plans the same arc. `/ga tiki train fix [list|status|name]` finds saved pair routes that look
  broken (a walk over 30 blocks or over 12 blocks/s, a route through another Tiki, a path over 1.8 times the straight
  line, a pair slower than 3 times its distance group's median or 10 s, or no route), lists them (`list`), and guides
  you through flying only those pairs again like `train all`; each old route is removed only when its pair comes up, and
  the new run replaces it (`status` shows what is left). Pair times are kept in `<route>.pairmeta.json`; older pairs
  take theirs from the recorder logs. With **Island LODs** terrain saved for Torrhus, the macro also plans toward Tikis
  outside loaded chunks, and it switches to a live Tiki it lands next to. The view holds still while an Etherwarp lands, and within 3.5 blocks of the Tiki it looks only at the skulls; walks check the player's width so they stop for walls instead of pushing into them. **Allow Freecam/Freelook** (default on) lets Freecam and the Free Look key be used while the macro runs: their movement keys no longer count as taking over (attack, use and hotbar keys still do). Control the macro with
  `/ga tiki start|stop|status|gui` (or the module toggle). Travel sweeps continuously along curved `AOTV_CHAIN` arcs with
  live safety traces (*Curve aim cone (deg)* default `8°`), dynamically re-picks blocked Etherwarp landing tiles (varying
  across optional `etherpad` paint), distinguishes mid-air falls from real landings, and never forces walks to floating
  mid-air nodes. Puzzle solving supports *Skull right-click mode* (**Huntaxe (Sneak)**, default, holding Shift and
  bypassing Hunting Axe Blocker on macro skull clicks; **Huntaxe (Block Only)**, clicking skulls without sneaking while
  cancelling only the Huntaxe item menu; or **Empty Hand**), smoothly steps closer (`> 3.15` blocks) or backs off
  (` < 1.30` blocks) on solid ground without jumping, and automatically sidesteps around grass,
  crimson roots or rock lips blocking the skull raycast (or re-plans if blocked by a solid wall). Combat pairs the woken
  Tiki strictly by its own Sneaky/Shrieky/Cheeky Tiki hologram (ignoring nearby pet holograms and mobs such as Mountain
  Goats), accepts hits on co-located composite Tiki hitboxes (companion `Slime`/`Zombie` entities) so swings never stall,
  stands at natural melee reach without pushing into the Tiki, and with *Deploy Black Hole on wake* enabled (default)
  flicks a small ~10–16° offset away from living entities and skulls to deploy a Pocket Black Hole directly into open
  air (or a nearby non-skull block) the moment the final puzzle click wakes the Tiki before snapping right back onto the
  Tiki with Huntaxe to finish it (when disabled, *Max Damage (2-tap)* hits once first or hits down to *Black Hole HP
  threshold*). Hunting known live Tikis is separated from *Explore unloaded Tikis* (which routes onto loaded solid
  vantage ledges toward unseen clusters and yields once new or directly reachable live Tikis load). Spots with other
  players within *Player avoid radius* are skipped on a cooldown, and repeated contention or low live Tiki count after
  exploring and settling (`>= 15 s` in lobby, `unseen == 0`, `< 2` live Tikis, and none directly reachable) triggers
  *Auto lobby hop* to the configured *Intermediate island* (default `/hub`) and back via
  `/warp torrhus` (waiting at least `4000 ms` after leaving Torrhus before warping back), suppressing menu-open
  failsafes on world-loading screens during its own warp and verifying the server ID to avoid the same lobby. Includes a
  movable stats card (*Stats card*, *Card background*) and 3D route overlay
  (*World route overlay*).
- **Human Recorder** (category Engine). Records how you play by hand, to tune the Rotation Engine and the Area Killer's
  targeting against a real player: turn it on (or `/ga record start`), `/ga spawnmob 30 30 creeper`, kill them yourself, turn
  it off (`/ga record stop`). It writes the view every frame, the keys and position every tick, the kill-list mobs around you
  with their distance, bearing and crowd, every click and every kill to
  `.minecraft/config/geileraddons/recordings/<session>.<n>.jsonl` (at most 20 MB, the oldest samples are dropped). It only
  reads the game's own state and sends nothing. `python tools/analyze_recording.py <folder>` (private repo) prints the numbers.
- **Speed Sim**, **Jump Boost**, **1 Tap**, **Etherwarp Sim** (category Sim). Singleplayer only, and not in a world
  opened to LAN. Speed Sim multiplies ground speed by Speed / 100; Jump Boost applies the real effect at the chosen
  level; 1 Tap applies Strength 255. Etherwarp Sim makes a diamond shovel the etherwarp item for the Etherwarp module
  (turn that on too): sneak and right click to land in the middle of the block you look at, up to 57 blocks away plus 1
  per *Transmission Tuner* (0 to 4), if there is room to stand. Everything they applied is removed when the module is
  turned off or you leave the world.
- **Etherwarp** (category Visual). Odin's Etherwarp overlay: with an etherwarp item (ethermerge, or the Etherwarp Conduit,
  which needs no sneak) held and sneaking, a box shows where the warp lands, green when it works and red when there is no
  room. Settings and defaults follow Odin's: Show Guess, Success and Fail colour, Show when failed, Box Style, Use Server
  Position, Full Block, Depth, and Custom Sounds with a sound id, pitch and volume. The module never moves you or sends a
  position on a server (no zero-ping warp): the server does the warp, and its etherwarp sound is replaced by your own.
  One warp goes through per two ticks; clicks inside that time are dropped. In singleplayer with Etherwarp Sim on, a
  diamond shovel is the item. The Hypixel-side parts (item data, the sound swap) have only been written against Odin's behavior.
- The `/etw` recorder is shelved: its source and checks stay, but it is not started and its command is not registered.

## Settings and data

Module settings and Click GUI state live in `.minecraft/config/geileraddons/config.json`. Macros and
reusable macro functions are saved as individual JSON files under `macros/` and `functions/`, with
`macro-index.json` as their manifest. On the first save after upgrading, inline macros/functions are
migrated and the old config is preserved once as `config.before-split.json`.

Dungeon Guide steps are stored by floor and phase under
`.minecraft/config/geileraddons/dungeon-guides/<floor>/<phase>/`; the route name is shared across every
phase on that floor. Upgraded phase-specific route files are archived under
`dungeon-guides/archive/legacy-v1/`.

`/ga reset` provides a guided factory reset instead of requiring manual file deletion. Every reset
area starts checked; uncheck any areas to preserve, review the selection, then confirm. The reset
flow creates a recovery export before applying changes.

Use `/ga config export [name]` to create a full `.gacfg.zip` profile. `/ga config import` lists
available profiles, validates and previews the selected archive, asks for a separate confirmation,
and creates a recovery export before importing. `/ga config save` flushes the main config and split
collections to disk; `/ga config folder` opens the GeilerAddons config directory; `/ga config reload` (unreleased) re-reads the config files
from disk into the running game without saving first, so a file you swapped in is picked up and unsaved in-game edits are dropped. Exported profiles
and recovery copies are stored in `.minecraft/config/geileraddons/exports/`; the commands provide a
chat link to that folder.

For manual recovery, module settings and Click GUI state are in `config.json`, while macros/functions,
guide routes, and other feature collections use the separate files and folders described above.
Deleting `config.json` alone only resets module settings and GUI state.

**Update check:** on launch, the mod asks GitHub whether a newer release exists, and tells you in chat if so. When one does, the Click GUI header grows a row with **Download** and **Info**: Download opens the release page through the usual link confirmation, and Info opens a scrollable panel with the release notes and the version you have. Both stay inside the mod: unless you turn on **Auto Update**, nothing is ever downloaded or installed. **Auto Update** (Miscellaneous > General, off by default, needs Check for Updates) downloads the release's own jar for your Minecraft version into the mods folder as `geileraddons-<version>.jar.update`, checks it against the release's published SHA-256, and replaces the old jar when the game closes (on Windows a small batch file does it after the game exits; if that fails the staged file stays and the next launch retries). Restart afterwards. Turn the check off with **Miscellaneous → General → Check for Updates** (an existing `"checkForUpdates"` key in the config file seeds that setting once, then the setting is authoritative).

**Island detection:** modules that only apply on one island need to know which island you're on, so the mod subscribes to the official Hypixel Mod API. The shared API handles the greeting and registration, then reports the island whenever you change server. It is a normal row — **Miscellaneous → General → Island Detection API** — and an existing `"hypixelModApi"` key in the config file seeds that setting once, then the setting is authoritative.

Turning it off leaves island-gated modules idle, and they say so: the config file is not the only
place that knows why. No terrain or scoreboard guess is allowed to activate them, so an off switch
means an idle feature rather than a wrong one.

**Keybinds:** binding a key that another module, macro or script already uses reports the collision in
chat. It is reported rather than resolved — a macro hotkey is checked before module keybinds, so on a
collision both would otherwise fire from one press.

## License

GeilerAddons is licensed under the [GNU LGPL 3.0](LICENSE) (with the GPL 3.0 text in [COPYING](COPYING)). Code
adapted from Odin stays under its BSD 3-Clause notice (`data/licenses/`). Releases up to 2.1.0 were published under CC0 1.0
and stay available under that license. The Primer Octicons artwork license notice is
included at `26.2/src/main/resources/META-INF/licenses/OCTICONS-MIT.txt`.
