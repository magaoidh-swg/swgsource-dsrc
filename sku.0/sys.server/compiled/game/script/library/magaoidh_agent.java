package script.library;

import script.dictionary;
import script.obj_id;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * magaoidh agent bridge: helpers shared by script.magaoidh.agent (console handlers) and
 * script.magaoidh.agent_player (player-side verbs). Contract: swg-ops docs/nge-agent-bridge-protocol.md.
 */
public class magaoidh_agent extends script.base_script
{
    public magaoidh_agent()
    {
    }

    public static final String EVENTS_FILE = "/swg-main/exe/linux/logs/agent-events.jsonl";
    public static final String PLAYER_SCRIPT = "magaoidh.agent_player";
    public static final String MSG_DO = "magaoidhAgentDo";
    public static final int MAX_EVENT_BYTES = 4000;

    public static final Pattern ID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,40}");
    public static final Pattern PLAYER_PATTERN = Pattern.compile("[a-z][a-z'-]{0,39}");
    public static final Pattern NAME_PATTERN = Pattern.compile("[A-Za-z0-9_.]{1,128}");
    public static final Pattern TEMPLATE_PATTERN = Pattern.compile("object/[a-z0-9_/]{1,200}\\.iff");
    public static final Pattern SCENE_PATTERN = Pattern.compile("[a-z0-9_]{1,64}");
    public static final Pattern CHAT_NAME_PATTERN = Pattern.compile("[A-Za-z][A-Za-z0-9'_-]{0,39}");
    /** An eval class: script.magaoidh.eval.<name>, compiled by the plugin just before the call. */
    public static final Pattern EVAL_CLASS_PATTERN = Pattern.compile("e_[A-Za-z0-9_]{1,40}");
    public static final String EVAL_PACKAGE = "script.magaoidh.eval.";
    /** Most characters of an eval's text kept in its result event (shrunk further to fit MAX_EVENT_BYTES). */
    public static final int EVAL_DETAIL_MAX = 3000;
    public static final int EVAL_STACK_FRAMES = 6;

    private static final Object EVENTS_LOCK = new Object();

    /** Parse a URL-encoded query string (a=1&b=two%20words) into a map. Later keys win. */
    public static Map<String, String> parseQuery(String strParam)
    {
        Map<String, String> out = new HashMap<>();
        if (strParam == null)
        {
            return out;
        }
        String q = strParam.trim();
        if (q.length() == 0)
        {
            return out;
        }
        for (String pair : q.split("&"))
        {
            if (pair.length() == 0)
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
                // malformed %-escape or unsupported encoding: keep the raw value
            }
            out.put(k, v);
        }
        return out;
    }

    public static boolean matches(Pattern p, String s)
    {
        return s != null && p.matcher(s).matches();
    }

    /** Integer param with default and clamp; returns Integer.MIN_VALUE when present but not a number. */
    public static int intParam(Map<String, String> q, String key, int def, int min, int max)
    {
        String v = q.get(key);
        if (v == null || v.length() == 0)
        {
            return def;
        }
        try
        {
            long n = Long.parseLong(v.trim());
            if (n < min)
            {
                n = min;
            }
            if (n > max)
            {
                n = max;
            }
            return (int)n;
        }
        catch (NumberFormatException e)
        {
            return Integer.MIN_VALUE;
        }
    }

    /** Minimal JSON string escaper (quotes included). */
    public static String jsonString(String s)
    {
        if (s == null)
        {
            return "null";
        }
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); ++i)
        {
            char c = s.charAt(i);
            switch (c)
            {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20 || c == 0x2028 || c == 0x2029)
                    {
                        sb.append(String.format("\\u%04x", (int)c));
                    }
                    else
                    {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    public static String nowIso()
    {
        return Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
    }

    /** Start an event object: {"ts":"...","type":"<type>" - caller appends more ,"k":v pairs and closes with '}'. */
    public static StringBuilder beginEvent(String type)
    {
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"ts\":").append(jsonString(nowIso()));
        sb.append(",\"type\":").append(jsonString(type));
        return sb;
    }

    /** Append one line to the events file in a single O_APPEND write. Never throws. */
    public static void appendEventLine(String json)
    {
        if (json == null)
        {
            return;
        }
        byte[] bytes = (json + "\n").getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_EVENT_BYTES)
        {
            System.err.println("magaoidh_agent: " + "event dropped, too long (" + bytes.length + " bytes)");
            return;
        }
        synchronized (EVENTS_LOCK)
        {
            try
            {
                File f = new File(EVENTS_FILE);
                File dir = f.getParentFile();
                if (dir != null && !dir.isDirectory())
                {
                    dir.mkdirs();
                }
                try (FileOutputStream out = new FileOutputStream(f, true))
                {
                    out.write(bytes);
                }
            }
            catch (IOException | SecurityException e)
            {
                System.err.println("magaoidh_agent: " + "cannot write " + EVENTS_FILE + ": " + e);
            }
        }
    }

    /** {"ts","type":"result","id","ok","player","detail","objects":[...]} - objects omitted when null. */
    public static void writeResult(String id, boolean ok, String player, String detail, List<String> objects)
    {
        StringBuilder sb = beginEvent("result");
        sb.append(",\"id\":").append(jsonString(id));
        sb.append(",\"ok\":").append(ok ? "true" : "false");
        if (player != null)
        {
            sb.append(",\"player\":").append(jsonString(player));
        }
        if (detail != null)
        {
            if (detail.length() > 1000)
            {
                detail = detail.substring(0, 1000);
            }
            sb.append(",\"detail\":").append(jsonString(detail));
        }
        if (objects != null)
        {
            sb.append(",\"objects\":[");
            int budget = 2500;
            for (int i = 0; i < objects.size(); ++i)
            {
                String o = jsonString(objects.get(i));
                budget -= o.length() + 1;
                if (budget < 0)
                {
                    break;
                }
                if (i > 0)
                {
                    sb.append(',');
                }
                sb.append(o);
            }
            sb.append(']');
        }
        sb.append('}');
        appendEventLine(sb.toString());
    }

    /**
     * Like writeResult without objects, but shrinks a long detail until the line fits MAX_EVENT_BYTES
     * instead of letting appendEventLine drop it: the plugin waits for this event.
     */
    public static void writeResultFitted(String id, boolean ok, String player, String detail)
    {
        String d = detail == null ? "" : detail;
        if (d.length() > EVAL_DETAIL_MAX)
        {
            d = d.substring(0, EVAL_DETAIL_MAX) + " ...(cut)";
        }
        for (;;)
        {
            StringBuilder sb = beginEvent("result");
            sb.append(",\"id\":").append(jsonString(id));
            sb.append(",\"ok\":").append(ok ? "true" : "false");
            if (player != null)
            {
                sb.append(",\"player\":").append(jsonString(player));
            }
            sb.append(",\"detail\":").append(jsonString(d));
            sb.append('}');
            String line = sb.toString();
            if (line.getBytes(StandardCharsets.UTF_8).length < MAX_EVENT_BYTES - 1 || d.length() == 0)
            {
                appendEventLine(line);
                return;
            }
            int keep = d.length() * 3 / 4;
            d = keep < 16 ? "" : d.substring(0, keep) + " ...(cut)";
        }
    }

    /** One console line: backslash, newline and CR escaped as \\, \n, \r; at most max characters, then " ...(cut)". */
    public static String oneLine(String s, int max)
    {
        if (s == null)
        {
            return "null";
        }
        StringBuilder sb = new StringBuilder(Math.min(s.length(), max) + 16);
        int i = 0;
        for (; i < s.length() && sb.length() < max; ++i)
        {
            char c = s.charAt(i);
            if (c == '\\')
            {
                sb.append("\\\\");
            }
            else if (c == '\n')
            {
                sb.append("\\n");
            }
            else if (c == '\r')
            {
                sb.append("\\r");
            }
            else if (c < 0x20 && c != '\t')
            {
                sb.append(' ');
            }
            else
            {
                sb.append(c);
            }
        }
        if (i < s.length())
        {
            sb.append(" ...(cut)");
        }
        return sb.toString();
    }

    /** "Type: message", then the first stack frames, then the cause, for an eval's exception. */
    public static String throwableSummary(Throwable t)
    {
        StringBuilder sb = new StringBuilder();
        sb.append(t.getClass().getName());
        if (t.getMessage() != null)
        {
            sb.append(": ").append(t.getMessage());
        }
        StackTraceElement[] st = t.getStackTrace();
        for (int i = 0; st != null && i < st.length && i < EVAL_STACK_FRAMES; ++i)
        {
            sb.append("\n  at ").append(st[i]);
        }
        Throwable cause = t.getCause();
        if (cause != null && cause != t)
        {
            sb.append("\ncaused by ").append(cause);
        }
        return sb.toString();
    }

    /**
     * Run an eval class: script.magaoidh.eval.<cls>, method public static String run(obj_id self, dictionary args).
     * self is the player on its authoritative server (the eval verb), or null in console context, where every
     * base_class helper that calls getSelf() (messageTo, LOG, ...) throws EmptyStackException.
     * args is the request's query (id, class, player and the caller's own keys) as a dictionary of strings.
     *
     * Each script class has its own script_class_loader, cached by class name per game server, which reads
     * <scriptPath>script/magaoidh/eval/<cls>.class on first use: a class compiled a moment ago loads without
     * reloadScript, but a recompiled class under a name already loaded would not. So the plugin names every
     * eval afresh (e_<request id>), and the loader is dropped again here (unloadClass, this game server only)
     * so evals do not pile up in the cache and a failed load does not leave a broken loader behind.
     *
     * Returns ok; detail[0] is the returned string, or the exception summary.
     */
    public static boolean runEval(String cls, obj_id self, dictionary args, String[] detail)
    {
        if (!matches(EVAL_CLASS_PATTERN, cls))
        {
            detail[0] = "missing or bad class (e_[A-Za-z0-9_]{1,40})";
            return false;
        }
        String name = EVAL_PACKAGE + cls;
        try
        {
            script.script_class_loader loader = script.script_class_loader.getClassLoader(name);
            if (loader == null || loader.getMyClass() == null)
            {
                detail[0] = "cannot load " + name + " (not compiled, or no public no-argument constructor)";
                return false;
            }
            java.lang.reflect.Method m = loader.getMyClass().getMethod("run", obj_id.class, dictionary.class);
            if (!java.lang.reflect.Modifier.isStatic(m.getModifiers()))
            {
                detail[0] = name + ".run is not static";
                return false;
            }
            Object r = m.invoke(null, self, args);
            detail[0] = r == null ? "null" : r.toString();
            return true;
        }
        catch (java.lang.reflect.InvocationTargetException e)
        {
            Throwable t = e.getCause() == null ? e : e.getCause();
            System.err.println("magaoidh_agent: eval " + cls + " threw " + t);
            detail[0] = "exception: " + throwableSummary(t);
            return false;
        }
        catch (ClassNotFoundException e)
        {
            detail[0] = "cannot load " + name + ": class file not found (compile it first)";
            return false;
        }
        catch (NoSuchMethodException e)
        {
            detail[0] = name + " has no public static String run(obj_id self, dictionary args)";
            return false;
        }
        catch (Throwable t)
        {
            System.err.println("magaoidh_agent: eval " + cls + " failed: " + t);
            detail[0] = "eval failed: " + throwableSummary(t);
            return false;
        }
        finally
        {
            script.script_class_loader.unloadClass(name);
        }
    }

    public static String oidString(obj_id o)
    {
        return o == null ? "0" : Long.toString(o.getValue());
    }

    /** Copy every query param into a dictionary for messageTo. */
    public static dictionary toDictionary(Map<String, String> q)
    {
        dictionary d = new dictionary();
        for (Map.Entry<String, String> e : q.entrySet())
        {
            d.put(e.getKey(), e.getValue());
        }
        return d;
    }
}
