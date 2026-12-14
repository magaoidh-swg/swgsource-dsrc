package script.magaoidh;

import script.*;
import script.library.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * magaoidh agent bridge: console handlers for the OpenClaw dungeon master.
 *
 * Entered with: game any runScript magaoidh.agent <method> <url-encoded query>
 * Each handler gets the query as one String and returns exactly one line,
 * "OK <id> <text>" or "ERROR <id> <reason>". It runs on a random game server with no self,
 * so anything that touches a player goes through messageTo(player, "magaoidhAgentDo", ...)
 * to script.magaoidh.agent_player on the player's authoritative server, which writes the
 * "result" event. Contract: swg-ops docs/nge-agent-bridge-protocol.md.
 */
public class agent extends script.base_script
{
    public agent()
    {
    }

    public static final int MAX_QUERY = 2000;
    public static final int TELL_CHUNK = 512;
    public static final int TELL_MAX_CHUNKS = 4;
    public static final int DESTROY_MAX = 50;
    public static final int EVAL_REPLY_MAX = 1500;

    private static String ok(String id, String text)
    {
        return "OK " + id + " " + text;
    }

    private static String err(String id, String reason)
    {
        return "ERROR " + (id == null ? "-" : id) + " " + reason;
    }

    /** Validate the raw query and its id. Returns null when fine, else the ERROR line. */
    private static String badRequest(String strParam, Map<String, String> q)
    {
        if (strParam != null && strParam.length() > MAX_QUERY)
        {
            return err("-", "query too long");
        }
        if (!magaoidh_agent.matches(magaoidh_agent.ID_PATTERN, q.get("id")))
        {
            return err("-", "missing or bad id");
        }
        return null;
    }

    /** Look up an online player by first name. Returns the obj_id, or null with reason in why[0]. */
    private static obj_id onlinePlayer(Map<String, String> q, String[] why) throws InterruptedException
    {
        String name = q.get("player");
        if (name != null)
        {
            name = name.trim().toLowerCase();
        }
        if (!magaoidh_agent.matches(magaoidh_agent.PLAYER_PATTERN, name))
        {
            why[0] = "missing or bad player";
            return null;
        }
        obj_id player = getPlayerIdFromFirstName(name);
        if (!isIdValid(player))
        {
            why[0] = "no such player";
            return null;
        }
        if (!isPlayerConnected(player))
        {
            why[0] = "player offline";
            return null;
        }
        q.put("player", name);
        return player;
    }

    /** Hand a verb to agent_player on the player's authoritative server. */
    private static String dispatch(String verb, String strParam) throws InterruptedException
    {
        Map<String, String> q = magaoidh_agent.parseQuery(strParam);
        String bad = badRequest(strParam, q);
        if (bad != null)
        {
            return bad;
        }
        String id = q.get("id");
        String[] why = new String[1];
        obj_id player = onlinePlayer(q, why);
        if (player == null)
        {
            return err(id, why[0]);
        }
        q.put("verb", verb);
        // remoteMessageTo, not messageTo: messageTo calls getSelf(), and a console handler has no
        // self (EmptyStackException). The native call needs none and routes to the authoritative server.
        if (!remoteMessageTo(player, magaoidh_agent.MSG_DO, magaoidh_agent.toDictionary(q).pack(), 0, false, null, null))
        {
            return err(id, "messageTo failed");
        }
        return ok(id, "accepted");
    }

    private String pingImpl(String strParam) throws InterruptedException
    {
        Map<String, String> q = magaoidh_agent.parseQuery(strParam);
        String bad = badRequest(strParam, q);
        if (bad != null)
        {
            return bad;
        }
        return ok(q.get("id"), "pong");
    }

    private String whoisImpl(String strParam) throws InterruptedException
    {
        Map<String, String> q = magaoidh_agent.parseQuery(strParam);
        String bad = badRequest(strParam, q);
        if (bad != null)
        {
            return bad;
        }
        String id = q.get("id");
        String name = q.get("player");
        if (name != null)
        {
            name = name.trim().toLowerCase();
        }
        if (!magaoidh_agent.matches(magaoidh_agent.PLAYER_PATTERN, name))
        {
            return err(id, "missing or bad player");
        }
        obj_id player = getPlayerIdFromFirstName(name);
        if (!isIdValid(player))
        {
            return err(id, "no such player");
        }
        return ok(id, "oid=" + magaoidh_agent.oidString(player) + " online=" + (isPlayerConnected(player) ? "1" : "0"));
    }

    private String grantImpl(String strParam) throws InterruptedException
    {
        return dispatch("grant", strParam);
    }

    private String actImpl(String strParam) throws InterruptedException
    {
        return dispatch("act", strParam);
    }

    private String spawnImpl(String strParam) throws InterruptedException
    {
        return dispatch("spawn", strParam);
    }

    private String qatoolImpl(String strParam) throws InterruptedException
    {
        return dispatch("qatool", strParam);
    }

    /**
     * destroy oids=1,2,3. destroyObject is cluster-wide in the engine: a proxy forwards to its
     * authoritative server, and an id not loaded here is flagged deleted in the database and sent
     * C++DestroySelf. Player characters are refused (playerExists works for unloaded ids); other
     * checks (structures, ownership) only apply to objects loaded on this server.
     */
    private String destroyImpl(String strParam) throws InterruptedException
    {
        Map<String, String> q = magaoidh_agent.parseQuery(strParam);
        String bad = badRequest(strParam, q);
        if (bad != null)
        {
            return bad;
        }
        String id = q.get("id");
        String list = q.get("oids");
        if (list == null || list.trim().length() == 0)
        {
            return err(id, "missing oids");
        }
        String[] parts = list.split(",");
        if (parts.length > DESTROY_MAX)
        {
            return err(id, "too many oids (max " + DESTROY_MAX + ")");
        }
        List<obj_id> targets = new ArrayList<>();
        for (String p : parts)
        {
            long n;
            try
            {
                n = Long.parseLong(p.trim());
            }
            catch (NumberFormatException e)
            {
                return err(id, "bad oid " + p.trim());
            }
            if (n <= 0)
            {
                return err(id, "bad oid " + p.trim());
            }
            targets.add(getObjIdWithNull(n));
        }
        List<String> destroyed = new ArrayList<>();
        StringBuilder skipped = new StringBuilder();
        for (obj_id t : targets)
        {
            String why = null;
            if (playerExists(t) || (exists(t) && isPlayer(t)))
            {
                why = "player";
            }
            else if (exists(t) && isGameObjectTypeOf(getGameObjectType(t), GOT_building))
            {
                why = "building";
            }
            else if (exists(t) && hasObjVar(t, "player_structure"))
            {
                why = "structure";
            }
            if (why == null)
            {
                // the engine returns false for a proxy even though it forwards the destroy
                destroyObject(t);
                destroyed.add(magaoidh_agent.oidString(t));
            }
            else
            {
                skipped.append(' ').append(magaoidh_agent.oidString(t)).append('(').append(why).append(')');
            }
        }
        String detail = "destroy requested for " + destroyed.size() + " object(s)";
        if (skipped.length() > 0)
        {
            detail += "; refused:" + skipped;
        }
        magaoidh_agent.writeResult(id, !destroyed.isEmpty() || skipped.length() == 0, null, detail, destroyed);
        return ok(id, "accepted");
    }

    /**
     * eval class=e_xxx [player=name] [more keys]. Runs public static String run(obj_id self, dictionary args)
     * of script.magaoidh.eval.<class>, which the plugin has just compiled into the data dir.
     * With player: handed to agent_player on the player's authoritative server (self = the player), and the
     * outcome arrives as the result event. Without player: run here, in console context, with self = null
     * (no getSelf(): messageTo, LOG and other helpers that need a self throw), answered at once as
     * "OK <id> <returned text>" or "ERROR <id> <failure>" (one line, newlines as \n, at most EVAL_REPLY_MAX
     * characters), and also written as a result event.
     */
    private String evalImpl(String strParam) throws InterruptedException
    {
        Map<String, String> q = magaoidh_agent.parseQuery(strParam);
        String bad = badRequest(strParam, q);
        if (bad != null)
        {
            return bad;
        }
        String id = q.get("id");
        String cls = q.get("class");
        if (!magaoidh_agent.matches(magaoidh_agent.EVAL_CLASS_PATTERN, cls))
        {
            return err(id, "missing or bad class (e_[A-Za-z0-9_]{1,40})");
        }
        if (q.get("player") != null && q.get("player").trim().length() > 0)
        {
            return dispatch("eval", strParam);
        }
        q.put("verb", "eval");
        String[] detail = new String[1];
        boolean done = magaoidh_agent.runEval(cls, null, magaoidh_agent.toDictionary(q), detail);
        magaoidh_agent.writeResultFitted(id, done, null, detail[0]);
        String text = magaoidh_agent.oneLine(detail[0], EVAL_REPLY_MAX);
        return done ? ok(id, text) : err(id, text);
    }

    /** tell from=Holocron to=dele text=... - splits text into 512-char tells (at most 4). */
    private String tellImpl(String strParam) throws InterruptedException
    {
        Map<String, String> q = magaoidh_agent.parseQuery(strParam);
        String bad = badRequest(strParam, q);
        if (bad != null)
        {
            return bad;
        }
        String id = q.get("id");
        String from = q.get("from");
        String to = q.get("to");
        String text = q.get("text");
        if (!magaoidh_agent.matches(magaoidh_agent.CHAT_NAME_PATTERN, from))
        {
            return err(id, "missing or bad from");
        }
        if (!magaoidh_agent.matches(magaoidh_agent.CHAT_NAME_PATTERN, to))
        {
            return err(id, "missing or bad to");
        }
        if (text == null || text.trim().length() == 0)
        {
            return err(id, "missing text");
        }
        if (text.length() > TELL_CHUNK * TELL_MAX_CHUNKS)
        {
            return err(id, "text too long");
        }
        for (int i = 0; i < text.length(); i += TELL_CHUNK)
        {
            chatSendInstantMessage(from, to, text.substring(i, Math.min(text.length(), i + TELL_CHUNK)), "");
        }
        return ok(id, "sent");
    }

    // Console entry points. Each wraps its implementation so that any exception becomes one
    // "ERROR <id> internal: ..." line instead of an empty console reply.
    private static String safeId(String strParam)
    {
        if (strParam == null)
        {
            return null;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:^|&)id=([A-Za-z0-9_-]{1,40})(?:&|$)").matcher(strParam);
        return m.find() ? m.group(1) : null;
    }

    private static String internalError(String strParam, Throwable t)
    {
        System.err.println("magaoidh.agent: " + t);
        t.printStackTrace();
        String msg = String.valueOf(t).replace((char) 10, (char) 32).replace((char) 13, (char) 32);
        return err(safeId(strParam), "internal: " + (msg.length() > 200 ? msg.substring(0, 200) : msg));
    }

    public String ping(String strParam) throws InterruptedException
    {
        try
        {
            return pingImpl(strParam);
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            return internalError(strParam, t);
        }
    }

    public String whois(String strParam) throws InterruptedException
    {
        try
        {
            return whoisImpl(strParam);
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            return internalError(strParam, t);
        }
    }

    public String grant(String strParam) throws InterruptedException
    {
        try
        {
            return grantImpl(strParam);
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            return internalError(strParam, t);
        }
    }

    public String act(String strParam) throws InterruptedException
    {
        try
        {
            return actImpl(strParam);
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            return internalError(strParam, t);
        }
    }

    public String spawn(String strParam) throws InterruptedException
    {
        try
        {
            return spawnImpl(strParam);
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            return internalError(strParam, t);
        }
    }

    public String qatool(String strParam) throws InterruptedException
    {
        try
        {
            return qatoolImpl(strParam);
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            return internalError(strParam, t);
        }
    }

    public String destroy(String strParam) throws InterruptedException
    {
        try
        {
            return destroyImpl(strParam);
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            return internalError(strParam, t);
        }
    }

    public String tell(String strParam) throws InterruptedException
    {
        try
        {
            return tellImpl(strParam);
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            return internalError(strParam, t);
        }
    }

    public String eval(String strParam) throws InterruptedException
    {
        try
        {
            return evalImpl(strParam);
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            return internalError(strParam, t);
        }
    }
}
