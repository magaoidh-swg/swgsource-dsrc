package script.magaoidh;

import script.*;
import script.library.*;

import java.util.ArrayList;
import java.util.List;

/**
 * Agent bridge console handlers: game any runScript magaoidh.agent <method> <url-encoded query>.
 * Each answers one line, "OK <id> <text>" or "ERROR <id> <reason>". Player verbs go to
 * magaoidh.agent_player on the player's server, which writes the "result" event.
 * Contract: swg-ops docs/nge-agent-bridge-protocol.md.
 */
public class agent extends script.base_script
{
    public agent()
    {
    }

    public String ping(String q) throws InterruptedException { return handle("ping", q); }
    public String whois(String q) throws InterruptedException { return handle("whois", q); }
    public String grant(String q) throws InterruptedException { return handle("grant", q); }
    public String act(String q) throws InterruptedException { return handle("act", q); }
    public String spawn(String q) throws InterruptedException { return handle("spawn", q); }
    public String qatool(String q) throws InterruptedException { return handle("qatool", q); }
    public String destroy(String q) throws InterruptedException { return handle("destroy", q); }
    public String tell(String q) throws InterruptedException { return handle("tell", q); }
    public String eval(String q) throws InterruptedException { return handle("eval", q); }

    // Console context has no self: never call base_class helpers that use getSelf() (messageTo, LOG).
    private static String handle(String method, String strParam) throws InterruptedException
    {
        String id = null;
        try
        {
            dictionary q = magaoidh_agent.parseQuery(strParam);
            id = q.getString("id");
            if (id == null || id.isEmpty())
            {
                return "ERROR - missing or bad id";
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
                case "tell":
                    return doTell(id, q);
                case "eval":
                    if (!magaoidh_agent.str(q, "class").matches("e_[A-Za-z0-9_]{1,40}"))
                    {
                        return err(id, "missing or bad class (e_[A-Za-z0-9_]{1,40})");
                    }
                    return magaoidh_agent.str(q, "player").isEmpty() ? doEvalHere(id, q) : dispatch(id, q);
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
            System.err.println("magaoidh.agent: " + t);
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

    private static String doWhois(String id, dictionary q) throws InterruptedException
    {
        obj_id player = getPlayerIdFromFirstName(magaoidh_agent.str(q, "player").toLowerCase());
        if (!isIdValid(player))
        {
            return err(id, "no such player");
        }
        return ok(id, "oid=" + magaoidh_agent.oidString(player) + " online=" + (isPlayerConnected(player) ? "1" : "0"));
    }

    /** Hand the request to agent_player on the player's authoritative server. */
    private static String dispatch(String id, dictionary q) throws InterruptedException
    {
        String name = magaoidh_agent.str(q, "player").toLowerCase();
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
        if (!remoteMessageTo(player, "magaoidhAgentDo", q.pack(), 0, false, null, null))
        {
            return err(id, "messageTo failed");
        }
        return ok(id, "accepted");
    }

    /** Runs on this game server. A player, building or structure is refused; the engine forwards the rest. */
    private static String doDestroy(String id, dictionary q) throws InterruptedException
    {
        List<obj_id> targets = new ArrayList<>();
        for (String part : magaoidh_agent.str(q, "oids").split(","))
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
                destroyed.add(magaoidh_agent.oidString(t));
            }
            else
            {
                refused.append(' ').append(magaoidh_agent.oidString(t)).append('(').append(why).append(')');
            }
        }
        String detail = "destroy requested for " + destroyed.size() + " object(s)" + (refused.length() > 0 ? "; refused:" + refused : "");
        magaoidh_agent.writeResult(id, !destroyed.isEmpty() || refused.length() == 0, null, detail, destroyed);
        return ok(id, "accepted");
    }

    /** Sends text as tells of at most 512 characters. */
    private static String doTell(String id, dictionary q) throws InterruptedException
    {
        String from = magaoidh_agent.str(q, "from");
        String to = magaoidh_agent.str(q, "to");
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
        boolean done = magaoidh_agent.runEval(magaoidh_agent.str(q, "class"), null, q, detail);
        magaoidh_agent.writeResult(id, done, null, detail[0], null);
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
