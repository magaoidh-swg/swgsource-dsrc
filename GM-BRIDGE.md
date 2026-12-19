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
| `script/gm/gm_bridge_player.java` | Attached once by `base_player.OnLogin` and retained across logins. `OnAttach` covers the first login, subsequent triggers emit login and logout, and `gmBridgeDo` runs player verbs. It also observes survey, chat report, and other player events. |
| `script/gm/gm_actor.java` | Attached when the bridge spawns an actor directly or a world keeper spawns a cast member. Handles actor triggers and `gmActorDo`. The script goes with the actor on expiry, explicit despawn, or keeper cleanup. |
| `script/gm/gm_prop.java` | Attached by the player handler to a search prop. Handles the radial action or container open. Discovery or expiry destroys the prop and its attachment. |
| `script/gm/gm_world.java` | Attached by the world verb to the keeper object for managed cast. Its timer maintains the cast and its destroy trigger cleans up living children. Explicit world removal also cleans up the children. The keeper and its cast are transient. |
| `script/gm/gm_chronicle.java` | Attached by `watchChronicle` to the game's Chronicle quest item before activation. It reports lifecycle and task events and stays with the item until destruction. An existing item returned to inventory can be used again. |
| `script/gm/gm_news.java` | Attached by the NewsNet template. It reads the edition and expiry on the planet object and handles the stock Read Headline menu action. It stays with the terminal. |
| `script/library/gm_bridge_lib.java` | Shared protocol, event log, and Chronicle helpers. Like other `script.library` classes, callers import it and no object attaches it. |

## Game files with bridge hooks

| File | Why the hook is here |
| --- | --- |
| `datatables/name/reserved.tab` | Reserves `gm` and `support`, the two live chat destinations. The engine lowercases the patterns and input. A blank `matchWholeName` searches each space-delimited word, and `1` searches the entire input. The engine uses a PCRE search in either mode. Anchors make these whole-word rules, following stock entries such as `^soe$`. The stock `csr`, `producer`, and `designer` entries also match substrings. `name_declined_reserved` follows the stock staff-role entries. |
| `script/base_class.java` | The four-string `chatSendInstantMessage` overload sits beside the stock wrapper for the same native call. The stock three-argument form derives its sender from the current object. The console `tell` handler supplies the chat sender explicitly. |
| `script/player/base/base_player.java` | The existing `OnLogin` trigger attaches the observer if absent and carries on with normal login. The observer's triggers return `SCRIPT_CONTINUE` so other player scripts still run. |
| `script/item/survey_tool/survey_tool_script.java` | `finalizeSurvey` records the selected resource on the player as it queues the native survey. The engine's later `OnSurveyDataReceived` callback supplies the grid but has no resource argument. The player observer consumes the value and lets the stock waypoint trigger run. |
| `object/tangible/terminal/terminal_newsnet.tpf` | Adds the bridge to the single server NewsNet template's existing `scripts` list. Attaching it last gives its trigger priority. It returns `SCRIPT_OVERRIDE` only when opening an unexpired edition and `SCRIPT_CONTINUE` otherwise, so the stock war headline remains available. Buildout entries that list the two stock scripts use this same template. The loader skips duplicate script names. |

Game verification covers name validation and chat delivery, first and repeat
login and logout, a survey event alongside the stock waypoint, current and
expired NewsNet editions, and the actor, prop, keeper and Chronicle lifecycles.
