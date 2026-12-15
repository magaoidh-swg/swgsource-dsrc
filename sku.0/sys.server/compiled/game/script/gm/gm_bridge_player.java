package script.gm;

import script.*;
import script.library.*;

import java.util.ArrayList;
import java.util.List;

/**
 * GM bridge, attached to every player by base_player.OnLogin: writes login/logout events and runs
 * the verbs gm.gm_bridge sends as "gmBridgeDo", each ending in one "result" event.
 */
public class gm_bridge_player extends script.base_script
{
    public gm_bridge_player()
    {
    }

    public static final int MAX_ITEMS = 50;
    public static final int MAX_CREDITS = 100000000;
    public static final int MAX_XP = 10000000;

    private static void writeLoginEvent(obj_id self, String type) throws InterruptedException
    {
        String fields = ",\"player\":" + gm_bridge_lib.json(getPlayerName(self)) + ",\"oid\":" + gm_bridge_lib.json(gm_bridge_lib.oidString(self));
        if (type.equals("login"))
        {
            fields += ",\"scene\":" + gm_bridge_lib.json(getCurrentSceneName());
        }
        gm_bridge_lib.writeEvent(type, fields);
    }

    public int OnAttach(obj_id self) throws InterruptedException
    {
        // attached from inside base_player.OnLogin, so our own OnLogin misses that first login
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

    public int gmBridgeDo(obj_id self, dictionary p) throws InterruptedException
    {
        String id = p.getString("id");
        String verb = gm_bridge_lib.str(p, "verb");
        String[] detail = new String[1];
        List<String> objects = new ArrayList<>();
        boolean ok;
        try
        {
            switch (verb)
            {
                case "grant":
                    ok = doGrant(self, p, detail, objects);
                    if (ok && detail[0] == null)
                    {
                        return SCRIPT_CONTINUE; // credits: the bank callback writes the result
                    }
                    break;
                case "act":
                    ok = doAct(self, p, detail);
                    break;
                case "inspect":
                    ok = doInspect(self, detail);
                    break;
                case "quest":
                    ok = doQuest(self, p, detail);
                    break;
                case "spawn":
                    ok = doSpawn(self, p, detail, objects);
                    break;
                case "qatool":
                    ok = doQatool(self, p, detail);
                    break;
                case "eval":
                    ok = gm_bridge_lib.runEval(gm_bridge_lib.str(p, "class"), self, p, detail);
                    break;
                default:
                    ok = false;
                    detail[0] = "unknown verb " + verb;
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
        boolean hasObjects = verb.equals("grant") || verb.equals("spawn");
        gm_bridge_lib.writeResult(id, ok, getPlayerName(self), detail[0], hasObjects ? objects : null);
        return SCRIPT_CONTINUE;
    }

    private boolean doGrant(obj_id self, dictionary p, String[] detail, List<String> objects) throws InterruptedException
    {
        String kind = gm_bridge_lib.str(p, "kind");
        String name = gm_bridge_lib.str(p, "name");
        obj_id inv = utils.getInventoryContainer(self);
        switch (kind)
        {
            case "static_item":
            case "template":
            case "frog":
            {
                boolean frog = kind.equals("frog");
                int count = frog ? 1 : gm_bridge_lib.num(p, "count", 1, 1, MAX_ITEMS);
                if (kind.equals("static_item") && !static_item.isStaticItem(name))
                {
                    detail[0] = "unknown static_item " + name;
                    return false;
                }
                if (!isIdValid(inv))
                {
                    detail[0] = "no inventory";
                    return false;
                }
                for (int i = 0; i < count; ++i)
                {
                    obj_id item = kind.equals("static_item") ? static_item.createNewItemFunction(name, inv)
                            : createObject(frog ? "object/tangible/terminal/terminal_character_builder.iff" : name, inv, "");
                    if (!isIdValid(item))
                    {
                        break;
                    }
                    objects.add(gm_bridge_lib.oidString(item));
                }
                if (frog)
                {
                    detail[0] = objects.isEmpty() ? "frog create failed (inventory full?)" : "granted frog";
                }
                else
                {
                    detail[0] = "granted " + kind + " " + name + " x" + objects.size() + (objects.size() < count ? " of " + count + " (inventory full or create failed)" : "");
                }
                return !objects.isEmpty();
            }
            case "credits":
            {
                int amount = gm_bridge_lib.num(p, "count", 0, 0, MAX_CREDITS);
                if (amount <= 0)
                {
                    detail[0] = "credits need count 1-" + MAX_CREDITS;
                    return false;
                }
                dictionary d = new dictionary();
                d.put("id", gm_bridge_lib.str(p, "id"));
                d.put("amount", amount);
                // the frog's account; no synchronous way to add bank credits, so the callback writes the result
                if (!transferBankCreditsFromNamedAccount(money.ACCT_BETA_TEST, self, amount, "gmBridgePayOk", "gmBridgePayFail", d))
                {
                    detail[0] = "bank transfer refused";
                    return false;
                }
                return true;
            }
            case "skill":
            {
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
                int amount = gm_bridge_lib.num(p, "count", 0, 0, MAX_XP);
                if (amount <= 0)
                {
                    detail[0] = "xp needs count 1-" + MAX_XP;
                    return false;
                }
                detail[0] = "granted xp " + name + " " + grantExperiencePoints(self, name, amount);
                return true;
            }
            case "buff":
            {
                boolean applied = buff.applyBuff(self, name);
                detail[0] = (applied ? "applied buff " : "buff failed ") + name;
                return applied;
            }
            default:
                detail[0] = "unknown kind " + kind;
                return false;
        }
    }

    public int gmBridgePayOk(obj_id self, dictionary params) throws InterruptedException
    {
        gm_bridge_lib.writeResult(params.getString("id"), true, getPlayerName(self), "granted credits " + params.getInt("amount") + " (bank)", null);
        return SCRIPT_CONTINUE;
    }

    public int gmBridgePayFail(obj_id self, dictionary params) throws InterruptedException
    {
        gm_bridge_lib.writeResult(params.getString("id"), false, getPlayerName(self), "credit transfer failed", null);
        return SCRIPT_CONTINUE;
    }

    private boolean doAct(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        String action = gm_bridge_lib.str(p, "action");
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
                return revokeSkills(self, gm_bridge_lib.str(p, "prefixes"), detail);
            case "clearbuffs":
                detail[0] = buff.removeAllBuffs(self) ? "buffs cleared" : "no buffs removed";
                return true;
            case "warp":
            {
                String scene = gm_bridge_lib.str(p, "scene").isEmpty() ? getCurrentSceneName() : gm_bridge_lib.str(p, "scene");
                float x = Float.parseFloat(gm_bridge_lib.str(p, "x"));
                float y = gm_bridge_lib.str(p, "y").isEmpty() ? 0.0f : Float.parseFloat(gm_bridge_lib.str(p, "y"));
                float z = Float.parseFloat(gm_bridge_lib.str(p, "z"));
                // the frog's Warps call: world coordinates, no cell
                warpPlayer(self, scene, x, y, z, null, 0.0f, 0.0f, 0.0f, "", false);
                detail[0] = "warp " + scene + " " + x + " " + y + " " + z;
                return true;
            }
            default:
                detail[0] = "unknown action " + action;
                return false;
        }
    }

    /** Revoke every skill starting with one of the prefixes; skills with dependants go on a later pass. */
    private static boolean revokeSkills(obj_id self, String raw, String[] detail) throws InterruptedException
    {
        String[] prefixes = raw.toLowerCase().split(",");
        for (int i = 0; i < prefixes.length; ++i)
        {
            prefixes[i] = prefixes[i].trim();
            if (prefixes[i].length() < 6) // a short prefix would sweep whole trees
            {
                detail[0] = "bad prefix '" + prefixes[i] + "' (6+ chars)";
                return false;
            }
        }
        int revoked = 0;
        for (int pass = 0; pass < 12; ++pass)
        {
            int before = revoked;
            for (String s : heldSkills(self, prefixes))
            {
                skill.revokeSkillSilent(self, s);
                if (!hasSkill(self, s))
                {
                    ++revoked;
                }
            }
            if (revoked == before)
            {
                break;
            }
        }
        int left = heldSkills(self, prefixes).size();
        detail[0] = "revoked " + revoked + " skill(s) matching " + raw + (left > 0 ? ", " + left + " still held" : "");
        return left == 0;
    }

    private static List<String> heldSkills(obj_id self, String[] prefixes) throws InterruptedException
    {
        List<String> out = new ArrayList<>();
        String[] skills = getSkillListingForPlayer(self);
        for (String s : skills == null ? new String[0] : skills)
        {
            for (String pre : prefixes)
            {
                if (s != null && s.startsWith(pre))
                {
                    out.add(s);
                    break;
                }
            }
        }
        return out;
    }

    /** What a game master reads first: level, profession, faction, place, credits, counts. */
    private static boolean doInspect(obj_id self, String[] detail) throws InterruptedException
    {
        location here = getLocation(self);
        String[] skills = getSkillListingForPlayer(self);
        int[] active = questGetAllActiveQuestIds(self);
        int[] completed = questGetAllCompletedQuestIds(self);
        detail[0] = "level=" + getLevel(self) + " profession=" + getSkillTemplate(self) + " faction=" + factions.getFaction(self)
                + " scene=" + getCurrentSceneName() + " x=" + (int)here.x + " y=" + (int)here.y + " z=" + (int)here.z + " indoors=" + isIdValid(here.cell)
                + " cash=" + getCashBalance(self) + " bank=" + getBankBalance(self)
                + " skills=" + (skills == null ? 0 : skills.length)
                + " quests_active=" + (active == null ? 0 : active.length) + " quests_completed=" + (completed == null ? 0 : completed.length);
        return true;
    }

    /** Ground quests, as the QA quest tool does them: list, status, grant, complete (an active quest), clear. */
    private static boolean doQuest(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        String action = gm_bridge_lib.str(p, "action");
        if (action.equals("list"))
        {
            boolean completed = gm_bridge_lib.str(p, "state").equals("completed");
            String match = gm_bridge_lib.str(p, "match").toLowerCase();
            int[] ids = completed ? questGetAllCompletedQuestIds(self) : questGetAllActiveQuestIds(self);
            StringBuilder names = new StringBuilder();
            int count = 0;
            for (int questId : ids == null ? new int[0] : ids)
            {
                String name = questGetQuestName(questId);
                if (name == null || name.isEmpty() || !name.toLowerCase().contains(match))
                {
                    continue;
                }
                ++count;
                names.append(' ').append(name.startsWith("quest/") ? name.substring(6) : name);
            }
            detail[0] = (completed ? "completed" : "active") + " quests " + count + ":" + names;
            return true;
        }
        String name = gm_bridge_lib.str(p, "name");
        int questId = name.isEmpty() ? 0 : groundquests.getQuestIdFromString(name); // 0 for an unknown name
        if (questId == 0)
        {
            detail[0] = "unknown quest '" + name + "'";
            return false;
        }
        boolean active = questIsQuestActive(questId, self);
        boolean complete = questIsQuestComplete(questId, self);
        String state = "quest " + name + " active=" + active + " complete=" + complete;
        switch (action)
        {
            case "status":
                detail[0] = state;
                return true;
            case "grant":
            {
                if (active)
                {
                    detail[0] = state + " (already active)";
                    return true;
                }
                int result = questActivateQuest(questId, self, self);
                detail[0] = (result == 0 ? "granted quest " : "grant refused (code " + result + ") for quest ") + name;
                return result == 0;
            }
            case "complete":
            {
                if (!active)
                {
                    detail[0] = state + " (only an active quest can be completed)";
                    return false;
                }
                // Finish the tasks, not only the quest: the follow-on quest (GRANT_QUEST_ON_COMPLETE) and the
                // signals hang on the tasks, and fire from OnTaskCompleted. Completing a task can activate the next.
                int tasks = 0;
                for (int pass = 0; pass < 16 && questIsQuestActive(questId, self); ++pass)
                {
                    int before = tasks;
                    for (int task = 0; task < 16; ++task)
                    {
                        if (questIsTaskActive(questId, task, self) && questCompleteTask(questId, task, self) == 0)
                        {
                            ++tasks;
                        }
                    }
                    if (tasks == before)
                    {
                        break;
                    }
                }
                int result = questIsQuestActive(questId, self) ? questCompleteQuest(questId, self) : 0;
                detail[0] = (result == 0 ? "completed quest " : "complete refused (code " + result + ") for quest ") + name + " (" + tasks + " task(s) completed)";
                return result == 0;
            }
            case "clear":
                questClearQuest(questId, self);
                detail[0] = "cleared quest " + name + " (was active=" + active + " complete=" + complete + ")";
                return true;
            default:
                detail[0] = "unknown action " + action;
                return false;
        }
    }

    private boolean doSpawn(obj_id self, dictionary p, String[] detail, List<String> objects) throws InterruptedException
    {
        String mobile = gm_bridge_lib.str(p, "mobile");
        int count = gm_bridge_lib.num(p, "count", 1, 1, 20);
        int radius = gm_bridge_lib.num(p, "radius", 15, 0, 100);
        int level = gm_bridge_lib.num(p, "level", -1, 1, 90);
        location here = getLocation(self);
        boolean indoors = isIdValid(here.cell);
        for (int i = 0; i < count; ++i)
        {
            location at = new location(here);
            if (!indoors && radius > 0)
            {
                at = utils.getRandomAwayLocation(at, Math.min(2.0f, radius), (float)radius); // the spawners' scatter
            }
            obj_id mob = create.object(mobile, at, level);
            if (!isIdValid(mob))
            {
                break;
            }
            objects.add(gm_bridge_lib.oidString(mob));
        }
        detail[0] = "spawned " + mobile + " x" + objects.size() + (objects.size() < count ? " of " + count + " (unknown mobile or create failed)" : "")
                + (level > 0 ? " level " + level : "") + (indoors ? " (indoors, no scatter)" : "");
        return !objects.isEmpty();
    }

    private boolean doQatool(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        String command = gm_bridge_lib.str(p, "command");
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
