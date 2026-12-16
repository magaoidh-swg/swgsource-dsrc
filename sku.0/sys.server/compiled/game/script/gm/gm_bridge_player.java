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
                case "faction":
                    ok = doFaction(self, p, detail);
                    break;
                case "badge":
                    ok = doBadge(self, p, detail);
                    break;
                case "collection":
                    ok = doCollection(self, p, detail);
                    break;
                case "objvar":
                    ok = doObjvar(self, p, detail);
                    break;
                case "inventory":
                    ok = doInventory(self, detail);
                    break;
                case "lots":
                    ok = doLots(self, p, detail);
                    break;
                case "broadcast":
                    ok = doBroadcast(self, p, detail);
                    break;
                case "spawn":
                    ok = doSpawn(self, p, detail, objects);
                    break;
                case "qatool":
                    ok = doQatool(self, p, detail);
                    break;
                case "scene":
                    ok = doScene(self, p, detail, objects);
                    break;
                case "narrate":
                    ok = doNarrate(self, p, detail);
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
        boolean hasObjects = verb.equals("grant") || verb.equals("spawn") || verb.equals("scene");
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
            case "kill": // gm.cmd cmdKillPlayer
                if (isDead(self))
                {
                    detail[0] = "already dead";
                    return true;
                }
                setPosture(self, POSTURE_INCAPACITATED);
                pclib.coupDeGrace(self, self, true, true);
                detail[0] = "killed";
                return true;
            case "freeze":
            case "unfreeze": // gm.cmd cmdFreezePlayer
                setState(self, STATE_FROZEN, action.equals("freeze"));
                detail[0] = action.equals("freeze") ? "frozen (cannot move until unfreeze)" : "unfrozen";
                return true;
            case "invulnerable":
            case "vulnerable": // gm.cmd cmdInvulnerable
                if (action.equals("invulnerable"))
                {
                    setObjVar(self, "invulnerable", 1);
                }
                else
                {
                    removeObjVar(self, "invulnerable");
                }
                setInvulnerable(self, action.equals("invulnerable"));
                detail[0] = action.equals("invulnerable") ? "invulnerable on" : "invulnerable off";
                return true;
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
                + " quests_active=" + (active == null ? 0 : active.length) + " quests_completed=" + (completed == null ? 0 : completed.length)
                + " god=" + isGod(self) + " admin=" + inAdminTable(self);
        return true;
    }

    /**
     * Whether the account is listed in the server's admin table. Not base_class.isInAdminTable: that
     * answers true for everyone while adminGodToAll is on.
     */
    private static boolean inAdminTable(obj_id self) throws InterruptedException
    {
        String table = getConfigSetting("ConnectionServer", "adminAccountDataTable");
        String account = getPlayerAccountUsername(self);
        if (table == null || !table.startsWith("datatables/") || account == null || account.isEmpty())
        {
            return false;
        }
        String[] admins = dataTableGetStringColumn(table, "AdminAccounts");
        for (String admin : admins == null ? new String[0] : admins)
        {
            if (account.equalsIgnoreCase(admin))
            {
                return true;
            }
        }
        return false;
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

    /** Faction, as gm.cmd cmdSetFaction and cmdSetFactionStanding do it for a player. Rebel, Imperial or neutral only. */
    private static boolean doFaction(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        String action = gm_bridge_lib.str(p, "action");
        if (action.equals("get"))
        {
            detail[0] = "faction=" + factions.getFaction(self) + " rebel_standing=" + (int)factions.getFactionStanding(self, factions.FACTION_REBEL)
                    + " imperial_standing=" + (int)factions.getFactionStanding(self, factions.FACTION_IMPERIAL);
            return true;
        }
        String faction = gm_bridge_lib.str(p, "faction");
        boolean aligned = faction.equals(factions.FACTION_REBEL) || faction.equals(factions.FACTION_IMPERIAL);
        if (action.equals("set"))
        {
            if (faction.equals("neutral"))
            {
                pvpMakeNeutral(self);
                detail[0] = "faction set to neutral";
                return true;
            }
            if (!aligned)
            {
                detail[0] = "faction must be Rebel, Imperial or neutral";
                return false;
            }
            int pvpFaction = dataTableGetInt(factions.FACTION_TABLE, factions.getFactionNumber(faction), "pvpFaction");
            if (pvpFaction == 0 || pvpFaction == factions.AD_HOC_FACTION)
            {
                detail[0] = "no pvp faction for " + faction;
                return false;
            }
            pvpSetAlignedFaction(self, pvpFaction);
            String status = gm_bridge_lib.str(p, "status");
            if (status.equals("declared"))
            {
                pvpMakeDeclared(self);
            }
            else if (status.equals("onleave"))
            {
                pvpMakeOnLeave(self);
            }
            else
            {
                status = "covert";
                pvpMakeCovert(self);
            }
            detail[0] = "faction set to " + faction + " (" + status + ")";
            return true;
        }
        if (action.equals("standing"))
        {
            if (!aligned)
            {
                detail[0] = "faction must be Rebel or Imperial";
                return false;
            }
            factions.setFactionStanding(self, faction, gm_bridge_lib.num(p, "value", 0, -5000, 5000));
            detail[0] = faction + " standing is now " + (int)factions.getFactionStanding(self, faction);
            return true;
        }
        detail[0] = "unknown action " + action;
        return false;
    }

    /** Badges are collection slots: has, grant, revoke by slot name. An unknown name is refused before any change. */
    private static boolean doBadge(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        String action = gm_bridge_lib.str(p, "action");
        String name = gm_bridge_lib.str(p, "name");
        if (name.isEmpty() || getCollectionSlotInfo(name) == null)
        {
            detail[0] = "unknown badge '" + name + "'";
            return false;
        }
        boolean has = badge.hasBadge(self, name);
        switch (action)
        {
            case "has":
                detail[0] = "badge " + name + " held=" + has;
                return true;
            case "grant":
                if (has)
                {
                    detail[0] = "already has badge " + name;
                    return true;
                }
                detail[0] = (badge.grantBadge(self, name) ? "granted badge " : "badge grant failed ") + name;
                return badge.hasBadge(self, name);
            case "revoke":
                if (!has)
                {
                    detail[0] = "does not have badge " + name;
                    return true;
                }
                badge.revokeBadge(self, name, true);
                detail[0] = (badge.hasBadge(self, name) ? "badge revoke failed " : "revoked badge ") + name;
                return !badge.hasBadge(self, name);
            default:
                detail[0] = "unknown action " + action;
                return false;
        }
    }

    /** Collections: a collection's slots and which are done, one slot's value, or add to a slot. */
    private static boolean doCollection(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        String action = gm_bridge_lib.str(p, "action");
        String name = gm_bridge_lib.str(p, "name");
        if (action.equals("status"))
        {
            String[] slots = name.isEmpty() ? null : getAllCollectionSlotsInCollection(name);
            if (slots == null || slots.length == 0)
            {
                detail[0] = "unknown collection '" + name + "'";
                return false;
            }
            StringBuilder sb = new StringBuilder();
            int done = 0;
            for (String slot : slots)
            {
                boolean complete = hasCompletedCollectionSlot(self, slot);
                done += complete ? 1 : 0;
                sb.append(' ').append(slot).append(complete ? "=done" : "=" + getCollectionSlotValue(self, slot));
            }
            detail[0] = "collection " + name + " " + done + "/" + slots.length + ":" + sb;
            return true;
        }
        if (name.isEmpty() || getCollectionSlotInfo(name) == null)
        {
            detail[0] = "unknown collection slot '" + name + "'";
            return false;
        }
        if (action.equals("slot"))
        {
            detail[0] = "slot " + name + " value=" + getCollectionSlotValue(self, name) + " complete=" + hasCompletedCollectionSlot(self, name);
            return true;
        }
        if (action.equals("add"))
        {
            int count = gm_bridge_lib.num(p, "count", 1, 1, 1000);
            boolean changed = modifyCollectionSlotValue(self, name, count);
            detail[0] = (changed ? "added " + count + " to slot " : "slot not changed ") + name + " (value=" + getCollectionSlotValue(self, name) + " complete=" + hasCompletedCollectionSlot(self, name) + ")";
            return changed;
        }
        detail[0] = "unknown action " + action;
        return false;
    }

    /** Object variables on the player: get, list (by prefix), set (int, float or string), remove. */
    private static boolean doObjvar(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        String action = gm_bridge_lib.str(p, "action");
        String name = gm_bridge_lib.str(p, "name");
        if (action.equals("list"))
        {
            String packed = name.isEmpty() ? getPackedObjvars(self) : getPackedObjvars(self, name);
            detail[0] = "objvars" + (name.isEmpty() ? "" : " under " + name) + ": " + (packed == null || packed.isEmpty() ? "(none)" : packed);
            return true;
        }
        if (!name.matches("[A-Za-z0-9_.]{1,100}"))
        {
            detail[0] = "name: letters, digits, _ and . (1 to 100)";
            return false;
        }
        switch (action)
        {
            case "get":
            {
                obj_var value = hasObjVar(self, name) ? getObjVar(self, name) : null;
                detail[0] = value == null ? "objvar " + name + " is not set" : "objvar " + name + " = " + String.valueOf(value.getData());
                return true;
            }
            case "set":
            {
                String type = gm_bridge_lib.str(p, "type");
                String value = p.getString("value") == null ? "" : p.getString("value");
                boolean done;
                if (type.equals("int"))
                {
                    done = setObjVar(self, name, Integer.parseInt(value.trim()));
                }
                else if (type.equals("float"))
                {
                    done = setObjVar(self, name, Float.parseFloat(value.trim()));
                }
                else if (type.equals("string") && value.length() <= 500)
                {
                    done = setObjVar(self, name, value);
                }
                else
                {
                    detail[0] = "type must be int, float or string (at most 500 characters)";
                    return false;
                }
                detail[0] = (done ? "set objvar " : "objvar set failed ") + name;
                return done;
            }
            case "remove":
                if (!hasObjVar(self, name))
                {
                    detail[0] = "objvar " + name + " is not set";
                    return true;
                }
                removeObjVar(self, name);
                detail[0] = "removed objvar " + name;
                return !hasObjVar(self, name);
            default:
                detail[0] = "unknown action " + action;
                return false;
        }
    }

    /** What is in the inventory: object id and static item name or template, up to 60. */
    private static boolean doInventory(obj_id self, String[] detail) throws InterruptedException
    {
        obj_id inv = utils.getInventoryContainer(self);
        obj_id[] items = isIdValid(inv) ? getContents(inv) : null;
        if (items == null)
        {
            detail[0] = "no inventory";
            return false;
        }
        StringBuilder sb = new StringBuilder("inventory " + items.length + " item(s):");
        for (int i = 0; i < items.length && i < 60; ++i)
        {
            String name = getStaticItemName(items[i]);
            sb.append(' ').append(gm_bridge_lib.oidString(items[i])).append('=').append(name == null || name.isEmpty() ? getTemplateName(items[i]) : name);
        }
        detail[0] = sb.toString() + (items.length > 60 ? " (first 60)" : "");
        return true;
    }

    /** Housing lots for the account: read, or adjust by delta (gm.cmd cmdAdjustLotCount). */
    private static boolean doLots(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        obj_id playerObject = getPlayerObject(self);
        int delta = gm_bridge_lib.num(p, "delta", 0, -50, 50);
        if (delta != 0)
        {
            adjustLotCount(playerObject, delta);
        }
        detail[0] = "lots used=" + getAccountNumLots(playerObject) + (delta != 0 ? " (adjusted by " + delta + ")" : "");
        return true;
    }

    /** A system message to the player's planet, or to players within range of them (at most 256 m). */
    private static boolean doBroadcast(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        String scope = gm_bridge_lib.str(p, "scope");
        String text = gm_bridge_lib.str(p, "text");
        if (text.isEmpty() || text.length() > 400)
        {
            detail[0] = "text: 1 to 400 characters";
            return false;
        }
        if (scope.equals("planet"))
        {
            sendSystemMessagePlanetTestingOnly(text);
            detail[0] = "broadcast to " + getCurrentSceneName();
            return true;
        }
        if (scope.equals("area"))
        {
            int range = gm_bridge_lib.num(p, "range", 64, 1, 256);
            obj_id[] players = getAllPlayers(getLocation(self), (float)range);
            int count = 0;
            for (obj_id player : players == null ? new obj_id[0] : players)
            {
                sendSystemMessageTestingOnly(player, text);
                ++count;
            }
            detail[0] = "broadcast to " + count + " player(s) within " + range + " m";
            return true;
        }
        detail[0] = "scope must be galaxy, planet or area";
        return false;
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

    /** Spawn actors for a scene near the player: NPCs with gm.gm_actor attached that remove themselves after a time. */
    private boolean doScene(obj_id self, dictionary p, String[] detail, List<String> objects) throws InterruptedException
    {
        String scene = gm_bridge_lib.str(p, "scene");
        String mobile = gm_bridge_lib.str(p, "mobile");
        String name = gm_bridge_lib.str(p, "name");
        if (!scene.matches("[a-z0-9_-]{1,32}"))
        {
            detail[0] = "scene: [a-z0-9_-]{1,32}";
            return false;
        }
        if (name.length() > 40)
        {
            detail[0] = "name: up to 40 characters";
            return false;
        }
        int count = gm_bridge_lib.num(p, "count", 1, 1, 6);
        int radius = gm_bridge_lib.num(p, "radius", 6, 0, 60);
        // no level given: the player's own, so a fight is a fair one
        int level = gm_bridge_lib.num(p, "level", Math.max(1, Math.min(90, getLevel(self))), 1, 90);
        int minutes = gm_bridge_lib.num(p, "minutes", 30, 1, 180);
        boolean hold = !gm_bridge_lib.str(p, "hold").equals("0");
        String toughness = gm_bridge_lib.str(p, "toughness");
        if (!toughness.isEmpty() && !toughness.matches("normal|elite|boss"))
        {
            detail[0] = "toughness: normal, elite or boss";
            return false;
        }
        location here = getLocation(self);
        boolean indoors = isIdValid(here.cell);
        for (int i = 0; i < count; ++i)
        {
            location at = new location(here);
            if (!indoors && radius > 0)
            {
                at = utils.getRandomAwayLocation(at, Math.min(2.0f, radius), (float)radius);
            }
            obj_id mob = create.object(mobile, at, level);
            if (!isIdValid(mob))
            {
                break;
            }
            setObjVar(mob, gm_actor.VAR + ".scene", scene);
            if (toughness.equals("elite") || toughness.equals("boss"))
            {
                toughen(mob, level, toughness.equals("boss") ? 2 : 1);
            }
            if (!name.isEmpty())
            {
                setName(mob, pgc_quests.useFilteredQuestText(name));
            }
            if (hold)
            {
                setInvulnerable(mob, true);
                ai_lib.setDefaultCalmBehavior(mob, ai_lib.BEHAVIOR_SENTINEL);
            }
            attachScript(mob, "gm.gm_actor");
            messageTo(mob, "gmActorExpire", null, minutes * 60, false);
            faceTo(mob, self);
            objects.add(gm_bridge_lib.oidString(mob));
        }
        detail[0] = "scene " + scene + ": " + mobile + " x" + objects.size() + (objects.size() < count ? " of " + count + " (unknown mobile or create failed)" : "")
                + ", level " + level + (toughness.isEmpty() ? "" : " " + toughness) + (hold ? ", holding (cannot be attacked until told to attack)" : "") + ", gone in " + minutes + " min";
        return !objects.isEmpty();
    }

    /** Health and weapon damage of the elite (1) or boss (2) class at this level, as create.initializeCreature sets them. */
    private static void toughen(obj_id mob, int level, int difficultyClass) throws InterruptedException
    {
        String prefix = difficultyClass == 2 ? "Boss_" : "Elite_";
        int health = dataTableGetInt(create.STAT_BALANCE_TABLE, level - 1, prefix + "HP");
        float damagePerSecond = dataTableGetFloat(create.STAT_BALANCE_TABLE, level - 1, prefix + "damagePerSecond");
        if (health <= 0 || damagePerSecond <= 0)
        {
            return;
        }
        setObjVar(mob, "difficultyClass", difficultyClass);
        setMaxAttrib(mob, HEALTH, health);
        setAttrib(mob, HEALTH, health);
        obj_id[] held = {
            getCurrentWeapon(mob),
            getDefaultWeapon(mob),
            aiHasPrimaryWeapon(mob) ? aiGetPrimaryWeapon(mob) : null,
            aiHasSecondaryWeapon(mob) ? aiGetSecondaryWeapon(mob) : null
        };
        for (obj_id weapon : held)
        {
            float speed = isIdValid(weapon) ? getWeaponAttackSpeed(weapon) : 0.0f;
            if (speed > 0.0f)
            {
                setWeaponMaxDamage(weapon, Math.round(damagePerSecond * speed * 1.5f));
                setWeaponMinDamage(weapon, Math.round(damagePerSecond * speed * 0.5f));
                weapons.setWeaponData(weapon);
            }
        }
    }

    /** Free text to the player: a system message, a pop-up, a comm call or a mail. */
    private static boolean doNarrate(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        String how = gm_bridge_lib.str(p, "how");
        String text = p.getString("text") == null ? "" : p.getString("text").trim();
        String title = gm_bridge_lib.str(p, "title");
        int max = how.equals("message") ? 400 : how.equals("comm") ? 500 : 2000;
        if (text.isEmpty() || text.length() > max)
        {
            detail[0] = "text: 1 to " + max + " characters for " + how;
            return false;
        }
        if (title.length() > 60)
        {
            detail[0] = "title: up to 60 characters";
            return false;
        }
        text = pgc_quests.useFilteredQuestText(text);
        switch (how)
        {
            case "message":
                sendSystemMessageTestingOnly(self, text);
                detail[0] = "system message sent";
                return true;
            case "box":
                sui.msgbox(self, self, text, sui.OK_ONLY, title.isEmpty() ? " " : title, sui.MSG_NORMAL, "noHandler");
                detail[0] = "pop-up shown";
                return true;
            case "comm":
            {
                String portrait = gm_bridge_lib.str(p, "portrait");
                if (!portrait.isEmpty() && !portrait.matches("object/[a-z0-9_/]{1,120}\\.iff"))
                {
                    detail[0] = "portrait: a server object template (object/....iff)";
                    return false;
                }
                prose_package pp = prose.getPackage(new string_id("saga_system", "holocron_string_message"), self, self);
                prose.setTO(pp, text);
                commPlayers(self, portrait.isEmpty() ? null : portrait, null, (float)gm_bridge_lib.num(p, "seconds", 12, 3, 60), self, pp);
                detail[0] = "comm call sent";
                return true;
            }
            case "mail":
            {
                String from = gm_bridge_lib.str(p, "from");
                if (!from.matches("[A-Za-z][A-Za-z '-]{1,30}"))
                {
                    detail[0] = "from: a sender name of letters, 2 to 31 characters";
                    return false;
                }
                chatSendPersistentMessage(from, self, title.isEmpty() ? "(no subject)" : title, text, null);
                detail[0] = "mail sent";
                return true;
            }
            default:
                detail[0] = "how: message, box, comm or mail";
                return false;
        }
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
