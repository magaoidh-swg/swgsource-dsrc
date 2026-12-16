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

    // Console context has no self: never call base_class helpers that use getSelf() (messageTo, LOG).
    private static String handle(String method, String strParam) throws InterruptedException
    {
        String id = null;
        try
        {
            dictionary q = gm_bridge_lib.parseQuery(strParam);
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
                case "actor":
                    return doActor(id, q);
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
                    if (!"true".equalsIgnoreCase(getConfigSetting("GameServer", "gmBridgeEval")))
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

    /** Hand an action to gm.gm_actor on the actor's server; target is an online player's first name. */
    private static String doActor(String id, dictionary q) throws InterruptedException
    {
        String oid = gm_bridge_lib.str(q, "oid");
        if (!oid.matches("[1-9][0-9]{0,18}"))
        {
            return err(id, "missing or bad oid");
        }
        String target = gm_bridge_lib.str(q, "target").toLowerCase();
        if (!target.isEmpty())
        {
            obj_id player = getPlayerIdFromFirstName(target);
            if (!isIdValid(player) || !isPlayerConnected(player))
            {
                return err(id, "target is not an online player");
            }
            q.put("target_oid", gm_bridge_lib.oidString(player));
        }
        if (!remoteMessageTo(getObjIdWithNull(Long.parseLong(oid)), "gmActorDo", q.pack(), 0, false, null, null))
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
