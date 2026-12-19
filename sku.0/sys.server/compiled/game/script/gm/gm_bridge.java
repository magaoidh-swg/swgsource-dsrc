package script.gm;

import script.*;
import script.library.*;

import java.util.ArrayList;
import java.util.List;

/**
 * GM bridge console handlers: game any runScript gm.gm_bridge <method> <url-encoded query>.
 * Each answers one line, "OK <id> <text>" or "ERROR <id> <reason>". Player verbs go to
 * gm.gm_bridge_player on the player's server, which writes the "result" event.
 * Contract: swg-gamemaster docs/design/gm-bridge-protocol.md.
 */
public class gm_bridge extends script.base_script
{
    public gm_bridge()
    {
    }

    public String ping(String q) throws InterruptedException { return handle("ping", q); }
    public String world(String q) throws InterruptedException { return handle("world", q); }
    public String wake(String q) throws InterruptedException { return handle("wake", q); }
    public String news(String q) throws InterruptedException { return handle("news", q); }
    public String whois(String q) throws InterruptedException { return handle("whois", q); }
    public String inspect(String q) throws InterruptedException { return handle("inspect", q); }
    public String quest(String q) throws InterruptedException { return handle("quest", q); }
    public String faction(String q) throws InterruptedException { return handle("faction", q); }
    public String badge(String q) throws InterruptedException { return handle("badge", q); }
    public String collection(String q) throws InterruptedException { return handle("collection", q); }
    public String objvar(String q) throws InterruptedException { return handle("objvar", q); }
    public String inventory(String q) throws InterruptedException { return handle("inventory", q); }
    public String lots(String q) throws InterruptedException { return handle("lots", q); }
    public String broadcast(String q) throws InterruptedException { return handle("broadcast", q); }
    public String grant(String q) throws InterruptedException { return handle("grant", q); }
    public String act(String q) throws InterruptedException { return handle("act", q); }
    public String spawn(String q) throws InterruptedException { return handle("spawn", q); }
    public String qatool(String q) throws InterruptedException { return handle("qatool", q); }
    public String destroy(String q) throws InterruptedException { return handle("destroy", q); }
    public String tell(String q) throws InterruptedException { return handle("tell", q); }
    public String eval(String q) throws InterruptedException { return handle("eval", q); }
    public String scene(String q) throws InterruptedException { return handle("scene", q); }
    public String prop(String q) throws InterruptedException { return handle("prop", q); }
    public String actor(String q) throws InterruptedException { return handle("actor", q); }
    public String narrate(String q) throws InterruptedException { return handle("narrate", q); }
    public String chronicle(String q) throws InterruptedException { return handle("chronicle", q); }
    public String situation(String q) throws InterruptedException { return handle("situation", q); }
    public String hello(String q) throws InterruptedException { return handle("hello", q); }
    public String ask(String q) throws InterruptedException { return handle("ask", q); }
    public String map(String q) throws InterruptedException { return handle("map", q); }
    public String waypoint(String q) throws InterruptedException { return handle("waypoint", q); }
    public String motd(String q) throws InterruptedException { return handle("motd", q); }
    public String resource(String q) throws InterruptedException { return handle("resource", q); }
    public String place(String q) throws InterruptedException { return handle("place", q); }
    public String weather(String q) throws InterruptedException { return handle("weather", q); }
    public String holiday(String q) throws InterruptedException { return handle("holiday", q); }
    public String lair(String q) throws InterruptedException { return handle("lair", q); }
    public String timer_close(String q) throws InterruptedException { return handle("timer_close", q); }
    public String lease(String q) throws InterruptedException { return handle("lease", q); }
    public String interest(String q) throws InterruptedException { return handle("interest", q); }
    public String effect(String q) throws InterruptedException { return handle("effect", q); }
    public String handback(String q) throws InterruptedException
    {
        // bridge 10: the console's alone; not an eval's code nor another script's (see fromConsole)
        if (!fromConsole())
        {
            String id = gm_bridge_lib.parseQuery(q).getString("id");
            return err(id == null || !id.matches("[A-Za-z0-9_-]{1,40}") ? "-" : id, "handback: only the game's console calls it (not an eval, not another script)");
        }
        return handle("handback", q);
    }

    /**
     * Whether this call came from the game's console command (bridge 10): the outermost Java frame is the engine's
     * console entry (script_entry.runConsoleHandler, called from the game's C++), and no code an eval compiled is on the
     * stack. handback's actions are accepted only so. It keeps handback out of an eval's reach; it is no isolation
     * boundary: whoever may run an eval runs code in this Java VM and is trusted like an operator.
     */
    private static boolean fromConsole()
    {
        StackTraceElement[] st = new Throwable().getStackTrace();
        if (st.length == 0 || gm_bridge_lib.evalOnStack())
        {
            return false;
        }
        StackTraceElement outer = st[st.length - 1];
        return outer.getClassName().equals("script.script_entry") && outer.getMethodName().equals("runConsoleHandler");
    }

    /** The protocol this bridge speaks (swg-gamemaster docs/design/gm-bridge-protocol.md). */
    public static final int PROTOCOL = 2;
    /** The version of the bridge's scripts. Raised with every change to the bridge. */
    public static final int VERSION = 10;
    /** The longest query a request may carry, in bytes (section 1 of the protocol). */
    public static final int QUERY_MAX = 2000;

    // Console context has no self: never call base_class helpers that use getSelf() (messageTo, LOG).
    private static String handle(String method, String strParam) throws InterruptedException
    {
        String id = null;
        try
        {
            dictionary q = gm_bridge_lib.parseQuery(strParam);
            id = q.getString("id");
            if (id == null || !id.matches("[A-Za-z0-9_-]{1,40}"))
            {
                return "ERROR - missing or bad id ([A-Za-z0-9_-]{1,40})";
            }
            if ((strParam == null ? "" : strParam.trim()).getBytes(java.nio.charset.StandardCharsets.UTF_8).length > QUERY_MAX)
            {
                return err(id, "query: at most " + QUERY_MAX + " bytes");
            }
            q.put("verb", method);
            switch (method)
            {
                case "ping":
                    return ok(id, "pong");
                case "whois":
                    return doWhois(id, q);
                case "destroy":
                    return doDestroy(id, q);
                case "world":
                    return doWorld(id, q);
                case "wake":
                    return doWake(id, q);
                case "news":
                    return doNews(id, q);
                case "hello":
                    return doHello(id);
                case "map":
                    return doMap(id, q);
                case "motd":
                    return doMotd(id, q);
                case "resource":
                    return doResource(id, q);
                case "place":
                    return doPlace(id, q);
                case "weather":
                    return doWeather(id, q);
                case "holiday":
                    return doHoliday(id, q);
                case "lair":
                    return doLair(id, q);
                case "tell":
                    return doTell(id, q);
                case "actor":
                    return doActor(id, q);
                case "lease":
                    return doLease(id, q);
                case "effect":
                    // at a place: on the planet's game server; at a player: on the player's
                    return gm_bridge_lib.str(q, "player").isEmpty() ? doEffectHere(id, q) : dispatch(id, q);
                case "handback":
                    return gm_bridge_lib.str(q, "player").isEmpty() ? doHandbackHere(id, q) : dispatch(id, q);
                case "broadcast":
                    // galaxy-wide needs no player; planet and area go to the named player's server
                    if (gm_bridge_lib.str(q, "scope").equals("galaxy"))
                    {
                        String text = gm_bridge_lib.str(q, "text");
                        if (text.isEmpty() || text.length() > 400)
                        {
                            return err(id, "text: 1 to 400 characters");
                        }
                        sendSystemMessageGalaxyTestingOnly(text);
                        gm_bridge_lib.writeResult(id, true, null, "broadcast to the galaxy", null);
                        return ok(id, "accepted");
                    }
                    return dispatch(id, q);
                case "eval":
                    if (!evalOn())
                    {
                        return err(id, "eval is off ([GameServer] gmBridgeEval=true turns it on)");
                    }
                    if (!gm_bridge_lib.str(q, "class").matches("e_[A-Za-z0-9_]{1,40}"))
                    {
                        return err(id, "missing or bad class (e_[A-Za-z0-9_]{1,40})");
                    }
                    return gm_bridge_lib.str(q, "player").isEmpty() ? doEvalHere(id, q) : dispatch(id, q);
                default:
                    return dispatch(id, q);
            }
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            System.err.println("gm.gm_bridge: " + t);
            t.printStackTrace();
            String msg = String.valueOf(t).replace('\n', ' ').replace('\r', ' ');
            return err(id == null || id.isEmpty() ? "-" : id, "internal: " + (msg.length() > 200 ? msg.substring(0, 200) : msg));
        }
    }

    private static String ok(String id, String text)
    {
        return "OK " + id + " " + text;
    }

    private static String err(String id, String reason)
    {
        return "ERROR " + id + " " + reason;
    }

    private static String sceneRefusal(String scene) throws InterruptedException
    {
        if (scene.isEmpty())
        {
            return "scene: needed";
        }
        String current = getCurrentSceneName();
        return scene.equals(current) ? null : "this game server runs " + current + ", not " + scene;
    }

    private static String doWhois(String id, dictionary q) throws InterruptedException
    {
        obj_id player = getPlayerIdFromFirstName(gm_bridge_lib.str(q, "player").toLowerCase());
        if (!isIdValid(player))
        {
            return err(id, "no such player");
        }
        return ok(id, "oid=" + gm_bridge_lib.oidString(player) + " online=" + (isPlayerConnected(player) ? "1" : "0"));
    }

    /** Hand the request to gm_bridge_player on the player's authoritative server. */
    private static String dispatch(String id, dictionary q) throws InterruptedException
    {
        String name = gm_bridge_lib.str(q, "player").toLowerCase();
        if (name.isEmpty() || name.indexOf(' ') >= 0)
        {
            // the game's lookup keeps what comes before the first space (NameManager::normalizeName): another name would match
            return err(id, "player: a character's first name, without a space");
        }
        obj_id player = getPlayerIdFromFirstName(name);
        if (!isIdValid(player))
        {
            return err(id, "no such player");
        }
        if (!isPlayerConnected(player))
        {
            return err(id, "player offline");
        }
        q.put("player", name);
        // remoteMessageTo, not messageTo: messageTo needs a self
        if (!remoteMessageTo(player, "gmBridgeDo", q.pack(), 0, false, null, null))
        {
            return err(id, "messageTo failed");
        }
        return ok(id, "accepted");
    }

    private static boolean evalOn()
    {
        return "true".equalsIgnoreCase(getConfigSetting("GameServer", "gmBridgeEval"));
    }

    /** A [CharacterBuilder] switch read as the builder terminal reads it (terminal_character_builder.checkConfigSetting). */
    private static boolean builderOn(String key)
    {
        String v = getConfigSetting("CharacterBuilder", key);
        return v != null && (v.equalsIgnoreCase("true") || v.equals("1"));
    }

    /**
     * What this bridge is: "protocol=<n> bridge=<n> verbs=<a,b,...> eval=<0/1> scene=<scene> scripted=refuse
     * builder=<0/1> builderCredits=<0/1>". The verbs are the methods the console can call on this class, so
     * the list cannot fall behind.
     * scripted=refuse (bridge 10): an object "world" or "prop" would place whose template has scripts of its own
     * is destroyed again and refused unless the call says scripts=keep.
     * builder, builderCredits: [CharacterBuilder] builderEnabled and creditsEnabled are on (bridge 8).
     * From bridge 10: "lease=<0/1> leaseLeft=<s> interestCap=<n> reserved=gm:<0/1>,support:<0/1>": this game
     * server's lease (see doLease), the most interests a character keeps, and whether the game refuses the
     * two names players tell (datatables/name/reserved.tab), read with the game's own name check;
     * "chroniclePerform=1 lootGrant=1": "chronicle" takes perform relics, which gm.gm_chronicle completes,
     * and "grant" takes kind=loot; "payout=loot:none,xp:stock": what spawn, scene, world (kind=npc) and lair place
     * gives no loot unless the call says loot=stock, and the game's own experience unless it says xp=none;
     * "handbackClean=1 handbackMode=<0/1>": handback takes action=clean and resume, and whether this game server
     * is in handback mode; "askEnds=1": ask takes seconds and action=close, and its windows and the countdown bar
     * close on the client at their time, at the end of their lease and at a handback clean; "gcwPending=1":
     * gcw_status names this game server's grants the game's score does not show yet; "leaseOpens=1":
     * ask opens and countdown bars require a live lease on the player's game server.
     */
    private static String doHello(String id)
    {
        List<String> verbs = new ArrayList<>();
        for (java.lang.reflect.Method m : gm_bridge.class.getDeclaredMethods())
        {
            if (java.lang.reflect.Modifier.isPublic(m.getModifiers()) && m.getReturnType() == String.class
                    && m.getParameterCount() == 1 && m.getParameterTypes()[0] == String.class)
            {
                verbs.add(m.getName());
            }
        }
        java.util.Collections.sort(verbs);
        return ok(id, "protocol=" + PROTOCOL + " bridge=" + VERSION + " verbs=" + String.join(",", verbs) + " eval=" + (evalOn() ? "1" : "0")
                + " scene=" + getCurrentSceneName() + " scripted=refuse builder=" + (builderOn("builderEnabled") ? "1" : "0")
                + " builderCredits=" + (builderOn("creditsEnabled") ? "1" : "0")
                + " " + leaseLine(false) + " interestCap=" + gm_bridge_player.INTEREST_MAX
                + " reserved=gm:" + (isNameReserved("gm") ? "1" : "0") + ",support:" + (isNameReserved("support") ? "1" : "0")
                + " chroniclePerform=1 lootGrant=1 payout=loot:none,xp:stock handbackClean=1 handbackMode=" + (gm_bridge_lib.handbackMode() ? "1" : "0")
                + " askEnds=1 gcwPending=1 leaseOpens=1");
    }

    /** "lease=<0/1> leaseLeft=<s>", or with scene "lease=<0/1> left=<s> scene=<scene>": the clock read once. */
    private static String leaseLine(boolean reply)
    {
        long millis = (Long)gm_bridge_lib.leaseNow()[0];
        boolean on = millis > 0L;
        int left = gm_bridge_lib.leaseSeconds(millis);
        return reply ? "lease=" + (on ? "1" : "0") + " left=" + left + " scene=" + getCurrentSceneName()
                : "lease=" + (on ? "1" : "0") + " leaseLeft=" + left;
    }

    /**
     * The bridge's lease on this game server (bridge 10). No player. It holds for the game server the
     * line is sent to (each game server has its own; "game enumerate" lists them), in that game server's
     * memory: a game server starts without one. While it runs, the bridge observes players (login,
     * logout, survey, report, Chronicle, scene and prop events, interests) and what it placed stands.
     * Without it the bridge writes none of those events, refuses to place anything or to keep an
     * interest, and what it placed removes itself within LEASE_LOOK seconds (gm.gm_lease). A renew of a
     * live lease keeps its id; a renew that finds none (the first, after off, after a lapse) starts a new
     * id, and whatever was placed under an earlier one goes even so (gm_bridge_lib.leasePlaced).
     *   renew: ttl (60 to 3600 seconds from now); answers "lease=1 left=<ttl> scene=<scene>". Refused while this game
     *          server is in handback mode: "handback: this game server is in handback mode (handback action=resume first)".
     *   off:   ends it now; answers "lease=0 left=0 scene=<scene>"
     *   get:   answers "lease=<0/1> left=<s> scene=<scene>"
     */
    private static String doLease(String id, dictionary q) throws InterruptedException
    {
        String action = gm_bridge_lib.str(q, "action");
        if (action.equals("renew"))
        {
            if (gm_bridge_lib.handbackMode())
            {
                return err(id, "handback: this game server is in handback mode (handback action=resume first)");
            }
            String ttlText = gm_bridge_lib.str(q, "ttl");
            int ttl = ttlText.matches("[0-9]{1,5}") ? Integer.parseInt(ttlText) : -1;
            if (ttl < gm_bridge_lib.LEASE_MIN || ttl > gm_bridge_lib.LEASE_MAX)
            {
                return err(id, "ttl: 60 to 3600 seconds");
            }
            gm_bridge_lib.setLease(ttl);
        }
        else if (action.equals("off"))
        {
            gm_bridge_lib.setLease(0);
        }
        else if (!action.equals("get"))
        {
            return err(id, "action: renew, off or get");
        }
        return ok(id, leaseLine(true));
    }

    /**
     * An effect at a place on this planet (bridge 10), for the players near it. No player. It runs on the
     * game server of the scene. name: an immediate_effect row of the game's storyteller table (its 26 rows,
     * st_ie_...), whose file it plays; scene, x, z; range (16 to 165 m, default 80): who is sent it.
     * Places no object and keeps nothing. Answers "played=<name> file=<file> scene=<scene> x=<x> z=<z> players=<n>".
     */
    private static String doEffectHere(String id, dictionary q) throws InterruptedException
    {
        String scene = gm_bridge_lib.str(q, "scene");
        String sceneWhy = sceneRefusal(scene);
        if (sceneWhy != null)
        {
            return err(id, sceneWhy);
        }
        String name = gm_bridge_lib.str(q, "name");
        String[] file = new String[1];
        String why = gm_bridge_lib.effectFile(name, file);
        if (why != null)
        {
            return err(id, why);
        }
        if (gm_bridge_lib.str(q, "x").isEmpty() || gm_bridge_lib.str(q, "z").isEmpty())
        {
            return err(id, "x and z: where on the planet's ground");
        }
        for (String key : new String[] { "x", "z", "range" })
        {
            if (!gm_bridge_lib.wholeOrAbsent(q, key))
            {
                return err(id, key + ": a whole number");
            }
        }
        float x = gm_bridge_lib.num(q, "x", 0, -8000, 8000);
        float z = gm_bridge_lib.num(q, "z", 0, -8000, 8000);
        int range = gm_bridge_lib.num(q, "range", gm_bridge_lib.EFFECT_RANGE, gm_bridge_lib.EFFECT_RANGE_MIN, gm_bridge_lib.EFFECT_RANGE_MAX);
        int players = gm_bridge_lib.playEffect(file[0], new location(x, getHeightAtLocation(x, z), z, scene), range);
        return ok(id, "played=" + name + " file=" + file[0] + " scene=" + scene + " x=" + (int)x + " z=" + (int)z + " players=" + players);
    }

    /**
     * handback without a player (bridge 10), on the game server the line is sent to (game <pid>). No lease is needed.
     * Only from the console (handback, fromConsole).
     *   read (or no action): what the bridge changed that the game keeps for everyone, so its removal can be
     *          checked. The only such change is the login message (the objvar galaxyMessage on the Tatooine planet
     *          object, set by "motd"; the game's own /setLoginMessage sets the same, so it may not be the bridge's).
     *          Answers "motd=<0/1> mode=<0/1> scene=<scene>", mode being handback mode here. Read only.
     *   clean: handback mode on for this game server only (in its memory: gm_bridge_lib.handbackModeId, a new id), and
     *          the lease here ended, exactly as "lease action=off" ends it: what the bridge placed removes itself within
     *          LEASE_LOOK seconds and no observer writes an event; while the mode is on a renewal is refused. Then a
     *          clean job queued for each character this game server is authoritative for (the players of its world,
     *          getAllPlayers over the whole planet, each one present here), HANDBACK_BATCH a second: the n-th
     *          character's message is sent 1 + n / HANDBACK_BATCH seconds later (never inside this call), stamped with
     *          the mode's id and this process's token, and the character carries the mode it was queued in
     *          (gm_bridge_player.HANDBACK_QUEUED). Each ends in one "handback" event (gm_bridge_player). A character
     *          whose login or arrival is on this game server while the mode is on is cleaned the same way.
     *          Answers "mode=1 lease=0 queued=<n> scene=<scene>".
     *   resume: handback mode off for this game server, and nothing else: no lease is taken and nothing is attached
     *          again (the observer comes back at each character's next login, the lease when the service renews it).
     *          The jobs still queued or running end "stopped". Answers "mode=0 scene=<scene>".
     */
    private static String doHandbackHere(String id, dictionary q) throws InterruptedException
    {
        String action = gm_bridge_lib.str(q, "action");
        if (action.equals("resume"))
        {
            setHandbackMode(null);
            return ok(id, "mode=0 scene=" + getCurrentSceneName());
        }
        if (action.equals("clean"))
        {
            String mode = setHandbackMode(id);
            gm_bridge_lib.setLease(0); // the mode ends the lease here, as lease action=off does
            String scene = getCurrentSceneName();
            String proc = gm_bridge_lib.processToken();
            obj_id[] near = getAllPlayers(new location(0, 0, 0, scene), HANDBACK_REACH);
            int queued = 0;
            for (obj_id p : near == null ? new obj_id[0] : near)
            {
                if (!gm_bridge_lib.present(p, true))
                {
                    continue; // only the characters this game server is authoritative for
                }
                dictionary d = new dictionary();
                d.put("id", id);
                d.put("mode", mode);
                d.put("proc", proc);
                // remoteMessageTo, not messageTo: messageTo needs a self; a delay of a second at least, never inline
                if (remoteMessageTo(p, "gmHandbackClean", d.pack(), 1 + queued / HANDBACK_BATCH, false, null, null))
                {
                    utils.setScriptVar(p, gm_bridge_player.HANDBACK_QUEUED, mode);
                    ++queued;
                }
            }
            return ok(id, "mode=1 lease=0 queued=" + queued + " scene=" + scene);
        }
        if (!action.isEmpty() && !action.equals("read"))
        {
            return err(id, "action: read, clean or resume");
        }
        obj_id planet = getPlanetByName("tatooine");
        if (!isIdValid(planet))
        {
            return err(id, "this game server has no tatooine planet object");
        }
        return ok(id, "motd=" + (hasObjVar(planet, MOTD_VAR) ? "1" : "0") + " mode=" + (gm_bridge_lib.handbackMode() ? "1" : "0") + " scene=" + getCurrentSceneName());
    }

    /** Turn handback mode on with a new id (returned), or off (null; returns ""). The console's alone (doHandbackHere). */
    private static String setHandbackMode(String requestId)
    {
        if (requestId == null)
        {
            System.clearProperty(gm_bridge_lib.HANDBACK_PROPERTY);
            return "";
        }
        String modeId = requestId + "." + System.currentTimeMillis();
        System.setProperty(gm_bridge_lib.HANDBACK_PROPERTY, modeId);
        return modeId;
    }

    /** handback action=clean without a player: at most this many characters' clean jobs start in one second. */
    public static final int HANDBACK_BATCH = 10;
    /** handback action=clean without a player: the radius from the planet's centre that covers all of it (metres). */
    public static final float HANDBACK_REACH = 12000.0f;

    /** A row of the engine's table of map categories. The engine refuses an unknown one without a word. */
    private static boolean isMapCategory(String name)
    {
        return name.matches("[a-z_]{1,48}") && dataTableSearchColumnForString(name, "name", "datatables/player/planet_map_cat.iff") >= 0;
    }

    /**
     * A place on this planet's map, for every player. No player. It runs on the game server the
     * request was sent to, which must be the one that runs the scene. The place hangs on an object
     * the "world" verb placed here (an object, or the keeper of an npc change) and is where that
     * object stands. The game does not save it (MLT_DYNAMIC): the caller adds it again after a
     * restart. Removing the object with "world" takes its place off the map too.
     *   add:    scene, oid, name (1 to 40 characters), category (a row of planet_map_cat), sub
     *           (optional, another row); answers "added=<oid> category=<category> x=<x> z=<z>"
     *   remove: scene, oid; answers "removed=<oid>"
     *   check:  scene, oid; answers "on=0", or "on=1 category=<category> x=<x> z=<z> name=<name>"
     */
    private static String doMap(String id, dictionary q) throws InterruptedException
    {
        String action = gm_bridge_lib.str(q, "action");
        if (!action.equals("add") && !action.equals("remove") && !action.equals("check"))
        {
            return err(id, "action: add, remove or check");
        }
        String scene = gm_bridge_lib.str(q, "scene");
        String sceneWhy = sceneRefusal(scene);
        if (sceneWhy != null)
        {
            return err(id, sceneWhy);
        }
        String oid = gm_bridge_lib.str(q, "oid");
        if (!oid.matches("[1-9][0-9]{0,18}"))
        {
            return err(id, "missing or bad oid");
        }
        obj_id o = getObjIdWithNull(Long.parseLong(oid));
        // only what the world verb placed
        if (!isIdValid(o) || !exists(o) || !hasObjVar(o, WORLD_VAR))
        {
            return err(id, "oid: not an object the world verb placed on this game server");
        }
        if (action.equals("check"))
        {
            map_location on = getPlanetaryMapLocation(o);
            return ok(id, on == null ? "on=0" : "on=1 category=" + on.getCategory() + " x=" + on.getX() + " z=" + on.getY() + " name=" + oneLine(on.getLocationName(), 80));
        }
        if (action.equals("remove"))
        {
            removePlanetaryMapLocation(o);
            return ok(id, "removed=" + oid);
        }
        String name = gm_bridge_lib.str(q, "name");
        if (name.isEmpty() || name.length() > 40)
        {
            return err(id, "name: 1 to 40 characters");
        }
        String category = gm_bridge_lib.str(q, "category");
        String sub = gm_bridge_lib.str(q, "sub");
        if (!isMapCategory(category) || (!sub.isEmpty() && !isMapCategory(sub)))
        {
            return err(id, "category and sub: rows of planet_map_cat (poi, camp, city, cantina, ...)");
        }
        location at = getWorldLocation(o);
        if (!addPlanetaryMapLocation(o, name, (int)at.x, (int)at.z, category, sub, MLT_DYNAMIC, 0))
        {
            return err(id, "the game refused the place");
        }
        return ok(id, "added=" + oid + " category=" + category + " x=" + (int)at.x + " z=" + (int)at.z);
    }

    /** The objvar on the Tatooine planet object that holds the galaxy's login message (gm.cmd, cmdSetGalaxyMessage). */
    public static final String MOTD_VAR = "galaxyMessage";

    /**
     * The message the game shows every player at login, and on /motd (player.base.base_player).
     * No player; any game server. It is the game's own objvar on the Tatooine planet object, set
     * as the game's /setLoginMessage command sets it, so the game saves it and it is still there
     * after a restart, until it is cleared.
     *   set:   text (1 to 500 characters); answers "set chars=<n>"
     *   clear: the game shows its own welcome line again; answers "cleared"
     *   get:   answers "set=0", or "set=1 text=<text>"
     */
    private static String doMotd(String id, dictionary q) throws InterruptedException
    {
        String action = gm_bridge_lib.str(q, "action");
        obj_id planet = getPlanetByName("tatooine");
        if (!isIdValid(planet))
        {
            return err(id, "this game server has no tatooine planet object");
        }
        if (action.equals("get"))
        {
            return ok(id, hasObjVar(planet, MOTD_VAR) ? "set=1 text=" + oneLine(getStringObjVar(planet, MOTD_VAR), 600) : "set=0");
        }
        if (action.equals("clear"))
        {
            removeObjVar(planet, MOTD_VAR);
            return ok(id, "cleared");
        }
        if (!action.equals("set"))
        {
            return err(id, "action: set, clear or get");
        }
        String text = gm_bridge_lib.str(q, "text");
        if (text.isEmpty() || text.length() > 500)
        {
            return err(id, "text: 1 to 500 characters");
        }
        setObjVar(planet, MOTD_VAR, text);
        return ok(id, "set chars=" + text.length());
    }

    /** How many steps the search for the richest point takes from its centre to its edge, each way. */
    public static final int RICHEST_STEPS = 32;

    /**
     * Read-only: how rich the ground is in one resource type. No player. It runs on the game server
     * the request was sent to, which must be the one that runs the scene: the density map is the
     * one of that server's planet.
     *   density: scene, type (a resource type's name), x, z; answers
     *            "type=<name> scene=<scene> x=<x> z=<z> density=<0.000 to 1.000>"
     *   richest: scene, type, and optionally x, z (the centre, default 0 0) and range (320 to 8000 m
     *            from the centre to the edge, default 8000: the whole map). No native gives the
     *            richest point, so a grid is read: 65 by 65 points, range/32 apart (250 m for the
     *            whole map), then 21 by 21 points a tenth of that apart (25 m) around the best one;
     *            4,666 reads. Answers the same line with "step=<the finer spacing>".
     */
    private static String doResource(String id, dictionary q) throws InterruptedException
    {
        String action = gm_bridge_lib.str(q, "action");
        if (!action.equals("density") && !action.equals("richest"))
        {
            return err(id, "action: density or richest");
        }
        String scene = gm_bridge_lib.str(q, "scene");
        String sceneWhy = sceneRefusal(scene);
        if (sceneWhy != null)
        {
            return err(id, sceneWhy);
        }
        String type = gm_bridge_lib.str(q, "type");
        if (!type.matches("[A-Za-z0-9_]{1,60}"))
        {
            return err(id, "type: a resource type's name");
        }
        obj_id res = getResourceTypeByName(type);
        if (!isIdValid(res))
        {
            return err(id, "no such resource type");
        }
        if (action.equals("density") && (gm_bridge_lib.str(q, "x").isEmpty() || gm_bridge_lib.str(q, "z").isEmpty()))
        {
            return err(id, "x and z: where on the planet's ground");
        }
        float x = gm_bridge_lib.num(q, "x", 0, -8000, 8000);
        float z = gm_bridge_lib.num(q, "z", 0, -8000, 8000);
        float best = getResourceEfficiency(res, new location(x, 0.0f, z, scene));
        String step = "";
        if (action.equals("richest"))
        {
            float coarse = gm_bridge_lib.num(q, "range", 8000, 320, 8000) / (float)RICHEST_STEPS;
            // the whole square first, then a tenth of the spacing around the best point of it
            for (float[] pass : new float[][] { { coarse, RICHEST_STEPS }, { coarse / 10.0f, 10 } })
            {
                float cx = x;
                float cz = z;
                for (int i = -(int)pass[1]; i <= (int)pass[1]; ++i)
                {
                    for (int j = -(int)pass[1]; j <= (int)pass[1]; ++j)
                    {
                        float px = Math.max(-8000.0f, Math.min(8000.0f, cx + i * pass[0]));
                        float pz = Math.max(-8000.0f, Math.min(8000.0f, cz + j * pass[0]));
                        float d = getResourceEfficiency(res, new location(px, 0.0f, pz, scene));
                        if (d > best)
                        {
                            best = d;
                            x = px;
                            z = pz;
                        }
                    }
                }
            }
            step = " step=" + Math.round(coarse / 10.0f);
        }
        return ok(id, "type=" + type + " scene=" + scene + " x=" + Math.round(x) + " z=" + Math.round(z)
                + " density=" + String.format(java.util.Locale.ROOT, "%.3f", best) + step);
    }

    // The place check's thresholds, the same as swg-gamemaster's (packages/core/placecheck.ts).
    private static final float PLACE_WATER_DEPTH = 0.5f;
    private static final float PLACE_RISE_MAX = 2.5f;
    private static final float PLACE_PROBE = 3.0f;
    private static final float PLACE_INSIDE = 0.25f;
    private static final int PLACE_COVER_ALL = 511;
    private static final float PLACE_SIGHT_HEIGHT = 1.5f;
    // LineOfSightCache::checkLOS keeps canSee's first answer per looker for lineOfSightCacheDurationMs (1500, from the
    // frame's start) and target x rounded toward zero to lineOfSightLocationRoundValue (5): Location::operator< compares
    // scene, cell and x only. The x strips this bridge asked, "anchor scene x" -> { call, x, y, z of the first point },
    // kept twice as long as the cache, since its entries expire only at a frame's start.
    private static final float PLACE_SIGHT_ROUND = 5f;
    private static final long PLACE_SIGHT_SHARED_MS = 3000;
    private static final java.util.HashMap<String, double[]> PLACE_SIGHT_ASKED = new java.util.HashMap<String, double[]>();
    private static long placeBegan;
    private static final long PLACE_SEARCH_MS = 400;
    private static final float[] PLACE_RINGS = { 3f, 6f, 9f, 12f, 15f, 20f, 30f, 40f };
    private static final float[] PLACE_DX = { 0f, 0.7071f, 1f, 0.7071f, 0f, -0.7071f, -1f, -0.7071f };
    private static final float[] PLACE_DZ = { 1f, 0.7071f, 0f, -0.7071f, -1f, -0.7071f, 0f, 0.7071f };

    /**
     * Read-only: is a point a place to stand. No player. It runs on the game server of the scene. The
     * same questions and the same reply as swg-gamemaster's place checker through eval, so it works
     * with eval off: scene, pts (1 to 6 points "x,z;x,z", -8000 to 8000), and optionally anchor, an
     * object in the world here (a character who stands in the open). Answers "scene=<scene> n=<points>"
     * and, for each point, "p|x|z|h=|w=|d=|r=|c=|n=|b=|v=", then for a bad point the nearest good one
     * in rings around it as "s|..." ("s|none", or "s|late" after 400 ms), lines escaped as \n.
     * v: 1 the anchor sees the point 1.5 m above the ground, 0 not, - no anchor (or none here), ? the
     * game could not say. canSee says yes for an object that does not exist, so the anchor is checked.
     * Since bridge 6, v is not trusted, and says why: @ the point is within a building's bounds (canSee
     * asks it as a point of the open world), ~ canSee answered from its cache, for another point asked
     * shortly before with the same x rounded to 5 m. A bad point is still one canSee answered 0 for.
     */
    private static String doPlace(String id, dictionary q) throws InterruptedException
    {
        String scene = gm_bridge_lib.str(q, "scene");
        String sceneWhy = sceneRefusal(scene);
        if (sceneWhy != null)
        {
            return err(id, sceneWhy);
        }
        String[] asked = gm_bridge_lib.str(q, "pts").split(";");
        if (asked.length > 6)
        {
            return err(id, "pts: 1 to 6 points x,z");
        }
        float[][] pts = new float[asked.length][];
        for (int i = 0; i < asked.length; ++i)
        {
            String[] xz = asked[i].split(",");
            if (xz.length != 2 || !xz[0].trim().matches("-?[0-9]{1,4}(\\.[0-9]{1,16})?") || !xz[1].trim().matches("-?[0-9]{1,4}(\\.[0-9]{1,16})?"))
            {
                return err(id, "pts: 1 to 6 points x,z");
            }
            pts[i] = new float[] { Float.parseFloat(xz[0].trim()), Float.parseFloat(xz[1].trim()) };
            if (Math.abs(pts[i][0]) > 8000.0f || Math.abs(pts[i][1]) > 8000.0f)
            {
                return err(id, "pts: 1 to 6 points x,z");
            }
        }
        obj_id anchor = null;
        String from = gm_bridge_lib.str(q, "anchor");
        if (from.matches("[1-9][0-9]{0,17}"))
        {
            obj_id o = getObjIdWithNull(Long.parseLong(from));
            if (isIdValid(o) && exists(o) && isInWorld(o))
            {
                anchor = o;
            }
        }
        long began = System.currentTimeMillis();
        placeBegan = began;
        for (java.util.Iterator<double[]> it = PLACE_SIGHT_ASKED.values().iterator(); it.hasNext(); )
        {
            if (began - it.next()[0] > PLACE_SIGHT_SHARED_MS)
            {
                it.remove();
            }
        }
        StringBuilder sb = new StringBuilder();
        boolean[] bad = new boolean[1];
        for (float[] p : pts)
        {
            sb.append("p|").append(placeFacts(p[0], p[1], scene, anchor, bad)).append('\n');
            if (!bad[0])
            {
                continue;
            }
            String near = "s|none";
            for (int k = 0; k < PLACE_RINGS.length * 8; ++k)
            {
                if (System.currentTimeMillis() - began > PLACE_SEARCH_MS)
                {
                    near = "s|late";
                    break;
                }
                float px = Math.round(p[0] + PLACE_DX[k % 8] * PLACE_RINGS[k / 8]);
                float pz = Math.round(p[1] + PLACE_DZ[k % 8] * PLACE_RINGS[k / 8]);
                if (px < -8000.0f || px > 8000.0f || pz < -8000.0f || pz > 8000.0f)
                {
                    continue;
                }
                String line = placeFacts(px, pz, scene, anchor, bad);
                if (!bad[0])
                {
                    near = "s|" + line;
                    break;
                }
            }
            sb.append(near).append('\n');
        }
        return ok(id, oneLine("scene=" + scene + " n=" + pts.length + "\n" + sb, 1500));
    }

    /** One point of the place check, "x|z|h=|w=|d=|r=|c=|n=|b=|v="; bad[0] says whether it is bad. A question that fails is "?". */
    private static String placeFacts(float px, float pz, String scene, obj_id anchor, boolean[] bad) throws InterruptedException
    {
        float h = Float.NaN;
        try { h = getHeightAtLocation(px, pz); } catch (Throwable t) { }
        location at = new location(px, Float.isNaN(h) ? 0f : h, pz, scene);
        int w = -1;
        try { w = isBelowWater(at) ? 1 : 0; } catch (Throwable t) { }
        float d = Float.NaN;
        if (w == 1)
        {
            try { d = getWaterTableHeight(at) - h; } catch (Throwable t) { }
        }
        float rise = Float.NaN;
        try
        {
            float most = 0f;
            for (int j = 0; j < 8; ++j)
            {
                float sh = getHeightAtLocation(px + PLACE_DX[j] * PLACE_PROBE, pz + PLACE_DZ[j] * PLACE_PROBE);
                if (Math.abs(sh - h) > most)
                {
                    most = Math.abs(sh - h);
                }
            }
            if (!Float.isNaN(h))
            {
                rise = most;
            }
        }
        catch (Throwable t) { }
        // getCoverAtLocation: a collision query of a 4 m sphere at the ground (and the surface's cover), 100 when it hits
        int c = -1;
        try
        {
            int mask = 0;
            for (int j = 0; j < 9; ++j)
            {
                float sx = j == 8 ? px : px + PLACE_DX[j] * PLACE_PROBE;
                float sz = j == 8 ? pz : pz + PLACE_DZ[j] * PLACE_PROBE;
                if (getCoverAtLocation(sx, sz) >= 99.5f)
                {
                    mask |= 1 << j;
                }
            }
            c = mask;
        }
        catch (Throwable t) { }
        // the buildings whose bounds reach the point; the one whose centre is nearest for its size
        int n = -1;
        String b = "";
        float inside = Float.MAX_VALUE;
        try
        {
            obj_id[] close = getNonCreaturesInRange(at, 1f);
            n = 0;
            for (obj_id o : close == null ? new obj_id[0] : close)
            {
                try
                {
                    if (!isIdValid(o))
                    {
                        continue;
                    }
                    location ol = getLocation(o);
                    if (ol == null || isIdValid(ol.cell))
                    {
                        continue;
                    }
                    n++;
                    String tpl = getTemplateName(o);
                    tpl = tpl == null ? "" : tpl;
                    if (!isGameObjectTypeOf(getGameObjectType(o), GOT_building) && !tpl.contains("/building/"))
                    {
                        continue;
                    }
                    float radius = getObjectCollisionRadius(o);
                    float dist = (float)Math.sqrt((ol.x - px) * (ol.x - px) + (ol.z - pz) * (ol.z - pz));
                    float share = radius > 0f ? dist / radius : Float.MAX_VALUE / 2f;
                    if (share < inside)
                    {
                        inside = share;
                        String name = tpl.replace("object/building/", "").replace(".iff", "").replace('|', ' ').replace(':', ' ');
                        name = name.length() > 40 ? name.substring(name.length() - 40) : name;
                        b = name + ":" + (Math.round(dist * 10f) / 10f) + ":" + (Math.round(radius * 10f) / 10f);
                    }
                }
                catch (Throwable t) { }
            }
        }
        catch (Throwable t) { }
        int v = -1;
        String untrusted = "";
        if (anchor != null)
        {
            float py = (Float.isNaN(h) ? 0f : h) + PLACE_SIGHT_HEIGHT;
            String key = anchor + " " + scene + " " + (px - px % PLACE_SIGHT_ROUND);
            double[] first = PLACE_SIGHT_ASKED.get(key);
            if (first == null)
            {
                PLACE_SIGHT_ASKED.put(key, new double[] { placeBegan, px, py, pz });
            }
            else if (first[0] != placeBegan || first[1] != px || first[2] != py || first[3] != pz)
            {
                // the same point again is its own answer only within one call: one frame, where the cache does not expire
                untrusted = "~";
            }
            if (inside <= 1f)
            {
                untrusted = "@";
            }
            try { v = canSee(anchor, new location(px, py, pz, scene)) ? 1 : 0; } catch (Throwable t) { }
        }
        bad[0] = (w == 1 && !(d < PLACE_WATER_DEPTH)) || rise > PLACE_RISE_MAX || (c == PLACE_COVER_ALL && n > 0) || inside <= PLACE_INSIDE || v == 0;
        return (Math.round(px * 10f) / 10f) + "|" + (Math.round(pz * 10f) / 10f)
                + "|h=" + (Float.isNaN(h) ? "?" : String.valueOf(Math.round(h * 10f) / 10f))
                + "|w=" + (w < 0 ? "?" : String.valueOf(w))
                + "|d=" + (w == 0 ? "-" : Float.isNaN(d) ? "?" : String.valueOf(Math.round(d * 10f) / 10f))
                + "|r=" + (Float.isNaN(rise) ? "?" : String.valueOf(Math.round(rise * 10f) / 10f))
                + "|c=" + (c < 0 ? "?" : String.valueOf(c))
                + "|n=" + (n < 0 ? "?" : String.valueOf(n))
                + "|b=" + b
                + "|v=" + (anchor == null ? "-" : !untrusted.isEmpty() ? untrusted : v < 0 ? "?" : String.valueOf(v));
    }

    /** The game's weathers by index (setWeatherData), with the wind the game's /admin setWeather (gm.cmd) gives each. */
    public static final String[] WEATHERS = { "clear", "mild", "heavy", "severe" };
    private static final float[] WEATHER_WIND = { 0.01f, 0.02f, 0.52f, 0.95f };
    /** Script variable on the planet object: the index of the weather this verb last set. */
    public static final String WEATHER_VAR = "gm_weather";

    /**
     * A planet's weather, set as the game's /admin setWeather sets it. No player. It runs on the game
     * server of the scene: setWeatherData sets the weather of this game server's planet. The game does
     * not save the weather and starts every planet clear; a player gets a change at the next time
     * sync, within about 30 seconds. No native reads the weather back, so this verb keeps what it set
     * in a script variable on the planet object, gone with a restart as the weather is.
     *   get: scene; answers "scene=<scene> weather=<name> by=<verb|start>". by=verb: this verb set it.
     *        by=start: it has not since this game server started, and the game starts clear. A
     *        weather set in game with /admin setWeather is not seen.
     *   set: scene, weather (clear, mild, heavy, severe); answers "set scene=<scene> weather=<name>
     *        was=<name> by=<verb|start>", was and by being what get answered just before.
     */
    private static String doWeather(String id, dictionary q) throws InterruptedException
    {
        String action = gm_bridge_lib.str(q, "action");
        if (!action.equals("get") && !action.equals("set"))
        {
            return err(id, "action: get or set");
        }
        String scene = gm_bridge_lib.str(q, "scene");
        String sceneWhy = sceneRefusal(scene);
        if (sceneWhy != null)
        {
            return err(id, sceneWhy);
        }
        obj_id planet = getPlanetByName(scene);
        if (!isIdValid(planet))
        {
            return err(id, "this game server has no " + scene + " planet object");
        }
        String by = utils.hasScriptVar(planet, WEATHER_VAR) ? "verb" : "start";
        String was = WEATHERS[Math.max(0, Math.min(3, utils.getIntScriptVar(planet, WEATHER_VAR)))];
        if (action.equals("get"))
        {
            return ok(id, "scene=" + scene + " weather=" + was + " by=" + by);
        }
        int index = java.util.Arrays.asList(WEATHERS).indexOf(gm_bridge_lib.str(q, "weather"));
        if (index < 0)
        {
            return err(id, "weather: clear, mild, heavy or severe");
        }
        if (!setWeatherData(index, WEATHER_WIND[index], WEATHER_WIND[index]))
        {
            return err(id, "the game could not set the weather");
        }
        utils.setScriptVar(planet, WEATHER_VAR, index);
        return ok(id, "set scene=" + scene + " weather=" + WEATHERS[index] + " was=" + was + " by=" + by);
    }

    /** The holidays script.event.holiday_controller knows; each is its universe-wide event and its [GameServer] key. */
    private static final String[] HOLIDAYS = {"halloween", "lifeday", "loveday", "empireday_ceremony"};

    /** A holiday's key is on as holiday_controller reads it: "true" or "1". */
    private static boolean holidayKeyOn(String name)
    {
        String value = getConfigSetting("GameServer", name);
        return value != null && (value.equals("true") || value.equals("1"));
    }

    /**
     * A shipped holiday, switched the way holiday_controller does it: the universe-wide event,
     * kept on Tatooine's planet object (every game server holds a copy). action list, start or
     * stop; name for the last two. start is refused when the game was not started with the
     * holiday's key, as the controller refuses it. Every answer ends with "running=<events>
     * keys=<name>:<0|1>,...", running being read after the call.
     */
    private static String doHoliday(String id, dictionary q) throws InterruptedException
    {
        String action = gm_bridge_lib.str(q, "action");
        if (!action.equals("list") && !action.equals("start") && !action.equals("stop"))
        {
            return err(id, "action: list, start or stop");
        }
        String name = gm_bridge_lib.str(q, "name");
        String done = "";
        if (!action.equals("list"))
        {
            if (!java.util.Arrays.asList(HOLIDAYS).contains(name))
            {
                return err(id, "name: halloween, lifeday, loveday or empireday_ceremony");
            }
            if (action.equals("start"))
            {
                if (!holidayKeyOn(name))
                {
                    return err(id, "this game was not started with [GameServer] " + name + "=true");
                }
                startUniverseWideEvent(name);
                done = "started=" + name + " ";
            }
            else
            {
                stopUniverseWideEvent(name);
                done = "stopped=" + name + " ";
            }
        }
        List<String> keys = new ArrayList<>();
        for (String h : HOLIDAYS)
        {
            keys.add(h + ":" + (holidayKeyOn(h) ? "1" : "0"));
        }
        return ok(id, done + "running=" + getCurrentUniverseWideEvents() + " keys=" + String.join(",", keys));
    }

    /**
     * Write a "story" event: a player who has an open story with the game master is back in the
     * game. The service that keeps the stories asks for it; whatever carries the agent's
     * conversation reads the events file and wakes the agent. Nothing in the game changes.
     */
    private static String doWake(String id, dictionary q) throws InterruptedException
    {
        String player = gm_bridge_lib.str(q, "player").toLowerCase();
        String story = gm_bridge_lib.str(q, "story");
        String title = gm_bridge_lib.str(q, "title");
        if (!player.matches("[a-z'-]{2,40}"))
        {
            return err(id, "player: a character's first name");
        }
        if (!story.matches("[a-z0-9-]{3,60}"))
        {
            return err(id, "story: a story id");
        }
        if (title.length() > 80)
        {
            return err(id, "title: up to 80 characters");
        }
        gm_bridge_lib.writeEvent("story", ",\"kind\":\"returned\",\"player\":" + gm_bridge_lib.json(player) + ",\"story\":" + gm_bridge_lib.json(story)
                + ",\"title\":" + gm_bridge_lib.json(title));
        return ok(id, "written");
    }

    /**
     * The edition the NewsNet terminals of this planet show (gm.gm_news). No player. It runs on the
     * game server the request was sent to, which must be the one that runs the scene. Kept in script
     * variables on the planet object: nothing is saved, so the caller sends it again after a restart.
     *   set:   scene, title (up to 60 characters), text (1 to 1000 characters, line breaks allowed),
     *          ttl (60 to 86400 seconds: after that the terminals show the game's own headline again,
     *          unless the caller sent the edition again), and optionally stamp (the newest headline's
     *          mark, [A-Za-z0-9_.:-]{1,40}); answers "set scene=<scene> chars=<n> ttl=<s>"
     *   clear: scene; the terminals show the game's own headline again; answers "cleared scene=<scene>"
     *   get:   scene; answers "set=0 scene=<scene>", or "set=1 scene=<scene> chars=<n> left=<s> stamp=<stamp>"
     *          (stamp= is always there, empty when the edition has none)
     * The title and the text are passed through the game's text filter before they are kept (players
     * read them in a message box); chars= counts the filtered text. A scene whose planet object this
     * game server does not have (yet) is refused before anything is read or written.
     */
    private static String doNews(String id, dictionary q) throws InterruptedException
    {
        String action = gm_bridge_lib.str(q, "action");
        String scene = gm_bridge_lib.str(q, "scene");
        String sceneWhy = sceneRefusal(scene);
        if (sceneWhy != null)
        {
            return err(id, sceneWhy);
        }
        obj_id planet = getPlanetByName(scene);
        if (!isIdValid(planet))
        {
            return err(id, "planet unavailable: this game server has no planet object for " + scene);
        }
        if (action.equals("clear"))
        {
            utils.removeScriptVarTree(planet, "gm_news");
            return ok(id, "cleared scene=" + scene);
        }
        if (action.equals("get"))
        {
            int now = getCalendarTime();
            if (!gm_news.showing(planet, now))
            {
                return ok(id, "set=0 scene=" + scene);
            }
            String stamp = utils.getStringScriptVar(planet, gm_news.VAR_STAMP);
            return ok(id, "set=1 scene=" + scene + " chars=" + utils.getStringScriptVar(planet, gm_news.VAR_TEXT).length()
                    + " left=" + (utils.getIntScriptVar(planet, gm_news.VAR_UNTIL) - now) + " stamp=" + (stamp == null ? "" : stamp));
        }
        if (!action.equals("set"))
        {
            return err(id, "action: set, clear or get");
        }
        String ttlText = gm_bridge_lib.str(q, "ttl");
        int ttl = ttlText.matches("[0-9]{1,5}") ? Integer.parseInt(ttlText) : -1;
        if (ttl < 60 || ttl > 86400)
        {
            return err(id, "ttl: 60 to 86400 seconds");
        }
        String stamp = gm_bridge_lib.str(q, "stamp");
        if (!stamp.isEmpty() && !stamp.matches("[A-Za-z0-9_.:-]{1,40}"))
        {
            return err(id, "stamp: [A-Za-z0-9_.:-]{1,40}, or leave it out");
        }
        String text = gm_bridge_lib.str(q, "text");
        if (text.isEmpty() || text.length() > 1000)
        {
            return err(id, "text: 1 to 1000 characters");
        }
        String title = gm_bridge_lib.str(q, "title");
        if (title.length() > 60)
        {
            return err(id, "title: up to 60 characters");
        }
        text = pgc_quests.useFilteredQuestText(text);
        title = title.isEmpty() ? title : pgc_quests.useFilteredQuestText(title);
        utils.removeScriptVarTree(planet, "gm_news");
        if (!utils.setScriptVar(planet, gm_news.VAR_TEXT, text) || !utils.setScriptVar(planet, gm_news.VAR_TITLE, title)
                || !utils.setScriptVar(planet, gm_news.VAR_UNTIL, getCalendarTime() + ttl)
                || (!stamp.isEmpty() && !utils.setScriptVar(planet, gm_news.VAR_STAMP, stamp)))
        {
            utils.removeScriptVarTree(planet, "gm_news");
            return err(id, "the edition could not be kept on the planet object; the terminals show the game's own headline");
        }
        return ok(id, "set scene=" + scene + " chars=" + text.length() + " ttl=" + ttl);
    }

    /** The game's table of war score categories. */
    private static final String GCW_TABLE = "datatables/gcw/gcw_score_category.iff";

    /**
     * world action=gcw_status: read only, no player, any game server.
     *   region=<category>: "region=<category> imperial=<percent|unknown> points=<n>"
     *   scene=<planet>:    "scene=<planet> regions=<category>:<percent|unknown>:<points>,..." for each
     *                      gcw_region_<planet>_<n> of the table
     * Both from the game's score as it stands; bridge 10 adds " pending=<category>:<imperial|rebel>:<points>,..."
     * for what this game server granted that the score does not show yet (gcwPending).
     */
    private static String doGcwStatus(String id, dictionary q) throws InterruptedException
    {
        String region = gm_bridge_lib.str(q, "region");
        String scene = gm_bridge_lib.str(q, "scene");
        if (region.isEmpty() == scene.isEmpty())
        {
            return err(id, "region or scene: one of the two");
        }
        obj_id tatooine = getPlanetByName("tatooine");
        if (!isIdValid(tatooine))
        {
            return err(id, "this game server has no tatooine planet object, which keeps the war score");
        }
        if (!region.isEmpty())
        {
            if (!region.matches("[a-z0-9_]{3,64}") || dataTableSearchColumnForString(region, "CategoryName", GCW_TABLE) < 0)
            {
                return err(id, "region: not a war score category (gcw_region_<planet>_<n>)");
            }
            String[] status = gcwStatus(tatooine, region).split(":");
            return ok(id, "region=" + region + " imperial=" + status[0] + " points=" + status[1] + pendingWords(region, gcwPending(tatooine, region)));
        }
        if (!scene.matches("[a-z0-9_]{1,32}"))
        {
            return err(id, "scene: a planet's name");
        }
        StringBuilder out = new StringBuilder();
        StringBuilder pending = new StringBuilder();
        int rows = dataTableGetNumRows(GCW_TABLE);
        for (int row = 0; row < rows; ++row)
        {
            String category = dataTableGetString(GCW_TABLE, row, "CategoryName");
            if (category != null && category.matches("gcw_region_" + scene + "_[0-9]+"))
            {
                out.append(out.length() == 0 ? "" : ",").append(category).append(':').append(gcwStatus(tatooine, category));
                String words = pendingWords(category, gcwPending(tatooine, category));
                if (!words.isEmpty())
                {
                    pending.append(pending.length() == 0 ? words : "," + words.substring(" pending=".length()));
                }
            }
        }
        if (out.length() == 0)
        {
            return err(id, "scene: " + scene + " has no war regions");
        }
        return ok(id, "scene=" + scene + " regions=" + out + pending);
    }

    /**
     * Who holds a war score category, as "<imperial percent|unknown>:<points>", both from the same raw
     * score. The score is kept on the Tatooine planet object as the objvars gcwScore.Imp.<category> and
     * gcwScore.Reb.<category>, two numbers each, scaled by 1000 and removed when they fall to 0
     * (PlanetObject::adjustGcwImperialScore and its decay). The percent is the engine's own formula on
     * those numbers (Pvp::calculateGcwImperialScorePercentile: imperial * 100 / total, rounded down),
     * not the master guild's cached value, which can be older or absent. Under one point on both sides
     * together the engine calls it a tie; here it is "unknown".
     */
    private static String gcwStatus(obj_id tatooine, String category) throws InterruptedException
    {
        long imperial = gcwScore(tatooine, "gcwScore.Imp." + category);
        long total = imperial + gcwScore(tatooine, "gcwScore.Reb." + category);
        long points = total / 1000;
        if (total < 1000)
        {
            return "unknown:" + points;
        }
        return (imperial * 100 / total) + ":" + points;
    }

    /** One side's score of a category, as the engine adds it up: the two numbers of the objvar, each at least 0. */
    private static long gcwScore(obj_id tatooine, String objvar) throws InterruptedException
    {
        obj_id[] pair = hasObjVar(tatooine, objvar) ? getObjIdArrayObjVar(tatooine, objvar) : null;
        long sum = 0;
        for (int i = 0; pair != null && i < pair.length && i < 2; ++i)
        {
            if (pair[i] != null)
            {
                sum += Math.max(0L, pair[i].getValue());
            }
        }
        return sum;
    }

    /**
     * A GCW grant of this game server's the game has not put in its score yet (bridge 10). adjustGcwImperialScore and
     * adjustGcwRebelScore only queue the points in the planet object's memory (PlanetObject::adjustGcwImperialScore);
     * the game server that is authoritative for the Tatooine planet object adds them to the score objvars 60 seconds
     * after the first queued adjustment, and any other game server sends its queue there within 10 seconds first
     * (PlanetObject::updateGcwTrackingData). No script can read that queue or hasten it, so the bridge keeps what it
     * granted itself, as a system property of this game server's Java VM (memory only, like the lease):
     * "gm.bridge.gcw.<category>" = "<imperial points> <rebel points> <imperial raw> <rebel raw> <granted ms>", the raw
     * sums being the score objvars read when the first of them was granted, the time the latest grant's. It is the
     * game's once either raw sum has changed (the game rewrote the category: it applied its queue, or decayed it) or
     * GCW_PENDING_MS has passed since the latest grant.
     */
    private static final String GCW_PENDING = "gm.bridge.gcw.";
    private static final long GCW_PENDING_MS = 120000L;

    /** What this game server granted to category that the score does not show yet: { imperial, rebel } points, or null. */
    private static long[] gcwPending(obj_id tatooine, String category) throws InterruptedException
    {
        synchronized (System.getProperties())
        {
            String v = System.getProperty(GCW_PENDING + category);
            if (v == null)
            {
                return null;
            }
            try
            {
                String[] f = v.split(" ");
                if (System.currentTimeMillis() - Long.parseLong(f[4]) < GCW_PENDING_MS
                        && Long.parseLong(f[2]) == gcwScore(tatooine, "gcwScore.Imp." + category)
                        && Long.parseLong(f[3]) == gcwScore(tatooine, "gcwScore.Reb." + category))
                {
                    return new long[] { Long.parseLong(f[0]), Long.parseLong(f[1]) };
                }
            }
            catch (RuntimeException e)
            {
                // an unreadable record is dropped below
            }
            System.clearProperty(GCW_PENDING + category);
            return null;
        }
    }

    /** Keep a grant of points to side in category until the game's score shows it (see gcwPending). */
    private static void gcwGranted(obj_id tatooine, String category, boolean imperial, int points) throws InterruptedException
    {
        synchronized (System.getProperties())
        {
            long[] was = gcwPending(tatooine, category);
            String held = was == null ? null : System.getProperty(GCW_PENDING + category);
            String[] f = held == null ? null : held.split(" ");
            long imp = (was == null ? 0L : was[0]) + (imperial ? points : 0);
            long reb = (was == null ? 0L : was[1]) + (imperial ? 0 : points);
            // the raw sums of the first grant still waiting are kept; the time is the latest grant's
            String raw = f != null ? f[2] + " " + f[3]
                    : gcwScore(tatooine, "gcwScore.Imp." + category) + " " + gcwScore(tatooine, "gcwScore.Reb." + category);
            System.setProperty(GCW_PENDING + category, imp + " " + reb + " " + raw + " " + System.currentTimeMillis());
        }
    }

    /** " pending=<category>:<imperial|rebel>:<points>[,...]" for what gcwPending holds, "" for nothing. */
    private static String pendingWords(String category, long[] pending)
    {
        if (pending == null || (pending[0] <= 0L && pending[1] <= 0L))
        {
            return "";
        }
        String imp = pending[0] > 0L ? category + ":imperial:" + pending[0] : "";
        String reb = pending[1] > 0L ? category + ":rebel:" + pending[1] : "";
        return " pending=" + imp + (!imp.isEmpty() && !reb.isEmpty() ? "," : "") + reb;
    }

    /** Marks what the "world" verb placed; its value is the id of the change it belongs to. */
    public static final String WORLD_VAR = "gm_world";
    /** The unseen object that keeps the characters of an npc change. */
    public static final String KEEPER_TEMPLATE = "object/tangible/ground_spawning/patrol_waypoint.iff";

    /**
     * Characters and objects placed for everyone, with no player. It runs on the game server the
     * request was sent to, which must be the one that runs the scene. Nothing it makes is saved:
     * the caller remembers what it placed and places it again after a restart.
     *   place: kind=npc|object, change, scene, x, z; answers "objects=<oid>" and, for characters,
     *          "actors=<oid>,<oid>". The object of an npc change is its keeper (gm.gm_world), which
     *          is not seen in the game: it spawns the characters and puts back the defeated.
     *          Bridge 10: an object whose template has scripts of its own (a terminal's menu, a
     *          bank) is destroyed again and refused unless scripts=keep, which keeps them; either
     *          way the template's own OnAttach and OnInitialize have run inside createObject
     *          (gm_bridge_lib.scriptedRefusal). The characters of an npc change keep theirs, give no
     *          loot unless loot=stock and the game's experience unless xp=none (gm_bridge_lib.payout);
     *          the answer ends " loot=<none|stock> xp=<none|stock>", and with loot=stock " stock=" and
     *          each character's gm_bridge_lib.stockLoot.
     *   check: oids; answers "alive=<oid>,..." for those that are still there
     *   remove: oids; destroys those this verb placed (a keeper takes its characters with it, and
     *          a place the "map" verb hung on it leaves the map); answers "removed=<oid>,..."
     *   gcw:   side=imperial|rebel, points, and region (a war score category) or scene, x, z (the
     *          war region at that point); submits the points and answers "region=<name> side=<side> points=<n>".
     *          Read gcw_status separately for the score once the game has applied the points (within about 70
     *          seconds); until then gcw_status on this game server names them as pending (see gcwPending).
     *          The game saves the score and lets it decay; guards, patrols and banners that read
     *          it follow at their next spawn or check. To take it back, add the same to the other side.
     *   gcw_status: read only, any game server; region (a war score category), or scene (that planet's
     *          war regions, gcw_region_<scene>_<n>); answers "region=<name> imperial=<percent|unknown> points=<n>",
     *          or "scene=<scene> regions=<name>:<percent|unknown>:<points>,...". See gcwStatus. Bridge 10: either
     *          ends " pending=<name>:<imperial|rebel>:<points>,..." while this game server holds grants the
     *          game's score does not show yet (gcwPending), and has no such suffix otherwise.
     *   read:  bridge 10, read only, no lease; oids (1 to READ_MAX); see doWorldRead.
     */
    private static String doWorld(String id, dictionary q) throws InterruptedException
    {
        String action = gm_bridge_lib.str(q, "action");
        if (action.equals("gcw_status"))
        {
            return doGcwStatus(id, q);
        }
        if (action.equals("read"))
        {
            return doWorldRead(id, q);
        }
        if (action.equals("check") || action.equals("remove"))
        {
            StringBuilder out = new StringBuilder();
            for (String part : gm_bridge_lib.str(q, "oids").split(","))
            {
                String one = part.trim();
                if (one.isEmpty())
                {
                    continue;
                }
                if (!one.matches("[1-9][0-9]{0,18}"))
                {
                    return err(id, "bad oid " + one);
                }
                obj_id o = getObjIdWithNull(Long.parseLong(one));
                // only what this verb placed
                if (!isIdValid(o) || !exists(o) || !hasObjVar(o, WORLD_VAR))
                {
                    continue;
                }
                if (action.equals("remove"))
                {
                    if (hasScript(o, "gm.gm_world"))
                    {
                        // its OnDestroy does the same; done here too, so nothing depends on that trigger
                        for (obj_id kid : gm_world.kids(o))
                        {
                            if (isIdValid(kid) && exists(kid) && !isDead(kid))
                            {
                                destroyObject(kid);
                            }
                        }
                    }
                    removePlanetaryMapLocation(o);
                    destroyObject(o);
                }
                out.append(out.length() == 0 ? "" : ",").append(gm_bridge_lib.oidString(o));
            }
            return ok(id, (action.equals("check") ? "alive=" : "removed=") + out);
        }
        if (action.equals("gcw"))
        {
            String side = gm_bridge_lib.str(q, "side");
            if (!side.equals("imperial") && !side.equals("rebel"))
            {
                return err(id, "side: imperial or rebel");
            }
            int points = gm_bridge_lib.num(q, "points", 0, 1, 50000);
            if (gm_bridge_lib.str(q, "points").isEmpty())
            {
                return err(id, "points: 1 to 50000");
            }
            String category = gm_bridge_lib.str(q, "region");
            if (category.isEmpty())
            {
                // the war region at a point: only the game server that runs the planet knows its regions
                String where = gm_bridge_lib.str(q, "scene");
                String sceneWhy = sceneRefusal(where);
                if (sceneWhy != null)
                {
                    return err(id, sceneWhy);
                }
                if (gm_bridge_lib.str(q, "x").isEmpty() || gm_bridge_lib.str(q, "z").isEmpty())
                {
                    return err(id, "region, or x and z: which war region");
                }
                float px = gm_bridge_lib.num(q, "x", 0, -8000, 8000);
                float pz = gm_bridge_lib.num(q, "z", 0, -8000, 8000);
                region[] here = getRegionsAtPoint(new location(px, 0.0f, pz, where));
                if (here != null)
                {
                    for (region r : here)
                    {
                        if (r != null && r.getName() != null && r.getName().startsWith("gcw_region"))
                        {
                            category = r.getName();
                            break;
                        }
                    }
                }
                if (category.isEmpty())
                {
                    return err(id, "no war region at that point");
                }
            }
            if (!category.matches("[a-z0-9_]{3,64}") || dataTableSearchColumnForString(category, "CategoryName", "datatables/gcw/gcw_score_category.iff") < 0)
            {
                return err(id, "region: not a war score category (gcw_region_<planet>_<n>)");
            }
            obj_id tatooine = getPlanetByName("tatooine");
            if (isIdValid(tatooine))
            {
                gcwGranted(tatooine, category, side.equals("imperial"), points); // read before: the raw score without it
            }
            if (side.equals("imperial"))
            {
                adjustGcwImperialScore("gm_bridge", null, category, points);
            }
            else
            {
                adjustGcwRebelScore("gm_bridge", null, category, points);
            }
            return ok(id, "region=" + category + " side=" + side + " points=" + points);
        }
        if (!action.equals("place"))
        {
            return err(id, "action: place, check, remove, read, gcw or gcw_status");
        }
        String scene = gm_bridge_lib.str(q, "scene");
        String sceneWhy = sceneRefusal(scene);
        if (sceneWhy != null)
        {
            return err(id, sceneWhy);
        }
        String change = gm_bridge_lib.str(q, "change");
        if (!change.matches("[a-z0-9_-]{1,32}"))
        {
            return err(id, "change: [a-z0-9_-]{1,32}");
        }
        String name = gm_bridge_lib.str(q, "name");
        if (name.length() > 40)
        {
            return err(id, "name: up to 40 characters");
        }
        if (gm_bridge_lib.str(q, "x").isEmpty() || gm_bridge_lib.str(q, "z").isEmpty())
        {
            return err(id, "x and z: where on the planet's ground");
        }
        // bridge 10: every number is checked before anything is created
        for (String key : new String[] { "x", "z", "yaw", "count", "radius", "level", "respawn" })
        {
            if (!gm_bridge_lib.wholeOrAbsent(q, key))
            {
                return err(id, key + ": a whole number");
            }
        }
        float x = gm_bridge_lib.num(q, "x", 0, -8000, 8000);
        float z = gm_bridge_lib.num(q, "z", 0, -8000, 8000);
        int yaw = gm_bridge_lib.num(q, "yaw", 0, -180, 360);
        String payoutWhy = gm_bridge_lib.payoutRefusal(q);
        if (payoutWhy != null)
        {
            return err(id, payoutWhy);
        }
        boolean noLoot = gm_bridge_lib.noLoot(q);
        boolean noXp = gm_bridge_lib.noXp(q);
        if (!gm_bridge_lib.leased())
        {
            return err(id, gm_bridge_lib.NOT_LEASED + "; nothing placed");
        }
        location center = new location(x, getHeightAtLocation(x, z), z, scene);
        List<String> made = new ArrayList<>();
        String kind = gm_bridge_lib.str(q, "kind");
        if (kind.equals("object"))
        {
            String template = gm_bridge_lib.str(q, "template");
            if (!template.matches("object/(static|tangible)/[a-z0-9_/]{1,140}\\.iff"))
            {
                return err(id, "template: object/static/....iff or object/tangible/....iff");
            }
            String scripts = gm_bridge_lib.str(q, "scripts");
            if (!scripts.isEmpty() && !scripts.equals("keep"))
            {
                return err(id, "scripts: keep, or leave it out");
            }
            obj_id o = createObject(template, center);
            if (!isIdValid(o))
            {
                return err(id, "the object could not be created (unknown template?)");
            }
            // bridge 10: a template that works through scripts of its own (a bank's, a terminal's menu) only with scripts=keep
            String own = scripts.equals("keep") ? "none" : gm_bridge_lib.ownScripts(o);
            if (!own.equals("none"))
            {
                destroyObject(o);
                return err(id, gm_bridge_lib.scriptedRefusal(template, own));
            }
            if (!name.isEmpty())
            {
                setName(o, name);
            }
            setYaw(o, yaw);
            setObjVar(o, WORLD_VAR, change);
            // it removes itself once the lease it was placed under is not the live one; one the game saves is refused
            String why = gm_bridge_lib.leasePlaced(o, null);
            if (why != null)
            {
                destroyObject(o);
                return err(id, why + "; nothing placed");
            }
            made.add(gm_bridge_lib.oidString(o));
        }
        else if (kind.equals("npc"))
        {
            String mobile = gm_bridge_lib.str(q, "mobile");
            if (!mobile.matches("[a-z0-9_]{1,64}"))
            {
                return err(id, "mobile: a creature name");
            }
            String mood = gm_bridge_lib.str(q, "mood");
            if (!mood.isEmpty() && !mood.matches("[a-z0-9_]{1,40}"))
            {
                return err(id, "mood: [a-z0-9_]{1,40}");
            }
            // A creature cannot be created from here (the console has no script context), so an
            // unseen keeper is placed and its own script spawns and keeps the characters.
            obj_id keeper = createObject(KEEPER_TEMPLATE, center);
            if (!isIdValid(keeper))
            {
                return err(id, "the keeper object could not be created");
            }
            setObjVar(keeper, WORLD_VAR, change);
            setObjVar(keeper, gm_world.VAR + ".mobile", mobile);
            setObjVar(keeper, gm_world.VAR + ".name", name);
            setObjVar(keeper, gm_world.VAR + ".mood", mood);
            setObjVar(keeper, gm_world.VAR + ".count", gm_bridge_lib.num(q, "count", 1, 1, 8));
            setObjVar(keeper, gm_world.VAR + ".radius", gm_bridge_lib.num(q, "radius", 0, 0, 60));
            setObjVar(keeper, gm_world.VAR + ".level", gm_bridge_lib.num(q, "level", 0, 0, 90));
            setObjVar(keeper, gm_world.VAR + ".yaw", yaw);
            setObjVar(keeper, gm_world.VAR + ".respawn", gm_bridge_lib.num(q, "respawn", 300, 30, 3600));
            setObjVar(keeper, gm_world.VAR + ".attackable", gm_bridge_lib.str(q, "attackable").equals("1") ? 1 : 0);
            setObjVar(keeper, gm_world.VAR + ".wander", gm_bridge_lib.str(q, "wander").equals("1") ? 1 : 0);
            setObjVar(keeper, gm_world.VAR + ".listens", gm_bridge_lib.str(q, "listens").equals("1") ? 1 : 0);
            if (noLoot)
            {
                setObjVar(keeper, gm_bridge_lib.PAYOUT_NO_LOOT, 1);
            }
            if (noXp)
            {
                setObjVar(keeper, gm_bridge_lib.PAYOUT_NO_XP, 1);
            }
            // the keeper, and each character it spawns (with the keeper's stamp), go once their lease is not the live one
            String why = gm_bridge_lib.leasePlaced(keeper, null);
            if (why != null)
            {
                destroyObject(keeper);
                return err(id, why + "; nothing placed");
            }
            attachScript(keeper, "gm.gm_world");
            StringBuilder actors = new StringBuilder();
            StringBuilder stock = new StringBuilder();
            for (obj_id kid : gm_world.kids(keeper))
            {
                if (isIdValid(kid))
                {
                    actors.append(actors.length() == 0 ? "" : ",").append(gm_bridge_lib.oidString(kid));
                    if (!noLoot)
                    {
                        stock.append(stock.length() == 0 ? "" : ",").append(gm_bridge_lib.stockLoot(kid));
                    }
                }
            }
            if (actors.length() == 0)
            {
                destroyObject(keeper);
                return err(id, "the character could not be created (unknown mobile?)");
            }
            return ok(id, "objects=" + gm_bridge_lib.oidString(keeper) + " actors=" + actors + gm_bridge_lib.payoutWords(noLoot, noXp)
                    + (noLoot ? "" : " stock=" + (stock.length() == 0 ? "none" : stock.toString())));
        }
        else
        {
            return err(id, "kind: npc or object");
        }
        return ok(id, "objects=" + String.join(",", made));
    }

    /** The most objects one "world action=read" answers for. */
    public static final int READ_MAX = 3;
    /**
     * The most characters of a read answer after "OK <id> ": the bridge cuts it there (oneLine). The console
     * itself cuts no reply (the game carries it as a string with a 32-bit length: CentralConnection,
     * ConGenericMessage), so this bound is the bridge's own. READ_MAX entries never reach it: each word is cut
     * to READ_WORD characters, a template to READ_TEMPLATE, so an entry is at most 519 characters.
     */
    public static final int READ_CHARS = 1800;
    private static final int READ_WORD = 64;
    private static final int READ_TEMPLATE = 200;

    /**
     * Where objects the bridge placed are, on this game server (bridge 10). Read only: no lease, no player,
     * any game server. oids: 1 to READ_MAX object ids, separated by commas. Answers "scene=<scene>
     * read=<n>", then for each id in the order asked " | oid=<id> here=0" when this game server holds no
     * object of the bridge's by that id (no such object, one another game server is authoritative for, or
     * one the bridge did not place: it carries neither the lease stamp gm_lease.id nor a gm_world tag, as
     * a player, a player's item or any object of the game's own), else " | oid=<id> here=1 in=<the cell or
     * container holding it, 0 in the world> cell=<the name of the cell it is in, or none> x=<x> y=<y>
     * z=<z> (its position in the world, whole metres) template=<template> change=<its gm_world tag, or
     * none> lease=<the id of the lease it was placed under (gm_lease.id), or none>".
     */
    private static String doWorldRead(String id, dictionary q) throws InterruptedException
    {
        List<obj_id> asked = new ArrayList<>();
        for (String part : gm_bridge_lib.str(q, "oids").split(","))
        {
            String one = part.trim();
            if (one.isEmpty())
            {
                continue;
            }
            long n;
            try
            {
                n = one.matches("[1-9][0-9]{0,18}") ? Long.parseLong(one) : 0L;
            }
            catch (NumberFormatException e)
            {
                n = 0L;
            }
            if (n <= 0L)
            {
                return err(id, "bad oid " + one);
            }
            asked.add(getObjIdWithNull(n));
        }
        if (asked.isEmpty() || asked.size() > READ_MAX)
        {
            return err(id, "oids: 1 to " + READ_MAX + " object ids, separated by commas");
        }
        StringBuilder out = new StringBuilder("scene=" + getCurrentSceneName() + " read=" + asked.size());
        for (obj_id o : asked)
        {
            out.append(" | oid=").append(gm_bridge_lib.oidString(o));
            // only what the bridge placed: anything else answers exactly as an object that is not here
            if (!isIdValid(o) || !exists(o) || !o.isAuthoritative() || (!hasObjVar(o, gm_bridge_lib.LEASE_STAMP) && !hasObjVar(o, WORLD_VAR)))
            {
                out.append(" here=0");
                continue;
            }
            location here = getLocation(o);
            location world = getWorldLocation(o);
            String cell = here != null && isIdValid(here.cell) ? getCellName(here.cell) : null;
            out.append(" here=1 in=").append(gm_bridge_lib.oidString(isIdValid(getContainedBy(o)) ? getContainedBy(o) : null))
                    .append(" cell=").append(readToken(cell, READ_WORD))
                    .append(" x=").append(world == null ? 0 : Math.round(world.x))
                    .append(" y=").append(world == null ? 0 : Math.round(world.y))
                    .append(" z=").append(world == null ? 0 : Math.round(world.z))
                    .append(" template=").append(readToken(getTemplateName(o), READ_TEMPLATE))
                    .append(" change=").append(readToken(hasObjVar(o, WORLD_VAR) ? getStringObjVar(o, WORLD_VAR) : null, READ_WORD))
                    .append(" lease=").append(readToken(hasObjVar(o, gm_bridge_lib.LEASE_STAMP) ? getStringObjVar(o, gm_bridge_lib.LEASE_STAMP) : null, READ_WORD));
        }
        return ok(id, oneLine(out.toString(), READ_CHARS));
    }

    /** One word of a read answer: "none" for nothing, no space or bar inside, at most max characters. */
    private static String readToken(String s, int max)
    {
        String word = s == null || s.isEmpty() ? "none" : s.replaceAll("[\\s|]", "_");
        return word.length() > max ? word.substring(0, max) : word;
    }

    /** The game's lair object (systems.spawning.spawn_base, createTemplate). */
    public static final String LAIR_TEMPLATE = "object/tangible/lair/npc_lair.iff";
    /** The lair script of a lair this verb places (bridge 10): the game's systems.npc_lair.npc_lair with marks at creation. */
    public static final String LAIR_SCRIPT = "gm.gm_lair";

    /**
     * One of the game's lairs, placed for everyone, with no player: it spawns the creatures of its
     * lair type at a level and respawns them (systems.npc_lair.npc_lair). It runs on the game server
     * the request was sent to, which must be the one that runs the scene. Like "world", it is tagged
     * with WORLD_VAR and the change's id, and it is not saved: the caller places it again after a restart.
     *   place:  change, scene, x, z, lair (a table of datatables/npc_lair/), level (1 to 90), and from
     *           bridge 10 loot (none, the default, or stock) and xp (stock, the default, or none); makes the
     *           calls the game's spawner makes and answers "objects=<oid> loot=<none|stock> xp=<none|stock>".
     *           From bridge 10 the lair's script is gm.gm_lair (poi.script), the game's lair script that marks
     *           each creature, its boss too, as it makes it, and stamps it with the lease
     *   check:  oids; answers "alive=<oid>,..." for the lairs this verb placed that are still there
     *   remove: oids; destroys those, and the lair's own script takes its creatures with it
     *           (theme_park.poi.poi_object, OnDestroy); answers "removed=<oid>,..."
     */
    private static String doLair(String id, dictionary q) throws InterruptedException
    {
        String action = gm_bridge_lib.str(q, "action");
        if (action.equals("check") || action.equals("remove"))
        {
            StringBuilder out = new StringBuilder();
            for (String part : gm_bridge_lib.str(q, "oids").split(","))
            {
                String one = part.trim();
                if (one.isEmpty())
                {
                    continue;
                }
                if (!one.matches("[1-9][0-9]{0,18}"))
                {
                    return err(id, "bad oid " + one);
                }
                obj_id o = getObjIdWithNull(Long.parseLong(one));
                // only the lairs this verb placed
                if (!isIdValid(o) || !exists(o) || !hasObjVar(o, WORLD_VAR) || !LAIR_TEMPLATE.equals(getTemplateName(o)))
                {
                    continue;
                }
                if (action.equals("remove"))
                {
                    removePlanetaryMapLocation(o);
                    destroyObject(o);
                }
                out.append(out.length() == 0 ? "" : ",").append(gm_bridge_lib.oidString(o));
            }
            return ok(id, (action.equals("check") ? "alive=" : "removed=") + out);
        }
        if (!action.equals("place"))
        {
            return err(id, "action: place, check or remove");
        }
        String scene = gm_bridge_lib.str(q, "scene");
        String sceneWhy = sceneRefusal(scene);
        if (sceneWhy != null)
        {
            return err(id, sceneWhy);
        }
        String change = gm_bridge_lib.str(q, "change");
        if (!change.matches("[a-z0-9_-]{1,32}"))
        {
            return err(id, "change: [a-z0-9_-]{1,32}");
        }
        if (gm_bridge_lib.str(q, "x").isEmpty() || gm_bridge_lib.str(q, "z").isEmpty())
        {
            return err(id, "x and z: where on the planet's ground");
        }
        if (gm_bridge_lib.str(q, "level").isEmpty())
        {
            return err(id, "level: 1 to 90");
        }
        // a name, then a table in one fixed folder: a missing one is refused by TreeFile::exists in DataTableManager::open
        String lairType = gm_bridge_lib.str(q, "lair");
        if (!lairType.matches("[a-z0-9_]{1,64}") || !dataTableOpen("datatables/npc_lair/" + lairType + ".iff"))
        {
            return err(id, "lair: a table of datatables/npc_lair/ (bantha_herd, ...)");
        }
        for (String key : new String[] { "x", "z", "level" })
        {
            if (!gm_bridge_lib.wholeOrAbsent(q, key))
            {
                return err(id, key + ": a whole number");
            }
        }
        int level = gm_bridge_lib.num(q, "level", 1, 1, 90);
        float x = gm_bridge_lib.num(q, "x", 0, -8000, 8000);
        float z = gm_bridge_lib.num(q, "z", 0, -8000, 8000);
        String payoutWhy = gm_bridge_lib.payoutRefusal(q);
        if (payoutWhy != null)
        {
            return err(id, payoutWhy);
        }
        boolean noLoot = gm_bridge_lib.noLoot(q);
        boolean noXp = gm_bridge_lib.noXp(q);
        if (!gm_bridge_lib.leased())
        {
            return err(id, gm_bridge_lib.NOT_LEASED + "; nothing placed");
        }
        obj_id lair = createObject(LAIR_TEMPLATE, new location(x, getHeightAtLocation(x, z), z, scene));
        if (!isIdValid(lair))
        {
            return err(id, "the lair could not be created");
        }
        setObjVar(lair, WORLD_VAR, change);
        // it removes itself and its creatures (gm.gm_lease) once the lease it was placed under is not the live one
        String why = gm_bridge_lib.leasePlaced(lair, null);
        if (why != null)
        {
            destroyObject(lair);
            return err(id, why + "; nothing placed");
        }
        if (noLoot)
        {
            setObjVar(lair, gm_bridge_lib.PAYOUT_NO_LOOT, 1);
        }
        if (noXp)
        {
            setObjVar(lair, gm_bridge_lib.PAYOUT_NO_XP, 1);
        }
        // bridge 10: the game's launcher (theme_park.poi.launch) attaches the script poi.script names; gm.gm_lair is the
        // stock lair script that marks and stamps each creature, the boss too, as it makes it (no distance sweep)
        setObjVar(lair, "poi.script", LAIR_SCRIPT);
        setObjVar(lair, "spawning.intDifficultyLevel", level);
        setObjVar(lair, "spawning.lairDifficulty", create.getLairDifficulty(Math.max(1, level - 5), level + 5, level));
        setObjVar(lair, "spawning.lairType", lairType);
        // remoteMessageTo, not messageTo: messageTo needs a self
        remoteMessageTo(lair, "handle_Spawn_Setup_Complete", null, 0, false, null, null);
        return ok(id, "objects=" + gm_bridge_lib.oidString(lair) + gm_bridge_lib.payoutWords(noLoot, noXp));
    }

    /** Runs on this game server. A player, building or structure is refused; the engine forwards the rest. */
    private static String doDestroy(String id, dictionary q) throws InterruptedException
    {
        List<obj_id> targets = new ArrayList<>();
        for (String part : gm_bridge_lib.str(q, "oids").split(","))
        {
            long n = Long.parseLong(part.trim());
            if (n <= 0)
            {
                return err(id, "bad oid " + part.trim());
            }
            targets.add(getObjIdWithNull(n));
        }
        List<String> destroyed = new ArrayList<>();
        StringBuilder refused = new StringBuilder();
        for (obj_id t : targets)
        {
            String why = playerExists(t) || (exists(t) && isPlayer(t)) ? "player"
                    : exists(t) && isGameObjectTypeOf(getGameObjectType(t), GOT_building) ? "building"
                    : exists(t) && hasObjVar(t, "player_structure") ? "structure" : null;
            if (why == null)
            {
                destroyObject(t); // returns false for a proxy even though it forwards the destroy
                destroyed.add(gm_bridge_lib.oidString(t));
            }
            else
            {
                refused.append(' ').append(gm_bridge_lib.oidString(t)).append('(').append(why).append(')');
            }
        }
        String detail = "destroy requested for " + destroyed.size() + " object(s)" + (refused.length() > 0 ? "; refused:" + refused : "");
        gm_bridge_lib.writeResult(id, !destroyed.isEmpty() || refused.length() == 0, null, detail, destroyed);
        return ok(id, "accepted");
    }

    /**
     * Hand an action to gm.gm_actor on the actor's server; target is an online player's first name.
     * Bridge 10: only the fields the action takes go to the actor; target_oid and only_oid are set here
     * alone, from names resolved by the game, never taken from the caller.
     */
    private static String doActor(String id, dictionary q) throws InterruptedException
    {
        String oid = gm_bridge_lib.str(q, "oid");
        if (!oid.matches("[1-9][0-9]{0,18}"))
        {
            return err(id, "missing or bad oid");
        }
        String action = gm_bridge_lib.str(q, "do");
        String takes;
        switch (action)
        {
            case "say": takes = "text,target"; break;
            case "emote": case "mood": case "name": takes = "text"; break;
            case "move": takes = "target,dx,dz,run"; break;
            case "follow": case "face": case "attack": case "flee": takes = "target"; break;
            case "react": takes = "when,text,then,only"; break;
            default: takes = ""; // stay, calm, leave; the actor refuses an unknown action
        }
        dictionary d = new dictionary();
        d.put("id", id);
        d.put("verb", "actor");
        d.put("do", action);
        for (String key : takes.split(","))
        {
            if (!key.isEmpty() && !key.equals("target") && !key.equals("only") && q.getString(key) != null)
            {
                d.put(key, q.getString(key));
            }
        }
        String target = takes.contains("target") ? gm_bridge_lib.str(q, "target").toLowerCase() : "";
        if (!target.isEmpty())
        {
            obj_id player = target.indexOf(' ') < 0 ? getPlayerIdFromFirstName(target) : null;
            if (!isIdValid(player) || !isPlayerConnected(player))
            {
                return err(id, "target is not an online player");
            }
            d.put("target_oid", gm_bridge_lib.oidString(player));
        }
        // react: the one character a reaction may act on (bridge 10); kept on the actor and checked when it fires
        String only = takes.contains("only") ? gm_bridge_lib.str(q, "only").toLowerCase() : "";
        if (!only.isEmpty())
        {
            obj_id who = only.matches("[a-z'-]{2,40}") ? getPlayerIdFromFirstName(only) : null;
            if (!isIdValid(who))
            {
                return err(id, "only: not a character's first name");
            }
            d.put("only_oid", gm_bridge_lib.oidString(who));
        }
        if (!remoteMessageTo(getObjIdWithNull(Long.parseLong(oid)), "gmActorDo", d.pack(), 0, false, null, null))
        {
            return err(id, "messageTo failed");
        }
        return ok(id, "accepted");
    }

    /** Sends text as tells of at most 512 characters. */
    private static String doTell(String id, dictionary q) throws InterruptedException
    {
        String from = gm_bridge_lib.str(q, "from");
        String to = gm_bridge_lib.str(q, "to");
        String text = q.getString("text") == null ? "" : q.getString("text");
        for (int i = 0; i < text.length(); i += 512)
        {
            chatSendInstantMessage(from, to, text.substring(i, Math.min(text.length(), i + 512)), "");
        }
        return ok(id, "sent");
    }

    /** Console-context eval (self = null): the outcome is the reply, and a result event. */
    private static String doEvalHere(String id, dictionary q)
    {
        String[] detail = new String[1];
        boolean done = gm_bridge_lib.runEval(gm_bridge_lib.str(q, "class"), null, q, detail);
        gm_bridge_lib.writeResult(id, done, null, detail[0], null);
        String text = oneLine(detail[0], 1500);
        return done ? ok(id, text) : err(id, text);
    }

    /** \, newline and CR escaped (the plugin unescapes them), other control characters as spaces. */
    private static String oneLine(String s, int max)
    {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray())
        {
            if (sb.length() >= max)
            {
                return sb + " ...(cut)";
            }
            switch (c)
            {
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                default: sb.append(c < 0x20 && c != '\t' ? ' ' : c);
            }
        }
        return sb.toString();
    }
}
