package script.library;

import script.dictionary;
import script.obj_id;

import java.io.File;
import java.io.FileOutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** Agent bridge helpers for magaoidh.agent and magaoidh.agent_player. Contract: swg-ops docs/nge-agent-bridge-protocol.md. */
public class magaoidh_agent extends script.base_script
{
    public magaoidh_agent()
    {
    }

    public static final String EVENTS_FILE = "/swg-main/exe/linux/logs/agent-events.jsonl";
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
    public static void writeEvent(String type, String fields)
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
            }
            catch (Exception e)
            {
                System.err.println("magaoidh_agent: cannot write " + EVENTS_FILE + ": " + e);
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
     * Run public static String run(obj_id self, dictionary args) of script.magaoidh.eval.<cls>; self is null in
     * console context. Every eval has a fresh class name; its loader is dropped again afterwards.
     * Returns ok; detail[0] is the returned text or the failure.
     */
    public static boolean runEval(String cls, obj_id self, dictionary args, String[] detail)
    {
        String name = "script.magaoidh.eval." + cls;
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
