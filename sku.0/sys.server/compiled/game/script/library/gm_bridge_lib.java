package script.library;

import script.dictionary;
import script.location;
import script.obj_id;

import java.io.File;
import java.io.FileOutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** GM bridge helpers for gm.gm_bridge and gm.gm_bridge_player. Contract: swg-gamemaster docs/design/gm-bridge-protocol.md. */
public class gm_bridge_lib extends script.base_script
{
    public gm_bridge_lib()
    {
    }

    public static final String EVENTS_FILE = "/swg-main/exe/linux/logs/gm-bridge-events.jsonl";
    public static final int DETAIL_MAX = 3000;
    private static final Object EVENTS_LOCK = new Object();

    /** a=1&b=two%20words as a dictionary of strings. */
    public static dictionary parseQuery(String s)
    {
        dictionary d = new dictionary();
        for (String pair : (s == null ? "" : s.trim()).split("&"))
        {
            if (pair.isEmpty())
            {
                continue;
            }
            int eq = pair.indexOf('=');
            String k = eq < 0 ? pair : pair.substring(0, eq);
            String v = eq < 0 ? "" : pair.substring(eq + 1);
            try
            {
                k = URLDecoder.decode(k, "UTF-8");
                v = URLDecoder.decode(v, "UTF-8");
            }
            catch (Exception e)
            {
                // malformed %-escape: keep the raw text
            }
            d.put(k, v);
        }
        return d;
    }

    public static String str(dictionary d, String key)
    {
        String v = d.getString(key);
        return v == null ? "" : v.trim();
    }

    /** Number param: def when absent, else clamped to [min,max]; a non-number throws. */
    public static int num(dictionary d, String key, int def, int min, int max)
    {
        String v = str(d, key);
        return v.isEmpty() ? def : (int)Math.max(min, Math.min(max, Long.parseLong(v)));
    }

    /** Whether a param is absent or a whole number (bridge 10: refused in words before num would throw). */
    public static boolean wholeOrAbsent(dictionary d, String key)
    {
        String v = str(d, key);
        return v.isEmpty() || v.matches("-?[0-9]{1,9}");
    }

    /**
     * A player the bridge may act on now (bridge 10): a player character, connected and in the world; with
     * here, also authoritative on this game server (where its own script runs).
     */
    public static boolean present(obj_id p, boolean here) throws InterruptedException
    {
        return isIdValid(p) && exists(p) && isPlayer(p) && isPlayerConnected(p) && isInWorld(p) && (!here || p.isAuthoritative());
    }

    public static String json(String s)
    {
        if (s == null)
        {
            return "null";
        }
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray())
        {
            switch (c)
            {
                case '"': case '\\': sb.append('\\').append(c); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default: sb.append(c < 0x20 ? String.format("\\u%04x", (int)c) : String.valueOf(c));
            }
        }
        return sb.append('"').toString();
    }

    /** Append {"ts","type"<fields>} as one line to the events file. Never throws. */
    /**
     * Where a chronicle task is kept on its holocron, as { phase, slot }, found by the task's number
     * (counting from 1, in the order the tasks were written). Null when there is no such task.
     */
    public static int[] chronicleTaskPlace(obj_id holocron, int task) throws InterruptedException
    {
        for (int p = 0; p < pgc_quests.PGC_QUEST_MAX_NUM_TASKS; ++p)
        {
            String phase = pgc_quests.getPhaseObjVarString(p);
            if (!hasObjVar(holocron, phase))
            {
                break;
            }
            for (int s = 0; s < pgc_quests.PGC_QUEST_MAX_NUM_TASKS_PER_PHASE; ++s)
            {
                String base = pgc_quests.getPgcBaseObjVar(phase, pgc_quests.getTaskObjVarString(s));
                if (!hasObjVar(holocron, base))
                {
                    break;
                }
                if (getIntObjVar(holocron, base + ".task_index") == task - 1)
                {
                    return new int[] { p, s };
                }
            }
        }
        return null;
    }

    /**
     * Complete one task of a running chronicle, when it is open: in the phase the player is on, and
     * not done yet. task 0 means the first open task. Returns the number of the task completed, or 0.
     */
    public static int completeChronicleTask(obj_id holocron, int task) throws InterruptedException
    {
        if (hasObjVar(holocron, pgc_quests.PCG_QUEST_COMPLETE_OBJVAR))
        {
            return 0;
        }
        int p = getIntObjVar(holocron, pgc_quests.PCG_QUEST_CUR_QUEST_PHASE_OBJVAR);
        String phase = pgc_quests.getPhaseObjVarString(p);
        for (int s = 0; s < pgc_quests.PGC_QUEST_MAX_NUM_TASKS_PER_PHASE; ++s)
        {
            String slot = pgc_quests.getTaskObjVarString(s);
            String base = pgc_quests.getPgcBaseObjVar(phase, slot);
            if (!hasObjVar(holocron, base))
            {
                break;
            }
            int number = getIntObjVar(holocron, base + ".task_index") + 1;
            if (hasObjVar(holocron, base + ".task_complete") || (task > 0 && number != task))
            {
                continue;
            }
            pgc_quests.setTaskComplete(holocron, phase, slot);
            messageTo(holocron, "gmChronicleLook", null, 1, false); // no game message comes with this: tell the watcher
            return number;
        }
        return 0;
    }

    /** Whether the line was appended (bridge 10: a caller that consumes something on it checks). */
    public static boolean writeEvent(String type, String fields)
    {
        String line = "{\"ts\":" + json(Instant.now().truncatedTo(ChronoUnit.SECONDS).toString()) + ",\"type\":" + json(type) + fields + "}\n";
        synchronized (EVENTS_LOCK)
        {
            try
            {
                File f = new File(EVENTS_FILE);
                f.getParentFile().mkdirs();
                try (FileOutputStream out = new FileOutputStream(f, true))
                {
                    out.write(line.getBytes(StandardCharsets.UTF_8));
                }
                return true;
            }
            catch (Exception e)
            {
                System.err.println("gm_bridge_lib: cannot write " + EVENTS_FILE + ": " + e);
                return false;
            }
        }
    }

    /** A "result" event; player and objects are left out when null. */
    public static void writeResult(String id, boolean ok, String player, String detail, List<String> objects)
    {
        if (detail.length() > DETAIL_MAX)
        {
            detail = detail.substring(0, DETAIL_MAX) + " ...(cut)";
        }
        StringBuilder sb = new StringBuilder(",\"id\":").append(json(id)).append(",\"ok\":").append(ok);
        if (player != null)
        {
            sb.append(",\"player\":").append(json(player));
        }
        sb.append(",\"detail\":").append(json(detail));
        if (objects != null)
        {
            sb.append(",\"objects\":[");
            for (int i = 0; i < objects.size(); ++i)
            {
                sb.append(i > 0 ? "," : "").append(json(objects.get(i)));
            }
            sb.append(']');
        }
        writeEvent("result", sb.toString());
    }

    public static String oidString(obj_id o)
    {
        return o == null ? "0" : Long.toString(o.getValue());
    }

    /**
     * The bridge's lease on this game server (bridge 10): the time, in this game server's own clock
     * (milliseconds), until which the service has said it is there. Kept as a system property of this
     * game server's Java VM, so every script class sees the same value whatever loaded it; in memory
     * only, so a game server starts without a lease. Without one the bridge writes no player
     * observation and what it placed removes itself (gm.gm_lease).
     * The property holds "<until> <id>": the lease's id is new at each renew that finds no live lease
     * (the first, after an off, after a lapse) and kept by a renew of a live one. Everything placed is
     * stamped with the id it was placed under (LEASE_STAMP), and goes once that is not the live id.
     */
    public static final String LEASE_PROPERTY = "gm.bridge.lease";
    public static final int LEASE_MIN = 60;
    public static final int LEASE_MAX = 3600;
    /** Seconds between two looks of a placed object at the lease. */
    public static final int LEASE_LOOK = 30;
    /** Objvar on everything placed: the id of the lease it was placed under. */
    public static final String LEASE_STAMP = "gm_lease.id";
    public static final String NOT_LEASED = "the bridge is not leased on this game server (lease action=renew first)";

    /** The lease now, read once: { milliseconds left (0 without one), its id ("" without one) }. */
    public static Object[] leaseNow()
    {
        try
        {
            String[] v = System.getProperty(LEASE_PROPERTY, "0 -").split(" ");
            long left = Long.parseLong(v[0]) - System.currentTimeMillis();
            return left > 0L && v.length > 1 ? new Object[] { left, v[1] } : new Object[] { 0L, "" };
        }
        catch (Throwable t)
        {
            return new Object[] { 0L, "" };
        }
    }

    /** Whether the service holds a lease on this game server now. */
    public static boolean leased()
    {
        return (Long)leaseNow()[0] > 0L;
    }

    /** Whether stamp is the id of the live lease (bridge 10): something stamped with it may be made or stand now. */
    public static boolean leaseLive(String stamp)
    {
        String live = leaseId();
        return stamp != null && !stamp.isEmpty() && !live.isEmpty() && stamp.equals(live);
    }

    /** The id of the live lease, "" without one. */
    public static String leaseId()
    {
        return (String)leaseNow()[1];
    }

    /** Milliseconds as whole seconds, rounded up: a live lease never shows 0. */
    public static int leaseSeconds(long millis)
    {
        return (int)((millis + 999L) / 1000L);
    }

    /** Renew the lease for seconds from now (a live lease keeps its id, none gets a new one), or end it with 0. */
    public static void setLease(int seconds)
    {
        synchronized (System.getProperties())
        {
            if (seconds <= 0)
            {
                System.setProperty(LEASE_PROPERTY, "0 -");
                return;
            }
            String id = leaseId();
            if (id.isEmpty())
            {
                id = Long.toString(System.currentTimeMillis(), 36) + Long.toString(System.nanoTime() & 0xfffffL, 36);
            }
            System.setProperty(LEASE_PROPERTY, (System.currentTimeMillis() + seconds * 1000L) + " " + id);
        }
    }

    /**
     * Give something the bridge has just placed to the lease (bridge 10): stamp it with stamp (null: the
     * live lease's id) and attach gm.gm_lease, which removes it once that is not the live lease's id.
     * Null when done, else why not; then the caller destroys the object and answers an error. Refused for
     * an object the game saves: its template persists by default (ServerWorld::createNewObjectIntermediate
     * persists it at creation) and no script call makes it unsaved again.
     */
    public static String leasePlaced(obj_id o, String stamp) throws InterruptedException
    {
        String id = stamp == null ? leaseId() : stamp;
        if (!isIdValid(o))
        {
            return "the object could not be created";
        }
        if (isObjectPersisted(o))
        {
            return "the game saves objects of " + getTemplateName(o) + " (persistByDefault); the bridge places only what goes with its lease";
        }
        if (id.isEmpty())
        {
            return NOT_LEASED;
        }
        setObjVar(o, LEASE_STAMP, id);
        if (!hasScript(o, "gm.gm_lease") && attachScript(o, "gm.gm_lease") != SCRIPT_CONTINUE)
        {
            return "gm.gm_lease could not be attached";
        }
        return null;
    }

    /**
     * What a creature the bridge places pays when it is killed (bridge 10, swg-gamemaster#566). Both marks are the
     * game's own objvars, set when the creature is made and read at its death.
     * Loot: none by default, the game's own with loot=stock. NO_LOOT (atmospheric_npc_targets.NO_LOOT) stops ai.ai
     * aiCorpsePrepared before anything is added to the corpse (credits, items, the collection item, the rare chest,
     * Chronicles loot, cards), and corpse.hasLootPermissions and corpse.harvestCreatureCorpse refuse the corpse. It does
     * not stop what the kill itself gives: kill collections, badges and quest counters reached through
     * receiveCreditForKill (xp.grantQuestKillCredit), and whatever a creature template's own death script awards.
     * Experience: the game's own by default; none with xp=none. ZERO_XP is read by xp.assessCombatResults, which then
     * grants no combat experience, and with it no ground war points, no faction or standing change, no beast experience
     * and no harvest-droid registration of the kill; atmospheric_npc_targets refuses the creature as an atmospheric
     * flight target and atmospheric_base_turret gives no Restuss turret credit for it.
     */
    public static final String NO_LOOT = atmospheric_npc_targets.NO_LOOT;
    public static final String ZERO_XP = "combat.zeroXP";
    /** Objvars on a world keeper or a lair: 1 when what it makes gives no loot (the default), no experience (xp=none). */
    public static final String PAYOUT_NO_LOOT = "gm_payout.noLoot";
    public static final String PAYOUT_NO_XP = "gm_payout.noXp";

    /** loot (none or stock) and xp (stock or none) of a call that places creatures. Null when both are fine, else the refusal. */
    public static String payoutRefusal(dictionary d)
    {
        String loot = str(d, "loot");
        if (!loot.isEmpty() && !loot.equals("none") && !loot.equals("stock"))
        {
            return "loot: none (the default) or stock";
        }
        String xp = str(d, "xp");
        if (!xp.isEmpty() && !xp.equals("stock") && !xp.equals("none"))
        {
            return "xp: stock (the default) or none";
        }
        return null;
    }

    /** Whether the call's creatures give no loot: unless loot=stock. */
    public static boolean noLoot(dictionary d)
    {
        return !str(d, "loot").equals("stock");
    }

    /** Whether the call's creatures give no experience: only with xp=none. */
    public static boolean noXp(dictionary d)
    {
        return str(d, "xp").equals("none");
    }

    /** Mark a creature the bridge placed, as soon as it is made: no loot when noLoot, no experience when noXp. */
    public static void payout(obj_id mob, boolean noLoot, boolean noXp) throws InterruptedException
    {
        if (noLoot && !hasObjVar(mob, NO_LOOT))
        {
            setObjVar(mob, NO_LOOT, 1);
        }
        if (noXp && !hasObjVar(mob, ZERO_XP))
        {
            setObjVar(mob, ZERO_XP, 1);
        }
    }

    /** " loot=<none|stock> xp=<none|stock>", as the answers write it. */
    public static String payoutWords(boolean noLoot, boolean noXp)
    {
        return " loot=" + (noLoot ? "none" : "stock") + " xp=" + (noXp ? "none" : "stock");
    }

    /**
     * The game's own loot a creature can give, read from it as the game will at its death (loot.addLoot):
     * "<oid>(table=<loot.lootTable|none> items=<loot.numItems> level=<intCombatDifficulty> cash=<lo>-<hi>)". items is
     * the number create.initializeCreature rolled for it, each an item of that table made at that level, beside the
     * table's required items; cash is the range of loot.getNpcMoney (an NPC's only; 0-0 for a creature of another niche).
     */
    public static String stockLoot(obj_id mob) throws InterruptedException
    {
        String table = hasObjVar(mob, "loot.lootTable") ? getStringObjVar(mob, "loot.lootTable") : null;
        String mobType = getCreatureName(mob);
        int level = getLevel(mob);
        int lo = 0;
        int hi = 0;
        if (mobType != null && !mobType.isEmpty() && level >= 1 && ai_lib.aiGetNiche(mob) == NICHE_NPC)
        {
            // loot.getCashForLevel, then getNpcMoney's fallback of 1 to 10 times the level when that gives nothing
            int lb = dataTableGetInt(loot.TBL_CREATURES, mobType, "minCash");
            int ub = dataTableGetInt(loot.TBL_CREATURES, mobType, "maxCash");
            if (ub == 0)
            {
                lo = level;
                hi = 10 * level;
            }
            else if (lb > 0 && ub > 0)
            {
                lo = Math.min(lb, ub);
                hi = Math.max(lb, ub);
            }
            else
            {
                int min = lb > 0 ? Math.max(level, lb) : level;
                int max = ub > 0 ? Math.min(17 * level, ub) : 17 * level;
                lo = Math.min(min, max);
                hi = Math.max(min, max);
            }
        }
        return oidString(mob) + "(table=" + (table == null || table.isEmpty() ? "none" : table) + " items=" + getIntObjVar(mob, "loot.numItems")
                + " level=" + getIntObjVar(mob, "intCombatDifficulty") + " cash=" + lo + "-" + hi + ")";
    }

    /** The scripts on an object, "+"-separated without the "script." prefix, or "none"; at most 200 characters. */
    public static String ownScripts(obj_id o) throws InterruptedException
    {
        String[] scripts = getScriptList(o);
        StringBuilder sb = new StringBuilder();
        for (String s : scripts == null ? new String[0] : scripts)
        {
            if (s != null && !s.isEmpty())
            {
                sb.append(sb.length() == 0 ? "" : "+").append(s.startsWith("script.") ? s.substring(7) : s);
            }
        }
        return sb.length() == 0 ? "none" : sb.length() > 200 ? sb.substring(0, 200) + "..." : sb.toString();
    }

    /**
     * The refusal of a template that has scripts of its own, for "world" (kind=object) and "prop" without scripts=keep
     * (bridge 10, swg-gamemaster#566), after the object was destroyed again. No Java native reads a template's scripts
     * before it is made, so the object was created, its script list read and the object destroyed: the template's
     * OnAttach and OnInitialize ran, and whatever they made (another object, a map location) is not the bridge's and is
     * not tracked. The service reads the template's scripts before it sends, so this is the second check. One line
     * naming the template goes to the game server's log.
     */
    public static String scriptedRefusal(String template, String own)
    {
        System.err.println("gm.gm_bridge: refused template " + template + ": its scripts " + own + " ran before it was removed (scripts=keep not given)");
        return "template: it works through scripts of its own (" + own + "), which ran before it was removed; placed only with scripts=keep";
    }

    /** Every script of the bridge, as attached ("gm.<name>"); handback lists and removes these and no other. */
    public static final String[] BRIDGE_SCRIPTS = { "gm.gm_bridge_player", "gm.gm_chronicle", "gm.gm_prop", "gm.gm_actor", "gm.gm_world", "gm.gm_lease", "gm.gm_news" };

    /**
     * A creature a lair of the bridge's made (bridge 10): marked with what it pays, stamped with the lair's lease and
     * given gm.gm_lease. Fails closed: when the stamp is not the live lease's, or the stamp or the script cannot be put
     * on it, the creature is destroyed at once, one line goes to the game server's log, and false is returned (the
     * caller then does nothing more with it: no combat, no target).
     */
    public static boolean lairCreature(obj_id lair, obj_id mobile, String stamp, boolean noLoot, boolean noXp) throws InterruptedException
    {
        if (!isIdValid(mobile))
        {
            return false;
        }
        payout(mobile, noLoot, noXp);
        String why = leaseLive(stamp) ? leasePlaced(mobile, stamp) : "the lair's lease stamp is not the live lease's";
        if (why == null && !hasScript(mobile, "gm.gm_lease"))
        {
            why = "gm.gm_lease is not on it";
        }
        if (why == null)
        {
            return true;
        }
        System.err.println("gm.gm_lair: lair " + oidString(lair) + " destroyed creature " + oidString(mobile) + " (" + getTemplateName(mobile) + ") at once: " + why);
        destroyObject(mobile);
        return false;
    }

    /**
     * Handback mode (bridge 10, swg-gamemaster#566): set by "handback action=clean" without a player, ended by
     * "handback action=resume", both only from the game's console (gm.gm_bridge sets it; nothing here does). Kept like
     * the lease, as a system property of this game server's Java VM, in memory only: a game server starts without it,
     * and no other game server sees it. Its value is "<id of the clean>.<millis>", a new one for each clean; every
     * clean job the mode queues carries it and ends ("stopped") once it is not the live one (after resume, or a newer
     * clean). While it is on, this game server holds no lease (entering the mode ended it, and a renewal is refused),
     * and a character whose login or arrival is here is cleaned (gm.gm_bridge_player).
     */
    public static final String HANDBACK_PROPERTY = "gm.bridge.handback";

    /** The live handback mode's id on this game server, or "" when the mode is off. */
    public static String handbackModeId()
    {
        return System.getProperty(HANDBACK_PROPERTY, "");
    }

    public static boolean handbackMode()
    {
        return !handbackModeId().isEmpty();
    }

    /** The id of the clean request a handback mode id belongs to ("<id>.<millis>"), or "-". */
    public static String handbackRequestId(String modeId)
    {
        int dot = modeId == null ? -1 : modeId.lastIndexOf('.');
        return dot > 0 ? modeId.substring(0, dot) : "-";
    }

    /** This game server process's own token (bridge 10), made once and kept in memory: a job says where it began. */
    public static final String PROCESS_PROPERTY = "gm.bridge.process";

    public static String processToken()
    {
        synchronized (System.getProperties())
        {
            String token = System.getProperty(PROCESS_PROPERTY);
            if (token == null || token.isEmpty())
            {
                token = Long.toString(System.currentTimeMillis(), 36) + Long.toString(System.nanoTime() & 0xffffffL, 36);
                System.setProperty(PROCESS_PROPERTY, token);
            }
            return token;
        }
    }

    /**
     * Whether code an eval compiled (script.gm.eval.*) is on the current stack (bridge 10). The handback entry points
     * refuse such a call. This keeps the entry points out of an eval's reach; it is no isolation boundary: an eval runs
     * in the game's Java VM with everything it can reach, so whoever may run an eval is trusted like an operator.
     */
    public static boolean evalOnStack()
    {
        for (StackTraceElement frame : new Throwable().getStackTrace())
        {
            if (frame.getClassName().startsWith("script.gm.eval."))
            {
                return true;
            }
        }
        return false;
    }

    /** The game's storyteller items; its immediate_effect rows are the effects the bridge plays (bridge 10). */
    public static final String EFFECT_TABLE = "datatables/item/master_item/storyteller_item.iff";
    /** The value of the table's "type" column for an immediate effect. */
    public static final int EFFECT_IMMEDIATE = 2;
    public static final int EFFECT_RANGE = 80;
    public static final int EFFECT_RANGE_MIN = 16;
    public static final int EFFECT_RANGE_MAX = 165;

    /** The effect file of an immediate effect of the storyteller table, in file[0]; null, or why the name is refused. */
    public static String effectFile(String name, String[] file) throws InterruptedException
    {
        if (!name.matches("st_ie_[a-z0-9_]{1,60}"))
        {
            return "name: an immediate effect of the game's storyteller table (st_ie_...)";
        }
        int row = dataTableSearchColumnForString(name, "name", EFFECT_TABLE);
        if (row < 0 || dataTableGetInt(EFFECT_TABLE, row, "type") != EFFECT_IMMEDIATE)
        {
            return "name: " + name + " is not an immediate effect of the game's storyteller table";
        }
        String path = dataTableGetString(EFFECT_TABLE, row, "template_name");
        if (path == null || !path.matches("(clienteffect/[a-z0-9_/]{1,100}\\.cef|appearance/[a-z0-9_/]{1,100}\\.prt)"))
        {
            return "name: " + name + " names no effect file the bridge plays";
        }
        file[0] = path;
        return null;
    }

    /** Play an effect file at a place for the players within range of it; how many it was sent to. */
    public static int playEffect(String file, location at, float range) throws InterruptedException
    {
        obj_id[] near = getPlayerCreaturesInRange(at, range);
        if (near == null || near.length == 0)
        {
            return 0;
        }
        playClientEffectLoc(near, file, at, 0.0f);
        return near.length;
    }

    /**
     * Run public static String run(obj_id self, dictionary args) of script.gm.eval.<cls>; self is null in
     * console context. Every eval has a fresh class name; its loader is dropped again afterwards.
     * Returns ok; detail[0] is the returned text or the failure.
     */
    public static boolean runEval(String cls, obj_id self, dictionary args, String[] detail)
    {
        String name = "script.gm.eval." + cls;
        try
        {
            script.script_class_loader loader = script.script_class_loader.getClassLoader(name);
            if (loader == null || loader.getMyClass() == null)
            {
                detail[0] = "cannot load " + name + " (not compiled?)";
                return false;
            }
            detail[0] = String.valueOf(loader.getMyClass().getMethod("run", obj_id.class, dictionary.class).invoke(null, self, args));
            return true;
        }
        catch (java.lang.reflect.InvocationTargetException e)
        {
            detail[0] = "exception: " + summary(e.getCause() == null ? e : e.getCause());
            return false;
        }
        catch (Throwable t)
        {
            detail[0] = "eval failed: " + summary(t);
            return false;
        }
        finally
        {
            script.script_class_loader.unloadClass(name);
        }
    }

    /** The exception, its first six stack frames and its cause. */
    private static String summary(Throwable t)
    {
        StringBuilder sb = new StringBuilder(t.toString());
        StackTraceElement[] st = t.getStackTrace();
        for (int i = 0; i < st.length && i < 6; ++i)
        {
            sb.append("\n  at ").append(st[i]);
        }
        if (t.getCause() != null && t.getCause() != t)
        {
            sb.append("\ncaused by ").append(t.getCause());
        }
        return sb.toString();
    }
}
