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
