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
| `script/gm/gm_bridge_player.java` | Attached once by `base_player.OnLogin` and retained across logins. `OnAttach` covers the first login, subsequent triggers emit login and logout, and `gmBridgeDo` runs player verbs. It also observes survey, chat report, and other player events. From bridge 10 it holds the service's interests (script variables only, at most eight, dropped at logout) and hears `OnSomeTaskCompleted`, `OnAddedToGroup`, `OnGroupFormed`, `OnGroupMembersChanged` and `OnCollectionSlotModified`; each returns at once, before anything is read, allocated or queued, when no interest is set or the lease is not held, and every one returns `SCRIPT_CONTINUE`. Without the lease `OnSurveyDataReceived` returns at once too (the survey tool sets the survey's variable only under the lease). `handback action=clean` starts a clean job (`gmHandbackStep`, see "The handback clean job"); in handback mode each character the game server is authoritative for is sent `gmHandbackClean`, and each login or arrival there queues the same job a second after it (never inside `OnAttach` or `OnLogin`), once `base_player.OnLogin` attached this script again; those jobs write a `handback` event. A player verb, and every check it defers, runs only for a player who is connected, in the world and authoritative there, except the settling of a loot grant (`gmBridgeLootSettle`, a guaranteed message three seconds after the roll): it changes nothing and only reads where the objects already made went, so it answers whenever it runs. |
| `script/gm/gm_actor.java` | Attached when the bridge spawns an actor directly or a world keeper spawns a cast member. Handles actor triggers and `gmActorDo`. The script goes with the actor on expiry, explicit despawn, or keeper cleanup. |
| `script/gm/gm_prop.java` | Attached by the player handler to a search prop. Handles the radial action or container open. Discovery or expiry destroys the prop and its attachment. |
| `script/gm/gm_world.java` | Attached by the world verb to the keeper object for managed cast. Its timer maintains the cast and its destroy trigger cleans up living children. Explicit world removal also cleans up the children. The keeper and its cast are transient. |
| `script/gm/gm_chronicle.java` | Attached by `watchChronicle` to the game's Chronicle quest item before activation. It reports lifecycle and task events and stays with the item until destruction. An existing item returned to inventory can be used again. From bridge 10 it also times and completes the quest's perform tasks: the game's own handlers on the item never complete one (their check reads the played time of the item, which is no player), so its `startPerform` and `CheckPerformanceComplete` do that work and return `SCRIPT_OVERRIDE`. A `CheckPerformanceComplete` that is not one of its own timers (they carry `gmEnd`) returns `SCRIPT_CONTINUE` and is left to the game's handler. Attached last, it runs before the game's script on the item, and keeps only the item's script variables. Without the lease it queues no look, and `ChroniclesMessageBoxCompleted` returns at once, before its log line; the activation (`handleQuestHolocronActivated`, `gmChronicleShowOpen`) and the timing and completion of perform tasks run whatever the lease: they are the quest's own behaviour for a player who is playing it, not observation. `handback action=clean` detaches it and removes its `gm_chronicle` objvars; the holocron stays the game's. |
| `script/gm/gm_news.java` | Attached by the NewsNet template. It reads the edition and expiry on the planet object and handles the stock Read Headline menu action. It stays with the terminal. From bridge 10 `OnInitialize` and `OnAttach` give each terminal a 20 m trigger volume of its own; a player entering it while the edition carries a stamp they have not heard reads one chat-box line with the filtered title. Without the lease nothing is called out and opening an edition writes no stamp (the edition itself still shows until its time is over). The stamps a player heard or read are kept on the player (script variable `gm_news.heard`): it remembers the last eight distinct stamps, the oldest dropped first, so an edition heard on one planet is not called out again on another while it is current. |
| `script/gm/gm_lease.java` | Bridge 10. Attached by the bridge to everything it places in the world: actors, props, `spawn` creatures, `world` objects, keepers and the characters a keeper spawns, lairs. Each carries the id of the lease it was placed under (objvar `gm_lease.id`). `OnAttach` and `OnInitialize` start a look every 30 seconds; once that id is not the live lease's (it ran out, was ended, or a new one was taken since) it removes its object: a creature is made invulnerable and taken out of combat first, a lair's creatures get the same script and go with it, a corpse goes with its loot. A removal the game refuses is tried again at the next look. It goes with its object. A lair's creatures carry it from their creation (`gm.gm_lair`), each with the lair's stamp, so each goes on its own; at the lair's removal any of its creatures (`poi.baseObject`) within 256 m without it gets it and goes too. |
| `script/gm/gm_lair.java` | Bridge 10. The game's lair script `systems.npc_lair.npc_lair` (a subclass) for a lair the `lair` verb places: the verb sets the lair's objvar `poi.script` to `gm.gm_lair`, and the game's own launcher (`theme_park.poi.launch`) attaches what that names, in place of the stock script. Every handler is the stock one; it adds the marks of what a creature pays and the lease stamp to each creature as the stock script makes it (`spawnMobile`: waves, defenders, respawns), and to each boss between its creation and its `startCombat` (`handleSpawnBossMonster`, the stock handler with that step added). It fails closed: while the lair's stamp is not the live lease's it makes no creature and no boss (`spawnMobile` returns nothing, which the stock callers check), and a creature or boss whose stamp or `gm.gm_lease` cannot be put on it is destroyed at once, with one line in the game server's log; such a boss never fights. With `xp=none` the lair's objective gets `combat.zeroXP` as it is made (`setHpAndXpValues`). Nothing is marked by distance. It goes with the lair. |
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
when a new one has been taken since. In handback mode a renewal is refused (`ERROR <id> handback: this game server is in handback mode (handback action=resume first)`): entering the mode ended the lease there. The bridge places nothing the game saves:
an object whose template persists by default is destroyed again and refused.
The game's own behaviour does not depend on it.

## The handback clean job (bridge 10)

`gm.gm_bridge_player`'s clean of one character (`handback action=clean` with a player, handback mode's job for each
character, a login or arrival in handback mode) is a chain of messages to self, each at least one second after the
last (`HANDBACK_DELAY`: a delay the game defers; a zero-delay message to self runs inside the sender). It walks the
inventory and the datapad one container's listing at a time (the containers still to list and the listing in hand are
script variables on the character), never listing the whole tree at once, first removing what the bridge left
("clean"), then reading everything again from the top ("verify"); only when that finds nothing is the observer detached.

The work on one game server is bounded:

- a step spends at most 50 units (`HANDBACK_STEP`), a unit being one object looked at or one container listed;
- all the clean jobs of one game server process together spend at most **400 units a second** (`HANDBACK_RATE`, a
  system property of its Java VM); a step that finds the second's budget spent does nothing and looks again a second
  later, so each running job costs at most one such message a second;
- handback mode starts at most 10 characters' jobs a second (`HANDBACK_BATCH`), the first a second after the call.

Every job ends in exactly one answer, a `result` for a request and a `handback` event otherwise:
`handback <Name> cleaned: ...`, `handback <Name> stopped: <why>` (moved to another game server, taken over by a newer
clean, handback mode resumed or replaced, the player logged out or left), or `handback <Name> failed: <why>` (a
step's error, caught and logged: the observer stays, so the next login in handback mode cleans the character). A
character whose authority moves to another game server process mid-job is reported `stopped: moved to another game
server` (each job carries the token of the process it began on), and the destination's login path cleans them when
that process is in handback mode. A character queued by handback mode who logs out before their job begins is
answered at the logout.

## Eval and handback

`handback` is the console's alone: the verb answers only when the outermost Java frame is the engine's console entry
(`script_entry.runConsoleHandler`) and no class an eval compiled (`script.gm.eval.*`) is on the stack; the player's
clean, `gmHandbackClean` and `gmHandbackStep` refuse a call with an eval's class on the stack, and setting handback mode
is private to `gm.gm_bridge`. This keeps the entry points out of an eval's reach. **Eval is not an isolation
boundary**: an eval runs in the game server's Java VM and can reach whatever that can (system properties, any class, a
delayed message to any object), so whoever may run an eval (`[GameServer] gmBridgeEval=true`) is trusted like an
operator.

## GCW point grants

The service's `world action=place kind=gcw` uses the bridge's
`world action=gcw`. The bridge submits the points to the game and answers
`OK <id> region=<name> side=<imperial|rebel> points=<n>`. Read
`world action=gcw_status` separately for the score after the game applies
the points. Each lease off/on cycle that re-places a GCW world keeper grants
its points again.

The game does not apply a grant at once. `adjustGcwImperialScore` and
`adjustGcwRebelScore` only queue the points in the Tatooine planet object's
memory on the game server that took them (`PlanetObject::adjustGcwImperialScore`).
A game server that is not authoritative for that object sends its queue to the
one that is within 10 seconds; that one adds its queue to the score objvars
(`gcwScore.Imp.<region>`, `gcwScore.Reb.<region>`, which `gcw_status` reads)
60 seconds after the first adjustment it queued (`PlanetObject::updateGcwTrackingData`).
So a `gcw_status` read within about 70 seconds of a grant shows the score
without it (for a region that had none, `imperial=unknown points=0`). No script
can read or hasten that queue.

From bridge 10 (`hello` answers `gcwPending=1`) the read says so. The game
server that took a grant keeps it as a system property of its Java VM
(`gm.bridge.gcw.<region>`, memory only, like the lease), with the score objvars
as they were before the first grant still waiting. While that record holds,
`gcw_status` on that game server ends its answer with
` pending=<region>:<imperial|rebel>:<points>[,...]` (one entry for each side
with points waiting; for `scene=` the entries of every region of the planet,
after `regions=`). The figures before it stay the game's score as it stands.
The record is dropped, and the suffix with it, once either side's score objvar
of that region differs from what it was (the game applied its queue, or its
decay rewrote the region) or 120 seconds after the latest grant to it. An
answer with nothing waiting is exactly as before. A read sent to another game
server than the one that took the grant does not know it and shows the score
without the suffix until the game applies the points.

`pending=` is an estimate, not the game's queue. Any change of either raw score
objvar of the region drops the record for both sides, whatever changed it: the
game applying this grant, but also an unrelated adjustment (a player's kill, a
mission, another game server's queue) or the decay. Then the suffix is gone
although some of the points may still be waiting. The 120 second drop is made
at the next `gcw_status` read or `gcw` grant of that region on that game
server, not on a clock of its own. The service should treat the suffix as a
hint that a grant is on its way, never as a figure to add to the score.

## Windows and what closes them (bridge 10)

The bridge opens these windows on a player's client. The `hello` reply marks
the closing behavior with `askEnds=1` and the lease requirement with `leaseOpens=1`.

| Window | Opened by | What closes it |
| --- | --- | --- |
| `ask` (`yesno`, `list`, `text`, `ok`) | `gmBridgeDo` `ask` with a live lease on the player's game server | The player (Yes, No, OK, Cancel or the window's close), which writes the one `answer` event. Its time: `seconds` (1 to 3600, default 3600), after which `gmBridgeAskEnd` closes it. The end of its lease: `gmBridgeWindowLook` checks every 30 seconds while a window is open and closes it once its lease has ended or changed. `ask action=close ask=<id>`: every window of that question at once. A handback clean of the character. The logout (the engine drops the player's pages; the bridge drops their records). |
| The countdown bar (`narrate how=timer`) | `gmBridgeDo` `narrate` with a live lease on the player's game server | Its time (`gmBridgeTimerEnd`), the next bar, `timer_close`, the end of its lease (`gmBridgeWindowLook`, as above) or a handback clean. |
| `narrate how=box` | `gmBridgeDo` `narrate` | The player only, or the logout. It has no lifetime, no handler and no record: it answers nothing. |
| The NewsNet edition (`gm.gm_news`, Read Headline) | the terminal's menu | The player only, or the logout. It has no lifetime, no handler and no record. |

The bridge opens no other window, and there is no separate reward window: the
service's reward choices are ordinary `ask kind=list` pages, and they end
exactly as every `ask` window does. Nor is there a conversation window.

Closing an `ask` window closes the page on the client (`forceCloseSUIPage`,
which also drops it on the game server, so a click the client still sends
reaches no handler) and then drops its record (`gm_ask.<page id>` and its place
in `gm_ask.pids`). A close at its time, at the end of its lease, by
`action=close`, at a handback clean or at a logout writes no `answer` event:
the service records the question's end itself.

A click answers only when all of these hold when it arrives
(`gmBridgeAnswer`); otherwise its window is closed, its record dropped, and
nothing is written:

- the window is still in its time: each window keeps its end as game time in
  whole seconds (`gm_ask.<page id>.ends`, the time it opened plus `seconds`),
  and a click at or after it is too late. The game's delayed messages are due
  at the same second and can run later under load (`MessageToQueue` delivers a
  message only once its whole-second time is strictly below the frame's), so a
  click that comes before `gmBridgeAskEnd` has run can still be past the end;
- the window's lease (`gm_ask.<page id>.lease`) is still live. A click between
  the lease's end and the next 30 second look is refused the same way;
- no close of it has failed (below).

The first click that answers forgets its window and closes every other window
open for the same question id before its one `answer` event (the service may
open one question on two pages): one question gives one answer.

The player's authoritative game server checks these conditions when it
handles the forwarded open request. The console replies `OK <id> accepted`
on dispatch. A refusal comes back as a `result` event with the same request
id and `ok: false`.

- Without a live lease, `ask` open fails with
  `ask: this game server holds no live lease; no window opens` and
  `narrate how=timer` fails with
  `narrate: this game server holds no live lease; no window opens`.
- With a live lease, both opens fail during a handback clean of the
  character with
  `a handback clean of this character is running; no window opens until it ends`.
- If the question's end cannot be queued, `ask` closes the window again
  and fails with `the window could not be given its time; closed again`.

`ask action=close` works during a clean and without a lease. The clean closes the windows in its first
phase and once more right before it detaches the observer; if a page still
cannot be closed then, the clean fails
(`handback <Name> failed: a window could not be closed (page=<ids>), after <n> objects cleaned; the observer stays`)
and the observer stays, so no page is left without its handler and its end. `ask action=close` answers the result
`closed ask=<id> page=<page id>[,...]`, or `no window ask=<id>` (also ok) when
none of that question is open.

`forceCloseSUIPage` fails only for a page the game no longer has or a player
whose client is not connected; a property set on the page tells the two apart,
as for the countdown bar. A page that is gone drops its record. An `ask` page
that is still there keeps its record, marked `gm_ask.<page id>.closing`: it
answers nothing, and its end, the next look and a handback clean close it
again. The countdown bar keeps its id when it cannot be closed (as before),
and the look tries again 30 seconds later. The logout drops every record and
the bar's id (the engine drops the player's pages).

The look is queued at most once: the bridge asks the game whether
`gmBridgeWindowLook` is queued on the player (`hasMessageTo`), and keeps a
marker (`gm_window.look`, the game time it queued one) only for the rest of
that second, since a message sent in a frame joins the object's queue at the
frame's end. A failed `messageTo` clears the marker, and so do the handback
clean and the logout. A script variable survives a detach of the observer
while the look it stood for does not reach a handler, so the marker alone is
never trusted.

When the character's authority moves to another game server process (a
server crossing, a planet change), its page ids, its script variables (the
`gm_ask` records, the bar's id, the marker) and its queued messages (each
window's end, the look) move with it. Each game server process has its own
lease, with its own id, kept in that process's memory. So a window opened under
the old process's lease is closed by the destination's next look even when the
destination is leased too: its stamp is not the destination's lease id. Until
that look a click there is refused (the stamp is not the live lease), and its
end still closes it at its time.

## Task interest baseline

For an already completed quest, a task interest returns
`quest=complete task=none`. The bridge only reports task state while the
quest is active, so `task=none` here says nothing about whether that task
was completed.

## What a placed creature pays (bridge 10)

A creature `spawn`, `scene`, `world` (`kind=npc`) or a `lair` places gives **no loot**
unless the call says `loot=stock`, and **the game's own combat experience** unless it
says `xp=none`. Each mark is the game's own objvar, set as the creature is made, before
anything can fight it, and read at its death:

- `atmosphericFlight.npcNoLoot` (the default; left off with `loot=stock`): `ai.ai`
  (`aiCorpsePrepared`) adds nothing to the corpse (credits, items, the collection item,
  the rare chest, Chronicles loot, cards), and `library.corpse` refuses looting it and
  harvesting it. It does not stop what the kill itself gives: kill collections, badges
  and quest counters reached through `receiveCreditForKill` (`xp.grantQuestKillCredit`),
  and any award a creature template's own death script makes.
- `combat.zeroXP` (only with `xp=none`): `xp.assessCombatResults` grants no combat
  experience, and with it no ground war points, no faction or standing change, no beast
  experience and no harvest-droid registration of the kill; `atmospheric_npc_targets`
  refuses the creature as an atmospheric flight target and `atmospheric_base_turret`
  gives no Restuss turret credit for it.

A keeper or a lair keeps the choice (objvars `gm_payout.noLoot`, `gm_payout.noXp`) for
what it makes later. A lair's creatures are marked by `gm.gm_lair` as the lair makes
them, the boss before its `startCombat`; with `xp=none` its objective gets
`combat.zeroXP` too, since destroying it pays combat experience through the same check
(`systems.combat.credit_for_kills`), and it never gets the no-loot mark (it leaves no
corpse).

An object `world` or `prop` would place whose template has scripts of its own is
destroyed again and refused unless the call says `scripts=keep`: no Java native reads
a template's scripts before it is made, so the template's `OnAttach` and
`OnInitialize` have run once before the refusal, which says so and logs one line
naming the template. Anything those scripts made (another object, a map location) is
not the bridge's and is not tracked; the service reads a template's scripts before it
sends, so this is the second check.

## What outlives the bridge

The `handback` verb states it: on a character, the bridge's
scripts (`gm.gm_bridge_player`, saved in the character's script list) and the
`invulnerable` objvar of `act invulnerable`; on the objects of its inventory
and datapad, a script of the bridge or one of its objvar roots (`gm_chronicle`,
`gm_prop`, `gm_world`, `gm_world_keeper`, `gm_actor`, `gm_lease`, `gm_payout`), as on a Chronicle
holocron, active, completed or returned. `handback action=clean` removes those
(not `invulnerable`, which the game's own GM command also sets), reads everything
again, and only then detaches the observer; without a player it puts the game
server it reached in handback mode, which ENDS the bridge's lease there exactly as
`lease action=off` does (what it placed removes itself, no observer writes an event,
and a renewal is refused while the mode is on), cleans every character that game
server is authoritative for, and a character whose login or arrival is there later
is cleaned after it. It answers `mode=1 lease=0 queued=<n> scene=<scene>`. A
character who never logs in on that game server while the scripts are installed and
the mode is on keeps `gm.gm_bridge_player` in its saved script list.
`handback action=resume` (no player) only ends the mode: it takes no lease and
attaches nothing again. The observer comes back at each character's next login
(`base_player.OnLogin`), and the lease when the service renews it (the operator
switches the game master on). The jobs the mode queued end `stopped`. Whoever can run `ServerConsole` against
CentralServer's console port can call `handback`, like every verb, without a
lease: in the game master's stacks that is whoever can run a command in the game's
container (the service does it with `docker exec`); no player and no in-game
command reaches it. Read without a player,
`handback` states the login message (`galaxyMessage` on the Tatooine planet
object) and whether the mode is on; `motd action=clear` clears it. Waypoints, quest steps, collection slots, skills and
items the bridge granted are the game's own state and stay: from bridge 10 that includes the
objects a loot grant (`grant kind=loot`) rolled into an inventory, and a perform task's kind of
performance (objvar `what` in the task's data on the Chronicle quest item, read by the game's own
`pgc_quests`). `world action=read` keeps nothing.

Game verification covers name validation and chat delivery, first and repeat
login and logout, a survey event alongside the stock waypoint, current and
expired NewsNet editions, and the actor, prop, keeper and Chronicle lifecycles.
