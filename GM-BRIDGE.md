# GM bridge

The bridge connects the game server to an external game master. Script and
template paths below are relative to `sku.0/sys.server/compiled/game/`.
The service documents the wire contract in `docs/design/gm-bridge-protocol.md`
in the swg-gamemaster repository.

## Bridge files

These scripts use the existing `script.gm` package alongside the game's GM
scripts. Attached scripts belong to their objects for the object's lifetime
unless a handler explicitly removes them.

| File | Entry point and lifetime |
| --- | --- |
| `script/gm/gm_bridge.java` | The engine's built-in `game any runScript gm.gm_bridge` console command invokes public handlers by name with a string argument and a string result. The handler has no object or script attachment. Planet-local calls target the relevant game server. Player and actor verbs use `remoteMessageTo` to reach the authoritative object. |
| `script/gm/gm_bridge_player.java` | Attached once by `base_player.OnLogin` and retained across logins. `OnAttach` covers the first login, subsequent triggers emit login and logout, and `gmBridgeDo` runs player verbs. It also observes survey, chat report, and other player events. From bridge 10 it holds the service's interests (script variables only, at most eight, dropped at logout) and hears `OnSomeTaskCompleted`, `OnAddedToGroup`, `OnGroupFormed`, `OnGroupMembersChanged` and `OnCollectionSlotModified`; each returns at once, before anything is read, allocated or queued, when no interest is set or the lease is not held, and every one returns `SCRIPT_CONTINUE`. Without the lease `OnSurveyDataReceived` returns at once too, leaving the survey's variable for the next survey to set again. `handback action=clean` removes what the bridge left on the character and its inventory and datapad, then detaches this script; in handback mode (a game server's flag in memory, set by `handback action=clean` without a player) it does the same at each login on that game server, after `base_player.OnLogin` attached it again, and writes a `handback` event. A player verb, and every check it defers, runs only for a player who is connected, in the world and authoritative there, except the settling of a loot grant (`gmBridgeLootSettle`, a guaranteed message three seconds after the roll): it changes nothing and only reads where the objects already made went, so it answers whenever it runs. |
| `script/gm/gm_actor.java` | Attached when the bridge spawns an actor directly or a world keeper spawns a cast member. Handles actor triggers and `gmActorDo`. The script goes with the actor on expiry, explicit despawn, or keeper cleanup. |
| `script/gm/gm_prop.java` | Attached by the player handler to a search prop. Handles the radial action or container open. Discovery or expiry destroys the prop and its attachment. |
| `script/gm/gm_world.java` | Attached by the world verb to the keeper object for managed cast. Its timer maintains the cast and its destroy trigger cleans up living children. Explicit world removal also cleans up the children. The keeper and its cast are transient. |
| `script/gm/gm_chronicle.java` | Attached by `watchChronicle` to the game's Chronicle quest item before activation. It reports lifecycle and task events and stays with the item until destruction. An existing item returned to inventory can be used again. From bridge 10 it also times and completes the quest's perform tasks: the game's own handlers on the item never complete one (their check reads the played time of the item, which is no player), so its `startPerform` and `CheckPerformanceComplete` do that work and return `SCRIPT_OVERRIDE`. A `CheckPerformanceComplete` that is not one of its own timers (they carry `gmEnd`) returns `SCRIPT_CONTINUE` and is left to the game's handler. Attached last, it runs before the game's script on the item, and keeps only the item's script variables. Without the lease it queues no look, and `ChroniclesMessageBoxCompleted` returns at once, before its log line. `handback action=clean` detaches it and removes its `gm_chronicle` objvars; the holocron stays the game's. |
| `script/gm/gm_news.java` | Attached by the NewsNet template. It reads the edition and expiry on the planet object and handles the stock Read Headline menu action. It stays with the terminal. From bridge 10 `OnInitialize` and `OnAttach` give each terminal a 20 m trigger volume of its own; a player entering it while the edition carries a stamp they have not heard reads one chat-box line with the filtered title. The stamps a player heard or read are kept on the player (script variable `gm_news.heard`, at most eight, the oldest dropped), so an edition heard on one planet is not called out again on another while it is current. |
| `script/gm/gm_lease.java` | Bridge 10. Attached by the bridge to everything it places in the world: actors, props, `spawn` creatures, `world` objects, keepers and the characters a keeper spawns, lairs. Each carries the id of the lease it was placed under (objvar `gm_lease.id`). `OnAttach` and `OnInitialize` start a look every 30 seconds; once that id is not the live lease's (it ran out, was ended, or a new one was taken since) it removes its object: a creature is made invulnerable and taken out of combat first, a lair's creatures get the same script and go with it, a corpse goes with its loot. A removal the game refuses is tried again at the next look. It goes with its object. On a lair it also hears the lair's own spawning messages (`makeSomeMobiles`, `spawnCreatures`, `doTheater`, `handleSpawnNextDefender`, `handleSpawnBossMonster`, `handleRespawnCreature`) and, with no delay after each, gives what the lair made within 64 m (its `poi.baseObject` is the lair, or a boss's `npc_lair.target` is such an object) the game's marks of a kill that pays nothing; each returns `SCRIPT_CONTINUE`. |
| `script/library/gm_bridge_lib.java` | Shared protocol, event log, and Chronicle helpers. Like other `script.library` classes, callers import it and no object attaches it. |

## Game files with bridge hooks

| File | Why the hook is here |
| --- | --- |
| `datatables/name/reserved.tab` | Reserves `gm` and `support`, the two live chat destinations. The engine lowercases the patterns and input. A blank `matchWholeName` searches each space-delimited word, and `1` searches the entire input. The engine uses a PCRE search in either mode. Anchors make these whole-word rules, following stock entries such as `^soe$`. The stock `csr`, `producer`, and `designer` entries also match substrings. `name_declined_reserved` follows the stock staff-role entries. |
| `script/base_class.java` | The four-string `chatSendInstantMessage` overload sits beside the stock wrapper for the same native call. The stock three-argument form derives its sender from the current object. The console `tell` handler supplies the chat sender explicitly. |
| `script/player/base/base_player.java` | The existing `OnLogin` trigger attaches the observer if absent and carries on with normal login. The observer's triggers return `SCRIPT_CONTINUE` so other player scripts still run. |
| `script/item/survey_tool/survey_tool_script.java` | `finalizeSurvey` records the selected resource on the player as it queues the native survey. The engine's later `OnSurveyDataReceived` callback supplies the grid but has no resource argument. The player observer consumes the value and lets the stock waypoint trigger run. |
| `object/tangible/terminal/terminal_newsnet.tpf` | Adds the bridge to the single server NewsNet template's existing `scripts` list. Attaching it last gives its trigger priority. It returns `SCRIPT_OVERRIDE` only when opening an unexpired edition and `SCRIPT_CONTINUE` otherwise, so the stock war headline remains available. Buildout entries that list the two stock scripts use this same template. The loader skips duplicate script names. |

## The lease (bridge 10)

The service holds a lease on each game server with the console verb `lease`
(`renew` with a time of 60 to 3600 seconds, `off`, `get`). It is kept as a
system property of that game server's Java VM (`gm.bridge.lease`: its end and
its id), so every script class sees one value, and only in memory: a game
server starts without one. A renew of a live lease keeps its id; a renew that
finds none starts a new one. Without a lease the bridge writes no player
observation (login, logout, survey, report, Chronicle, scene, prop and interest
events), places nothing, keeps no interest, and what it placed removes itself
within 30 seconds of the end; so does what was placed under an earlier lease
when a new one has been taken since. The bridge places nothing the game saves:
an object whose template persists by default is destroyed again and refused.
The game's own behaviour does not depend on it.

## What a placed creature pays (bridge 10)

A creature `spawn`, `scene`, `world` (`kind=npc`) or a `lair` places gives no loot
and no combat experience when it is killed, unless the call says `loot=stock` or
`xp=stock`. It carries the game's own marks, set when it is made: the objvar
`atmosphericFlight.npcNoLoot`, which `ai.ai` (`aiCorpsePrepared`) and
`library.corpse` read (no loot of any kind, no looting, no harvest), and
`combat.zeroXP`, which `xp.assessCombatResults` reads (no combat experience and no
war points; the kill's quest credit stays). An object `world` or `prop` would place
whose template has scripts of its own is destroyed again and refused unless the
call says `scripts=keep`: no native reads a template's scripts, so the template's
`OnAttach` and `OnInitialize` have run once before the refusal.

## What outlives the bridge

The `handback` verb states it: on a character, the bridge's
scripts (`gm.gm_bridge_player`, saved in the character's script list) and the
`invulnerable` objvar of `act invulnerable`; on the objects of its inventory
and datapad, a script of the bridge or one of its objvar roots (`gm_chronicle`,
`gm_prop`, `gm_world`, `gm_world_keeper`, `gm_actor`, `gm_lease`, `gm_payout`), as on a Chronicle
holocron, active, completed or returned. `handback action=clean` removes those
(not `invulnerable`, which the game's own GM command also sets) and then the
observer; without a player it puts the game server in handback mode and cleans
every character on its planet, and a character who logs in there later is
cleaned at login. A character who never logs in while the scripts are installed
and the mode is on keeps `gm.gm_bridge_player` in its saved script list.
`handback action=resume` (no player) ends the mode. Read without a player,
`handback` states the login message (`galaxyMessage` on the Tatooine planet
object) and whether the mode is on; `motd action=clear` clears it. Waypoints, quest steps, collection slots, skills and
items the bridge granted are the game's own state and stay: from bridge 10 that includes the
objects a loot grant (`grant kind=loot`) rolled into an inventory, and a perform task's kind of
performance (objvar `what` in the task's data on the Chronicle quest item, read by the game's own
`pgc_quests`). `world action=read` keeps nothing.

Game verification covers name validation and chat delivery, first and repeat
login and logout, a survey event alongside the stock waypoint, current and
expired NewsNet editions, and the actor, prop, keeper and Chronicle lifecycles.
