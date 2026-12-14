package script.magaoidh;

import script.*;
import script.library.*;

import java.util.ArrayList;
import java.util.List;

/**
 * magaoidh agent bridge: attached to every player by player.base.base_player (OnLogin).
 *
 * Writes "login"/"logout" events and runs the verbs that script.magaoidh.agent hands over with
 * messageTo(player, "magaoidhAgentDo", ...). The message reaches the player's authoritative game
 * server, so self is local here. Every verb ends in exactly one "result" event with the request id.
 * Contract: swg-ops docs/nge-agent-bridge-protocol.md.
 */
public class agent_player extends script.base_script
{
    public agent_player()
    {
    }

    public static final String FROG_TEMPLATE = "object/tangible/terminal/terminal_character_builder.iff";
    public static final int MAX_ITEMS = 50;
    public static final int MAX_CREDITS = 100000000;
    public static final int MAX_XP = 10000000;
    public static final int MAX_SPAWN = 20;
    public static final int MAX_RADIUS = 100;
    public static final int MAX_LEVEL = 90;

    // ------------------------------------------------------------------ login / logout

    private static void writeLoginEvent(obj_id self, String type) throws InterruptedException
    {
        StringBuilder sb = magaoidh_agent.beginEvent(type);
        sb.append(",\"player\":").append(magaoidh_agent.jsonString(getPlayerName(self)));
        sb.append(",\"oid\":").append(magaoidh_agent.jsonString(magaoidh_agent.oidString(self)));
        if (type.equals("login"))
        {
            sb.append(",\"scene\":").append(magaoidh_agent.jsonString(getCurrentSceneName()));
        }
        sb.append('}');
        magaoidh_agent.appendEventLine(sb.toString());
    }

    public int OnAttach(obj_id self) throws InterruptedException
    {
        // base_player attaches this script from inside OnLogin, so this script's own OnLogin
        // does not run for that first login; report it here instead.
        if (isPlayer(self) && isPlayerConnected(self))
        {
            writeLoginEvent(self, "login");
        }
        return SCRIPT_CONTINUE;
    }

    public int OnLogin(obj_id self) throws InterruptedException
    {
        writeLoginEvent(self, "login");
        return SCRIPT_CONTINUE;
    }

    public int OnLogout(obj_id self) throws InterruptedException
    {
        writeLoginEvent(self, "logout");
        return SCRIPT_CONTINUE;
    }

    // ------------------------------------------------------------------ verbs

    public int magaoidhAgentDo(obj_id self, dictionary params) throws InterruptedException
    {
        if (params == null)
        {
            return SCRIPT_CONTINUE;
        }
        String id = params.getString("id");
        String verb = params.getString("verb");
        String player = getPlayerName(self);
        if (!magaoidh_agent.matches(magaoidh_agent.ID_PATTERN, id))
        {
            return SCRIPT_CONTINUE;
        }
        String[] detail = new String[1];
        List<String> objects = new ArrayList<>();
        boolean ok;
        try
        {
            if ("grant".equals(verb))
            {
                ok = doGrant(self, params, detail, objects);
                if (ok && detail[0] == null)
                {
                    // async verb (credits): the callback writes the result event
                    return SCRIPT_CONTINUE;
                }
            }
            else if ("act".equals(verb))
            {
                ok = doAct(self, params, detail);
                objects = null;
            }
            else if ("spawn".equals(verb))
            {
                ok = doSpawn(self, params, detail, objects);
            }
            else if ("qatool".equals(verb))
            {
                ok = doQatool(self, params, detail);
                objects = null;
            }
            else if ("eval".equals(verb))
            {
                // script.magaoidh.eval.<class>.run(self, params); its text can be longer than writeResult keeps
                ok = magaoidh_agent.runEval(str(params, "class"), self, params, detail);
                magaoidh_agent.writeResultFitted(id, ok, player, detail[0]);
                return SCRIPT_CONTINUE;
            }
            else
            {
                ok = false;
                detail[0] = "unknown verb " + verb;
                objects = null;
            }
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            ok = false;
            detail[0] = "exception: " + t;
        }
        magaoidh_agent.writeResult(id, ok, player, detail[0], objects);
        return SCRIPT_CONTINUE;
    }

    private static String str(dictionary p, String key)
    {
        String v = p.getString(key);
        return v == null ? "" : v.trim();
    }

    /** Integer param with default; clamps to [min,max]; MIN_VALUE when not a number. */
    private static int num(dictionary p, String key, int def, int min, int max)
    {
        String v = p.getString(key);
        if (v == null || v.trim().length() == 0)
        {
            return def;
        }
        try
        {
            long n = Long.parseLong(v.trim());
            return (int)Math.max(min, Math.min(max, n));
        }
        catch (NumberFormatException e)
        {
            return Integer.MIN_VALUE;
        }
    }

    private static float flt(dictionary p, String key)
    {
        try
        {
            return Float.parseFloat(str(p, key));
        }
        catch (NumberFormatException e)
        {
            return Float.NaN;
        }
    }

    // ---- grant

    private boolean doGrant(obj_id self, dictionary p, String[] detail, List<String> objects) throws InterruptedException
    {
        String kind = str(p, "kind");
        String name = str(p, "name");
        obj_id inv = utils.getInventoryContainer(self);
        switch (kind)
        {
            case "static_item":
            case "template":
            {
                int count = num(p, "count", 1, 1, MAX_ITEMS);
                if (count == Integer.MIN_VALUE)
                {
                    detail[0] = "bad count";
                    return false;
                }
                if (kind.equals("static_item"))
                {
                    if (!magaoidh_agent.matches(magaoidh_agent.NAME_PATTERN, name) || !static_item.isStaticItem(name))
                    {
                        detail[0] = "unknown static_item " + name;
                        return false;
                    }
                }
                else if (!magaoidh_agent.matches(magaoidh_agent.TEMPLATE_PATTERN, name))
                {
                    detail[0] = "bad template " + name;
                    return false;
                }
                if (!isIdValid(inv))
                {
                    detail[0] = "no inventory";
                    return false;
                }
                for (int i = 0; i < count; ++i)
                {
                    obj_id item = kind.equals("static_item") ? static_item.createNewItemFunction(name, inv) : createObject(name, inv, "");
                    if (!isIdValid(item))
                    {
                        break;
                    }
                    objects.add(magaoidh_agent.oidString(item));
                }
                detail[0] = "granted " + kind + " " + name + " x" + objects.size() + (objects.size() < count ? " of " + count + " (inventory full or create failed)" : "");
                return !objects.isEmpty();
            }
            case "frog":
            {
                if (!isIdValid(inv))
                {
                    detail[0] = "no inventory";
                    return false;
                }
                obj_id frog = createObject(FROG_TEMPLATE, inv, "");
                if (!isIdValid(frog))
                {
                    detail[0] = "frog create failed (inventory full?)";
                    return false;
                }
                objects.add(magaoidh_agent.oidString(frog));
                detail[0] = "granted frog";
                return true;
            }
            case "credits":
            {
                int amount = num(p, "count", 0, 0, MAX_CREDITS);
                if (amount <= 0)
                {
                    detail[0] = "credits need count 1-" + MAX_CREDITS;
                    return false;
                }
                dictionary d = new dictionary();
                d.put("id", str(p, "id"));
                d.put("amount", amount);
                // same named account the frog pays from; the callback writes the result event
                if (!transferBankCreditsFromNamedAccount(money.ACCT_BETA_TEST, self, amount, "magaoidhAgentPayOk", "magaoidhAgentPayFail", d))
                {
                    detail[0] = "bank transfer refused";
                    return false;
                }
                detail[0] = null;
                return true;
            }
            case "skill":
            {
                if (!magaoidh_agent.matches(magaoidh_agent.NAME_PATTERN, name))
                {
                    detail[0] = "bad skill " + name;
                    return false;
                }
                if (hasSkill(self, name))
                {
                    detail[0] = "already has skill " + name;
                    return true;
                }
                boolean granted = skill.grant(self, name);
                detail[0] = (granted ? "granted skill " : "skill grant failed ") + name;
                return granted;
            }
            case "xp":
            {
                if (!magaoidh_agent.matches(magaoidh_agent.NAME_PATTERN, name))
                {
                    detail[0] = "bad xp type " + name;
                    return false;
                }
                int amount = num(p, "count", 0, 0, MAX_XP);
                if (amount <= 0)
                {
                    detail[0] = "xp needs count 1-" + MAX_XP;
                    return false;
                }
                int got = grantExperiencePoints(self, name, amount);
                detail[0] = "granted xp " + name + " " + got;
                return true;
            }
            case "buff":
            {
                if (!magaoidh_agent.matches(magaoidh_agent.NAME_PATTERN, name))
                {
                    detail[0] = "bad buff " + name;
                    return false;
                }
                boolean applied = buff.applyBuff(self, name);
                detail[0] = (applied ? "applied buff " : "buff failed ") + name;
                return applied;
            }
            default:
                detail[0] = "unknown kind " + kind;
                return false;
        }
    }

    public int magaoidhAgentPayOk(obj_id self, dictionary params) throws InterruptedException
    {
        if (params != null)
        {
            magaoidh_agent.writeResult(params.getString("id"), true, getPlayerName(self), "granted credits " + params.getInt("amount") + " (bank)", null);
        }
        return SCRIPT_CONTINUE;
    }

    public int magaoidhAgentPayFail(obj_id self, dictionary params) throws InterruptedException
    {
        if (params != null)
        {
            magaoidh_agent.writeResult(params.getString("id"), false, getPlayerName(self), "credit transfer failed", null);
        }
        return SCRIPT_CONTINUE;
    }

    // ---- act

    private boolean doAct(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        String action = str(p, "action");
        switch (action)
        {
            case "heal":
                healing.fullHealEveryone(self);
                healShockWound(self, getShockWound(self));
                setAttrib(self, HEALTH, getMaxAttrib(self, HEALTH));
                setAttrib(self, ACTION, getMaxAttrib(self, ACTION));
                detail[0] = "healed";
                return true;
            case "revive":
            {
                boolean done = pclib.resurrectPlayer(self, true);
                detail[0] = done ? "revived" : "revive failed";
                return done;
            }
            case "revoke_skills":
            {
                // Revoke every skill whose name starts with one of `prefixes` (comma list, each
                // [a-z0-9_]{6,}). A skill with dependants refuses to go, so loop like the QA tool's
                // respec does until a pass removes nothing. Used to clear legacy (pre-NGE)
                // profession trees that hand the NGE client commands it does not know.
                String raw = str(p, "prefixes");
                java.util.List<String> prefixes = new java.util.ArrayList<String>();
                for (String s : raw.split(","))
                {
                    String t = s.trim().toLowerCase();
                    if (!t.matches("[a-z0-9_]{6,60}"))
                    {
                        detail[0] = "bad prefix '" + t + "' (6+ chars of a-z, 0-9, _)";
                        return false;
                    }
                    prefixes.add(t);
                }
                if (prefixes.isEmpty())
                {
                    detail[0] = "no prefixes";
                    return false;
                }
                int revoked = 0;
                for (int pass = 0; pass < 12; ++pass)
                {
                    String[] skills = getSkillListingForPlayer(self);
                    int before = revoked;
                    if (skills != null)
                    {
                        for (String s : skills)
                        {
                            for (String pre : prefixes)
                            {
                                if (s != null && s.startsWith(pre) && hasSkill(self, s))
                                {
                                    skill.revokeSkillSilent(self, s);
                                    if (!hasSkill(self, s))
                                    {
                                        ++revoked;
                                    }
                                    break;
                                }
                            }
                        }
                    }
                    if (revoked == before)
                    {
                        break;
                    }
                }
                int left = 0;
                String[] after = getSkillListingForPlayer(self);
                if (after != null)
                {
                    for (String s : after)
                    {
                        for (String pre : prefixes)
                        {
                            if (s != null && s.startsWith(pre))
                            {
                                ++left;
                                break;
                            }
                        }
                    }
                }
                detail[0] = "revoked " + revoked + " skill(s) matching " + raw + (left > 0 ? ", " + left + " still held" : "");
                return left == 0;
            }
            case "clearbuffs":
            {
                boolean done = buff.removeAllBuffs(self);
                detail[0] = done ? "buffs cleared" : "no buffs removed";
                return true;
            }
            case "warp":
            {
                String scene = str(p, "scene");
                if (scene.length() == 0)
                {
                    scene = getCurrentSceneName();
                }
                float x = flt(p, "x");
                float y = p.getString("y") == null ? 0.0f : flt(p, "y");
                float z = flt(p, "z");
                if (!magaoidh_agent.matches(magaoidh_agent.SCENE_PATTERN, scene) || Float.isNaN(x) || Float.isNaN(y) || Float.isNaN(z)
                        || Math.abs(x) > 16384.0f || Math.abs(z) > 16384.0f)
                {
                    detail[0] = "warp needs scene and numeric x,z (y optional)";
                    return false;
                }
                // same call the frog's Warps menu makes (world coordinates, no cell)
                warpPlayer(self, scene, x, y, z, null, 0.0f, 0.0f, 0.0f, "", false);
                detail[0] = "warp " + scene + " " + x + " " + y + " " + z;
                return true;
            }
            default:
                detail[0] = "unknown action " + action;
                return false;
        }
    }

    // ---- spawn

    private boolean doSpawn(obj_id self, dictionary p, String[] detail, List<String> objects) throws InterruptedException
    {
        String mobile = str(p, "mobile");
        int count = num(p, "count", 1, 1, MAX_SPAWN);
        int radius = num(p, "radius", 15, 0, MAX_RADIUS);
        int level = num(p, "level", -1, 1, MAX_LEVEL);
        if (!magaoidh_agent.matches(magaoidh_agent.NAME_PATTERN, mobile))
        {
            detail[0] = "bad mobile " + mobile;
            return false;
        }
        if (count == Integer.MIN_VALUE || radius == Integer.MIN_VALUE || level == Integer.MIN_VALUE)
        {
            detail[0] = "count, radius and level must be numbers";
            return false;
        }
        location here = getLocation(self);
        if (here == null)
        {
            detail[0] = "no location";
            return false;
        }
        boolean indoors = isIdValid(here.cell);
        for (int i = 0; i < count; ++i)
        {
            location at = new location(here);
            if (!indoors && radius > 0)
            {
                // same scatter the spawners use; inside a building spawn on the player
                at = utils.getRandomAwayLocation(at, Math.min(2.0f, radius), (float)radius);
            }
            obj_id mob = create.object(mobile, at, level);
            if (!isIdValid(mob))
            {
                break;
            }
            objects.add(magaoidh_agent.oidString(mob));
        }
        detail[0] = "spawned " + mobile + " x" + objects.size() + (objects.size() < count ? " of " + count + " (unknown mobile or create failed)" : "")
                + (level > 0 ? " level " + level : "") + (indoors ? " (indoors, no scatter)" : "");
        return !objects.isEmpty();
    }

    // ---- qatool passthrough

    private boolean doQatool(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        String command = str(p, "command");
        if (command.length() == 0 || command.length() > 500)
        {
            detail[0] = "missing or too long command";
            return false;
        }
        if (!isGod(self) || !hasScript(self, "test.qatool"))
        {
            detail[0] = "player is not in god mode with the QA tool attached";
            return false;
        }
        boolean queued = queueCommand(self, getStringCrc("qatool"), getLookAtTarget(self), command, COMMAND_PRIORITY_DEFAULT);
        detail[0] = (queued ? "queued /qatool " : "queue failed /qatool ") + command;
        return queued;
    }
}
