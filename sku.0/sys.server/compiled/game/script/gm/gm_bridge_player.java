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
        if (!gm_bridge_lib.leased())
        {
            return; // bridge 10: no observation without the service's lease on this game server
        }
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
            if (gm_bridge_lib.handbackMode())
            {
                queueLoginClean(self); // bridge 10: base_player attached it again; it is cleaned once the login has finished
                return SCRIPT_CONTINUE;
            }
            writeLoginEvent(self, "login");
        }
        return SCRIPT_CONTINUE;
    }

    public int OnLogin(obj_id self) throws InterruptedException
    {
        if (gm_bridge_lib.handbackMode())
        {
            queueLoginClean(self);
            return SCRIPT_CONTINUE;
        }
        writeLoginEvent(self, "login");
        return SCRIPT_CONTINUE;
    }

    public int OnLogout(obj_id self) throws InterruptedException
    {
        endCleanAtLogout(self); // bridge 10: a clean that runs, or is queued, answers now
        utils.removeScriptVarTree(self, INTEREST); // interests do not outlive the session
        // the engine drops the player's windows and bar at logout: none can answer or need closing later
        utils.removeScriptVarTree(self, ASK);
        utils.removeScriptVar(self, TIMER_VAR);
        utils.removeScriptVar(self, TIMER_LEASE);
        utils.removeScriptVar(self, WINDOW_LOOK);
        writeLoginEvent(self, "logout");
        return SCRIPT_CONTINUE;
    }

    /** The resource type of the player's survey in progress, set by item.survey_tool.survey_tool_script. */
    public static final String SURVEY_VAR = "gm_survey";

    /** A player's own survey: its richest point as a "survey" event. base_player's waypoint still follows. */
    public int OnSurveyDataReceived(obj_id self, float[] xVals, float[] zVals, float[] efficiencies) throws InterruptedException
    {
        if (!gm_bridge_lib.leased())
        {
            return SCRIPT_CONTINUE; // bridge 10: nothing read or removed without the lease (the next survey sets the variable again)
        }
        String type = utils.getStringScriptVar(self, SURVEY_VAR);
        utils.removeScriptVar(self, SURVEY_VAR);
        if (efficiencies == null || efficiencies.length == 0)
        {
            return SCRIPT_CONTINUE;
        }
        int best = 0;
        for (int i = 1; i < efficiencies.length; ++i)
        {
            if (efficiencies[i] > efficiencies[best])
            {
                best = i;
            }
        }
        gm_bridge_lib.writeEvent("survey", ",\"player\":" + gm_bridge_lib.json(getPlayerName(self)) + ",\"oid\":" + gm_bridge_lib.json(gm_bridge_lib.oidString(self))
                + ",\"scene\":" + gm_bridge_lib.json(getCurrentSceneName()) + ",\"resource\":" + gm_bridge_lib.json(type == null ? "" : type)
                + ",\"x\":" + Math.round(xVals[best]) + ",\"z\":" + Math.round(zVals[best])
                + ",\"density\":" + String.format(java.util.Locale.ROOT, "%.3f", efficiencies[best]) + ",\"points\":" + efficiencies.length);
        return SCRIPT_CONTINUE;
    }

    /** At most this many bytes of chat lines in a "report" event, so that the line stays under 4 KB. */
    public static final int REPORT_CHAT_MAX = 2600;

    /**
     * The game's own /report, once it is accepted (ReportManager::handleMessage: the reported player
     * said something in the reporter's chat log), as a "report" event: who reported whom, the reason
     * (text after a "|" in "/report Name|reason", which the client sends with its voice chat details,
     * never written) and the chat lines the game attached, oldest first, the reported player's kept
     * first when they do not all fit. The report's header, with account names, is not written. What
     * the game does with a report is unchanged: nothing else handles this trigger.
     */
    public int OnPlayerReportedChat(obj_id self, obj_id reported, String report) throws InterruptedException
    {
        if (!gm_bridge_lib.leased())
        {
            return SCRIPT_CONTINUE; // bridge 10: no observation without the service's lease on this game server
        }
        String name = isIdValid(reported) ? getPlayerName(reported) : null;
        String reason = "";
        List<String> lines = new ArrayList<>();
        String[] parts = (report == null ? "" : report).split("\n");
        for (int i = 0; i < parts.length; ++i)
        {
            String line = parts[i];
            if (line.startsWith("Client sent data:"))
            {
                // what the client sent after the name: the reason first, when there is one, then its voice chat details
                String sent = i + 1 < parts.length ? parts[i + 1] : "";
                sent = sent.indexOf('|') < 0 ? sent : sent.substring(0, sent.indexOf('|'));
                reason = sent.startsWith("Vivox") ? "" : sent.trim();
                reason = reason.length() > 300 ? reason.substring(0, 300) : reason;
                break;
            }
            if (line.matches("\\[ *[0-9]+\\] .*"))
            {
                line = line.substring(line.indexOf("] ") + 2);
                lines.add(line.length() > 300 ? line.substring(0, 300) : line);
            }
            else if (line.startsWith("Harassing: ") && line.indexOf(" (") > 11 && name == null)
            {
                name = line.substring(11, line.indexOf(" ("));
                name = name.substring(name.lastIndexOf('.') + 1);
            }
            else if (!lines.isEmpty() && !line.isEmpty())
            {
                lines.set(lines.size() - 1, lines.get(lines.size() - 1) + "\n" + line);
            }
        }
        name = name == null ? "" : name;
        String who = name.toLowerCase().split(" ")[0];
        // what fits: the reported player's lines, then the others, newest first
        boolean[] keep = new boolean[lines.size()];
        int room = REPORT_CHAT_MAX;
        int kept = 0;
        for (int pass = 0; pass < 2; ++pass)
        {
            for (int i = lines.size() - 1; i >= 0; --i)
            {
                if (keep[i] || (pass == 0) != saidBy(lines.get(i), who))
                {
                    continue;
                }
                int size = gm_bridge_lib.json(lines.get(i)).getBytes(java.nio.charset.StandardCharsets.UTF_8).length + 1;
                if (size <= room)
                {
                    keep[i] = true;
                    room -= size;
                    kept++;
                }
            }
        }
        StringBuilder sb = new StringBuilder(",\"player\":").append(gm_bridge_lib.json(getPlayerName(self)))
                .append(",\"oid\":").append(gm_bridge_lib.json(gm_bridge_lib.oidString(self)))
                .append(",\"scene\":").append(gm_bridge_lib.json(getCurrentSceneName()))
                .append(",\"reported\":").append(gm_bridge_lib.json(name))
                .append(",\"reported_oid\":").append(gm_bridge_lib.json(isIdValid(reported) ? gm_bridge_lib.oidString(reported) : "0"))
                .append(",\"reason\":").append(gm_bridge_lib.json(reason))
                .append(",\"lines\":[");
        boolean first = true;
        for (int i = 0; i < lines.size(); ++i)
        {
            if (keep[i])
            {
                sb.append(first ? "" : ",").append(gm_bridge_lib.json(lines.get(i)));
                first = false;
            }
        }
        sb.append("],\"lines_total\":").append(lines.size()).append(",\"lines_left_out\":").append(lines.size() - kept);
        gm_bridge_lib.writeEvent("report", sb.toString());
        return SCRIPT_CONTINUE;
    }

    /** Whether a chat line of a report ("<time> [<channel>] <from>[ -> <to>]: <text>") was said by that first name. */
    private static boolean saidBy(String line, String who)
    {
        int at = line.indexOf("] ");
        if (who.isEmpty() || at < 0)
        {
            return false;
        }
        String from = line.substring(at + 2);
        int end = from.indexOf(": ");
        int arrow = from.indexOf(" -> ");
        from = from.substring(0, arrow >= 0 && (end < 0 || arrow < end) ? arrow : Math.max(0, end)).toLowerCase();
        return from.equals(who) || from.endsWith("." + who);
    }

    // ---- Interests (bridge 10, swg-gamemaster#556, #558) ----
    // The service asks this player's observer to notice one fact once: a named ground quest step completed,
    // a group joined or formed with others present, a visible collection slot crossing a value. Kept in
    // script variables under INTEREST on the player (in memory, gone at logout), at most INTEREST_MAX. A
    // trigger filters locally and queues one deferred check; the check re-reads the game's own state and
    // writes one "interest" event when it confirms the fact, then drops the interest. With no interest
    // set, or without the lease, a trigger returns at once and nothing is written. Every trigger answers
    // SCRIPT_CONTINUE, so the game's own handling goes on.

    public static final String INTEREST = "gm_interest";
    public static final int INTEREST_MAX = 8;
    /** A check queued longer ago than this (seconds) was lost (a planet change): the interest is armed again. */
    public static final int INTEREST_STALE = 30;
    /** Seconds from the trigger to the check: a step or a slot at once, a group once its joins have come in. */
    public static final int INTEREST_CHECK = 1;
    public static final int GROUP_SETTLE = 5;
    /** How near (metres, same planet) a group member must be to count as present. */
    public static final float GROUP_NEAR = 100.0f;
    public static final String COLLECTION_TABLE = "datatables/collection/collection.iff";

    private static String interestBase(String key)
    {
        return INTEREST + ".i." + key;
    }

    private static String[] interestKeys(obj_id self) throws InterruptedException
    {
        String keys = utils.getStringScriptVar(self, INTEREST + ".keys");
        return keys == null || keys.isEmpty() ? new String[0] : keys.split(",");
    }

    private static void setInterestKeys(obj_id self, List<String> keys) throws InterruptedException
    {
        if (keys.isEmpty())
        {
            utils.removeScriptVar(self, INTEREST + ".keys");
        }
        else
        {
            utils.setScriptVar(self, INTEREST + ".keys", String.join(",", keys));
        }
    }

    private static void dropInterest(obj_id self, String key) throws InterruptedException
    {
        utils.removeScriptVarTree(self, interestBase(key));
        List<String> keys = new ArrayList<>();
        for (String k : interestKeys(self))
        {
            if (!k.equals(key))
            {
                keys.add(k);
            }
        }
        setInterestKeys(self, keys);
    }

    /**
     * Whether a trigger has anything to look at: the lease held, then an interest kept. Every trigger asks this first,
     * so without the lease, or with no interest, it returns before anything is allocated, read, queued or written.
     */
    private static boolean listening(obj_id self) throws InterruptedException
    {
        return gm_bridge_lib.leased() && utils.hasScriptVar(self, INTEREST + ".keys");
    }

    /** The interests of a kind a trigger may act on: leased, not expired (those are dropped), no check queued. */
    private static List<String> armedInterests(obj_id self, String kind) throws InterruptedException
    {
        List<String> out = new ArrayList<>();
        if (!utils.hasScriptVar(self, INTEREST + ".keys"))
        {
            return out;
        }
        boolean leased = gm_bridge_lib.leased();
        int now = getCalendarTime();
        for (String key : interestKeys(self))
        {
            String base = interestBase(key);
            if (utils.getIntScriptVar(self, base + ".until") <= now)
            {
                dropInterest(self, key);
                continue;
            }
            int pending = utils.getIntScriptVar(self, base + ".pending");
            if (leased && kind.equals(utils.getStringScriptVar(self, base + ".kind")) && (pending <= 0 || now - pending >= INTEREST_STALE))
            {
                out.add(key);
            }
        }
        return out;
    }

    /** Queue the one check of an interest; it is not armed again until the check has run. */
    private void queueInterestCheck(obj_id self, String key, int delay) throws InterruptedException
    {
        utils.setScriptVar(self, interestBase(key) + ".pending", getCalendarTime());
        dictionary d = new dictionary();
        d.put("key", key);
        d.put("gen", utils.getIntScriptVar(self, interestBase(key) + ".gen"));
        messageTo(self, "gmInterestCheck", d, delay, false);
    }

    /** What an interest waits for, as list and add answer it. */
    private static String interestSubject(obj_id self, String base) throws InterruptedException
    {
        String kind = utils.getStringScriptVar(self, base + ".kind");
        switch (kind == null ? "" : kind)
        {
            case "task":
                return "quest=" + shortQuest(questGetQuestName(utils.getIntScriptVar(self, base + ".quest"))) + " task=" + utils.getIntScriptVar(self, base + ".task");
            case "group":
                String with = utils.getStringScriptVar(self, base + ".with");
                return "with=" + (with == null || with.isEmpty() ? "any" : with);
            default:
                return "slot=" + utils.getStringScriptVar(self, base + ".slot") + " value=" + utils.getIntScriptVar(self, base + ".value");
        }
    }

    /** A player's first name as the bridge's callers write it. */
    private static String firstName(obj_id o) throws InterruptedException
    {
        String name = getPlayerName(o);
        return name == null || name.isEmpty() ? "" : name.toLowerCase().split(" ")[0];
    }

    /** Whether the game shows a collection row (the slot, its collection, page or book) to players. */
    private static boolean collectionRowShown(String column, String name) throws InterruptedException
    {
        int row = name == null || name.isEmpty() ? -1 : dataTableSearchColumnForString(name, column, COLLECTION_TABLE);
        return row < 0 || dataTableGetInt(COLLECTION_TABLE, row, "hidden") == 0;
    }

    /**
     * interest: action add, list or clear.
     *   add:   key ([A-Za-z0-9_-]{1,40}; the same key again replaces it), run (the story run and revision,
     *          [A-Za-z0-9_.:-]{1,60}), ttl (60 to 86400 s), kind and its subject:
     *          task:       quest (a ground quest), task (its step: 0 to 15, or the step's TASK_NAME)
     *          group:      with (optional: a character who must be in the group and present)
     *          collection: slot (a slot the game shows and tells scripts about), value (optional: the
     *                      slot's maximum, 1 for a bit slot); refused when the slot is already there
     *   list:  every interest kept, expired ones dropped first
     *   clear: key, or every interest without one
     */
    private boolean doInterest(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        String action = gm_bridge_lib.str(p, "action");
        int now = getCalendarTime();
        if (action.equals("list"))
        {
            armedInterests(self, ""); // drops the expired
            String[] keys = interestKeys(self);
            StringBuilder sb = new StringBuilder("interests: " + keys.length + " of " + INTEREST_MAX);
            for (String key : keys)
            {
                String base = interestBase(key);
                int pending = utils.getIntScriptVar(self, base + ".pending");
                sb.append('\n').append(key).append(' ').append(utils.getStringScriptVar(self, base + ".kind")).append(' ').append(interestSubject(self, base))
                        .append(" run=").append(utils.getStringScriptVar(self, base + ".run"))
                        .append(" left=").append(utils.getIntScriptVar(self, base + ".until") - now)
                        .append(" pending=").append(pending > 0 && now - pending < INTEREST_STALE ? "1" : "0");
            }
            detail[0] = sb.toString();
            return true;
        }
        String key = gm_bridge_lib.str(p, "key");
        if (action.equals("clear"))
        {
            if (!key.isEmpty() && !key.matches("[A-Za-z0-9_-]{1,40}"))
            {
                detail[0] = "key: [A-Za-z0-9_-]{1,40}, or leave it out for all";
                return false;
            }
            int cleared = 0;
            for (String k : interestKeys(self))
            {
                if (key.isEmpty() || k.equals(key))
                {
                    dropInterest(self, k);
                    ++cleared;
                }
            }
            detail[0] = "cleared " + cleared;
            return true;
        }
        if (!action.equals("add"))
        {
            detail[0] = "action: add, list or clear";
            return false;
        }
        if (!key.matches("[A-Za-z0-9_-]{1,40}"))
        {
            detail[0] = "key: [A-Za-z0-9_-]{1,40}";
            return false;
        }
        String run = gm_bridge_lib.str(p, "run");
        if (!run.matches("[A-Za-z0-9_.:-]{1,60}"))
        {
            detail[0] = "run: [A-Za-z0-9_.:-]{1,60} (the story run and its revision)";
            return false;
        }
        String ttlText = gm_bridge_lib.str(p, "ttl");
        int ttl = ttlText.matches("[0-9]{1,5}") ? Integer.parseInt(ttlText) : -1;
        if (ttl < 60 || ttl > 86400)
        {
            detail[0] = "ttl: 60 to 86400 seconds";
            return false;
        }
        if (!gm_bridge_lib.leased())
        {
            detail[0] = gm_bridge_lib.NOT_LEASED + "; no interest kept";
            return false;
        }
        armedInterests(self, ""); // drops the expired first, so they never fill the eight
        List<String> keys = new ArrayList<>();
        for (String k : interestKeys(self))
        {
            if (!k.equals(key))
            {
                keys.add(k);
            }
        }
        if (keys.size() >= INTEREST_MAX)
        {
            detail[0] = "full: " + INTEREST_MAX + " interests on this character (clear one first)";
            return false;
        }
        String kind = gm_bridge_lib.str(p, "kind");
        int questId = 0;
        int task = 0;
        String with = "";
        String slot = "";
        int value = 0;
        String baseline;
        switch (kind)
        {
            case "task":
            {
                String quest = gm_bridge_lib.str(p, "quest");
                questId = quest.matches("[A-Za-z0-9_/]{1,100}") ? groundquests.getQuestIdFromString(quest) : 0;
                if (questId == 0)
                {
                    detail[0] = "quest: unknown quest '" + quest + "'";
                    return false;
                }
                int steps = Math.min(16, dataTableGetNumRows("datatables/questtask/" + questGetQuestName(questId) + ".iff"));
                String step = gm_bridge_lib.str(p, "task");
                task = step.matches("[0-9]{1,2}") ? Integer.parseInt(step) : step.matches("[A-Za-z0-9_]{1,64}") ? groundquests.getTaskId(questId, step) : -1;
                if (task < 0 || task >= steps)
                {
                    detail[0] = "task: a step of " + shortQuest(questGetQuestName(questId)) + " (0 to " + (steps - 1) + ", or its TASK_NAME)";
                    return false;
                }
                boolean active = questIsQuestActive(questId, self);
                baseline = "quest=" + (active ? "active" : questIsQuestComplete(questId, self) ? "complete" : "none")
                        + " task=" + (!active ? "none" : questIsTaskComplete(questId, task, self) ? "complete" : questIsTaskActive(questId, task, self) ? "active" : "none");
                break;
            }
            case "group":
            {
                with = gm_bridge_lib.str(p, "with").toLowerCase();
                if (!with.isEmpty() && (!with.matches("[a-z'-]{2,40}") || !isIdValid(getPlayerIdFromFirstName(with)) || with.equals(firstName(self))))
                {
                    detail[0] = "with: another character's first name, or leave it out";
                    return false;
                }
                baseline = isIdValid(getGroupObject(self)) ? "grouped" : "alone";
                break;
            }
            case "collection":
            {
                slot = gm_bridge_lib.str(p, "slot");
                int row = slot.matches("[a-z0-9_]{1,100}") ? dataTableSearchColumnForString(slot, "slotName", COLLECTION_TABLE) : -1;
                if (row < 0)
                {
                    detail[0] = "slot: not a collection slot";
                    return false;
                }
                String[] info = getCollectionSlotInfo(slot);
                if (!collectionRowShown("slotName", slot) || info == null || info.length < 3 || !collectionRowShown("collectionName", info[COLLECTION_INFO_INDEX_COLLECTION])
                        || !collectionRowShown("pageName", info[COLLECTION_INFO_INDEX_PAGE]) || !collectionRowShown("bookName", info[COLLECTION_INFO_INDEX_BOOK]))
                {
                    detail[0] = "slot: " + slot + " is hidden from players";
                    return false;
                }
                String[] categories = getCollectionSlotCategoryInfo(slot);
                if (categories != null && java.util.Arrays.asList(categories).contains("noScriptNotifyOnModify"))
                {
                    detail[0] = "slot: the game does not tell scripts about " + slot + " (noScriptNotifyOnModify)";
                    return false;
                }
                boolean counter = dataTableGetInt(COLLECTION_TABLE, row, "endSlotId") > 0; // as CollectionsDataTable reads a counter slot
                int max = counter ? dataTableGetInt(COLLECTION_TABLE, row, "maxSlotValue") : 1;
                String valueText = gm_bridge_lib.str(p, "value");
                int top = !counter ? 1 : max > 1 ? max : 1000000;
                value = valueText.isEmpty() ? (counter && max <= 1 ? -1 : top) : valueText.matches("[0-9]{1,7}") ? Integer.parseInt(valueText) : -1;
                if (value < 1 || value > top)
                {
                    detail[0] = "value: 1 to " + top + " for " + slot;
                    return false;
                }
                long current = getCollectionSlotValue(self, slot);
                if (current >= value)
                {
                    detail[0] = "slot " + slot + " is already at " + current + " (value " + value + "): nothing to cross";
                    return false;
                }
                baseline = "current=" + current;
                break;
            }
            default:
                detail[0] = "kind: task, group or collection";
                return false;
        }
        String base = interestBase(key);
        utils.removeScriptVarTree(self, base);
        int gen = utils.getIntScriptVar(self, INTEREST + ".gen") + 1;
        utils.setScriptVar(self, INTEREST + ".gen", gen);
        utils.setScriptVar(self, base + ".gen", gen);
        utils.setScriptVar(self, base + ".kind", kind);
        utils.setScriptVar(self, base + ".run", run);
        utils.setScriptVar(self, base + ".until", now + ttl);
        if (kind.equals("task"))
        {
            utils.setScriptVar(self, base + ".quest", questId);
            utils.setScriptVar(self, base + ".task", task);
        }
        else if (kind.equals("group"))
        {
            utils.setScriptVar(self, base + ".with", with);
        }
        else
        {
            utils.setScriptVar(self, base + ".slot", slot);
            utils.setScriptVar(self, base + ".value", value);
        }
        keys.add(key);
        setInterestKeys(self, keys);
        detail[0] = "interest " + key + " added kind=" + kind + " " + interestSubject(self, base) + " run=" + run + " ttl=" + ttl
                + " baseline=" + baseline + " (" + keys.size() + " of " + INTEREST_MAX + ")";
        return true;
    }

    /** The engine tells every script on the player after a ground quest step completed (PlayerObject::questCompleteQuestTask). */
    public int OnSomeTaskCompleted(obj_id self, int questCrc, int taskId) throws InterruptedException
    {
        if (!listening(self))
        {
            return SCRIPT_CONTINUE;
        }
        try
        {
            for (String key : armedInterests(self, "task"))
            {
                String base = interestBase(key);
                if (utils.getIntScriptVar(self, base + ".quest") == questCrc && utils.getIntScriptVar(self, base + ".task") == taskId)
                {
                    queueInterestCheck(self, key, INTEREST_CHECK);
                }
            }
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            System.err.println("gm.gm_bridge_player OnSomeTaskCompleted: " + t);
        }
        return SCRIPT_CONTINUE;
    }

    public int OnAddedToGroup(obj_id self, obj_id groupId) throws InterruptedException
    {
        if (listening(self))
        {
            noticeGroup(self);
        }
        return SCRIPT_CONTINUE;
    }

    public int OnGroupFormed(obj_id self, obj_id groupId) throws InterruptedException
    {
        if (listening(self))
        {
            noticeGroup(self);
        }
        return SCRIPT_CONTINUE;
    }

    /**
     * Fired on every member, past and present, when the group's members change (GroupUpdateObserver): the
     * only trigger a member already in the group gets when someone else joins. Signature as the engine's
     * table has it (ScriptFunctionTable: "OO[O[O[").
     */
    public int OnGroupMembersChanged(obj_id self, obj_id groupId, obj_id[] groupMembers, obj_id[] addedMembers, obj_id[] removedMembers) throws InterruptedException
    {
        if (addedMembers != null && addedMembers.length > 0 && listening(self))
        {
            noticeGroup(self);
        }
        return SCRIPT_CONTINUE;
    }

    /** A join, a formed group and a member added are one notice: the check, queued once, reads the group as it is then. */
    private void noticeGroup(obj_id self) throws InterruptedException
    {
        try
        {
            for (String key : armedInterests(self, "group"))
            {
                queueInterestCheck(self, key, GROUP_SETTLE);
            }
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            System.err.println("gm.gm_bridge_player group notice: " + t);
        }
    }

    public int OnCollectionSlotModified(obj_id self, String bookName, String pageName, String collectionName, String slotName, boolean isCounterTypeSlot, int previousValue, int currentValue, int maxSlotValue, boolean slotCompleted) throws InterruptedException
    {
        if (!listening(self))
        {
            return SCRIPT_CONTINUE;
        }
        try
        {
            for (String key : armedInterests(self, "collection"))
            {
                String base = interestBase(key);
                int value = utils.getIntScriptVar(self, base + ".value");
                // a rise across the value; a reset (down) is not one
                if (slotName != null && slotName.equals(utils.getStringScriptVar(self, base + ".slot")) && previousValue < value && currentValue >= value)
                {
                    queueInterestCheck(self, key, INTEREST_CHECK);
                }
            }
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            System.err.println("gm.gm_bridge_player OnCollectionSlotModified: " + t);
        }
        return SCRIPT_CONTINUE;
    }

    /** The one check of an interest: the game's state read again; one "interest" event when it confirms the fact. */
    public int gmInterestCheck(obj_id self, dictionary params) throws InterruptedException
    {
        String key = params.getString("key");
        String base = key == null ? null : interestBase(key);
        if (base == null || !utils.hasScriptVar(self, base + ".kind") || utils.getIntScriptVar(self, base + ".gen") != params.getInt("gen"))
        {
            return SCRIPT_CONTINUE; // cleared, replaced or dropped since
        }
        utils.removeScriptVar(self, base + ".pending");
        if (utils.getIntScriptVar(self, base + ".until") <= getCalendarTime())
        {
            dropInterest(self, key);
            return SCRIPT_CONTINUE;
        }
        if (!gm_bridge_lib.leased() || !gm_bridge_lib.present(self, true))
        {
            return SCRIPT_CONTINUE; // nothing now; the interest waits for its next trigger
        }
        String kind = utils.getStringScriptVar(self, base + ".kind");
        String fields;
        try
        {
            fields = kind.equals("task") ? confirmTask(self, base) : kind.equals("group") ? confirmGroup(self, base) : confirmCollection(self, base);
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            System.err.println("gm.gm_bridge_player gmInterestCheck: " + t);
            return SCRIPT_CONTINUE;
        }
        if (fields == null)
        {
            return SCRIPT_CONTINUE; // not so: the interest stays armed
        }
        String run = utils.getStringScriptVar(self, base + ".run");
        if (!gm_bridge_lib.writeEvent("interest", ",\"player\":" + gm_bridge_lib.json(getPlayerName(self)) + ",\"oid\":" + gm_bridge_lib.json(gm_bridge_lib.oidString(self))
                + ",\"key\":" + gm_bridge_lib.json(key) + ",\"run\":" + gm_bridge_lib.json(run) + ",\"kind\":" + gm_bridge_lib.json(kind) + fields))
        {
            queueInterestCheck(self, key, INTEREST_STALE); // not written: kept, and checked again
            return SCRIPT_CONTINUE;
        }
        dropInterest(self, key); // consumed only once its event is written
        return SCRIPT_CONTINUE;
    }

    /**
     * The step completed (the engine triggers only after it marked it so). What the quest did after it:
     * task_complete (the quest goes on), quest_complete, or quest_cleared (gone: a quest the step clears).
     * An active quest whose step is no longer complete is not confirmed.
     */
    private static String confirmTask(obj_id self, String base) throws InterruptedException
    {
        int questId = utils.getIntScriptVar(self, base + ".quest");
        int task = utils.getIntScriptVar(self, base + ".task");
        String state;
        if (questIsQuestActive(questId, self))
        {
            state = questIsTaskComplete(questId, task, self) ? "task_complete" : null;
        }
        else
        {
            state = questIsQuestComplete(questId, self) ? "quest_complete" : "quest_cleared";
        }
        return state == null ? null : ",\"quest\":" + gm_bridge_lib.json(shortQuest(questGetQuestName(questId))) + ",\"task\":" + task + ",\"state\":" + gm_bridge_lib.json(state);
    }

    /** In a group now, with another member present (and the one named, when one is): who is present. */
    private static String confirmGroup(obj_id self, String base) throws InterruptedException
    {
        obj_id group = getGroupObject(self);
        if (!isIdValid(group))
        {
            return null; // left before it was confirmed
        }
        String with = utils.getStringScriptVar(self, base + ".with");
        boolean found = with == null || with.isEmpty();
        obj_id[] members = getGroupMemberIds(group);
        StringBuilder names = new StringBuilder();
        StringBuilder oids = new StringBuilder();
        int present = 0;
        for (obj_id m : members == null ? new obj_id[0] : members)
        {
            if (!gm_bridge_lib.present(m, false) || m.equals(self))
            {
                continue; // only another player, connected and in the world
            }
            float d = getDistance(self, m);
            if (d < 0.0f || d > GROUP_NEAR || present >= 8)
            {
                continue;
            }
            String first = firstName(m);
            found = found || first.equals(with);
            names.append(present == 0 ? "" : ",").append(gm_bridge_lib.json(first));
            oids.append(present == 0 ? "" : ",").append(gm_bridge_lib.json(gm_bridge_lib.oidString(m)));
            ++present;
        }
        if (present == 0 || !found)
        {
            return null;
        }
        return ",\"group\":" + gm_bridge_lib.json(gm_bridge_lib.oidString(group)) + ",\"leader\":" + gm_bridge_lib.json(gm_bridge_lib.oidString(getGroupLeaderId(group)))
                + ",\"with\":[" + names + "],\"with_oids\":[" + oids + "],\"members\":" + (members == null ? 0 : members.length);
    }

    /** The slot is at the value or above now. */
    private static String confirmCollection(obj_id self, String base) throws InterruptedException
    {
        String slot = utils.getStringScriptVar(self, base + ".slot");
        int value = utils.getIntScriptVar(self, base + ".value");
        long current = getCollectionSlotValue(self, slot);
        if (current < value)
        {
            return null;
        }
        String[] info = getCollectionSlotInfo(slot);
        String collection = info != null && info.length > COLLECTION_INFO_INDEX_COLLECTION ? info[COLLECTION_INFO_INDEX_COLLECTION] : "";
        return ",\"slot\":" + gm_bridge_lib.json(slot) + ",\"collection\":" + gm_bridge_lib.json(collection) + ",\"value\":" + value + ",\"current\":" + current;
    }

    /** Bridge 10: whether each of these params is absent or a whole number; else the refusal "<key>: a whole number". */
    private static boolean wholeNumbers(dictionary p, String[] detail, String... keys)
    {
        for (String key : keys)
        {
            if (!gm_bridge_lib.wholeOrAbsent(p, key))
            {
                detail[0] = key + ": a whole number";
                return false;
            }
        }
        return true;
    }

    /** effect at the player (bridge 10): an immediate effect of the game's storyteller table, for the players near them. */
    private static boolean doEffect(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        String name = gm_bridge_lib.str(p, "name");
        String[] file = new String[1];
        String why = gm_bridge_lib.effectFile(name, file);
        if (why != null)
        {
            detail[0] = why;
            return false;
        }
        if (!wholeNumbers(p, detail, "range"))
        {
            return false;
        }
        int range = gm_bridge_lib.num(p, "range", gm_bridge_lib.EFFECT_RANGE, gm_bridge_lib.EFFECT_RANGE_MIN, gm_bridge_lib.EFFECT_RANGE_MAX);
        location at = getWorldLocation(self);
        int players = gm_bridge_lib.playEffect(file[0], getLocation(self), range);
        detail[0] = "played " + name + " (" + file[0] + ") at " + (int)at.x + " " + (int)at.z + " on " + getCurrentSceneName() + " for " + players + " player(s) within " + range + " m";
        return true;
    }

    /** The roots of the objvars the bridge's scripts write on objects. */
    private static final String[] HANDBACK_OBJVARS = { "gm_chronicle", "gm_prop", "gm_world", "gm_world_keeper", "gm_actor", "gm_lease", "gm_payout" };
    /** At most this many objects of the inventory and the datapad are looked at in one read. */
    public static final int HANDBACK_MAX = 1000;
    /** At most this many characters of items in one answer; the rest is the next page (from), or "+<n> more". */
    public static final int HANDBACK_CHARS = 2000;
    /** A clean job's step spends no more than this many units (an object looked at, a container listed). */
    public static final int HANDBACK_STEP = 50;
    /** All the clean jobs of one game server process together spend no more than this many units a second (takeBudget). */
    public static final int HANDBACK_RATE = 400;
    /** Seconds between two steps of a clean job: a delay the game defers (a zero-delay message to self runs inline). */
    public static final float HANDBACK_DELAY = 1.0f;
    /** The system property that holds this second's spent units: "<second> <units>". */
    public static final String HANDBACK_RATE_PROPERTY = "gm.bridge.handback.rate";
    /** This script, as attached: the observer goes last, once the character is clean. */
    public static final String OBSERVER = "gm.gm_bridge_player";
    /**
     * Script variables on a character (memory only) for a clean: the live job; the containers still to list and the
     * listing in hand; the last few jobs whose one answer is written; and the handback mode a clean of the game server
     * queued it in (set by gm.gm_bridge, taken when its message comes or at the logout).
     */
    public static final String HANDBACK_JOB = "gm_handback.job";
    public static final String HANDBACK_TODO = "gm_handback.todo";
    public static final String HANDBACK_ITEMS = "gm_handback.items";
    public static final String HANDBACK_ENDED = "gm_handback.ended";
    public static final String HANDBACK_QUEUED = "gm_handback.queued";

    /** The bridge's scripts on an object (gm_bridge_lib.BRIDGE_SCRIPTS and no other), "+"-separated, or "none". */
    private static String bridgeScripts(obj_id o) throws InterruptedException
    {
        List<String> ours = new ArrayList<>();
        for (String s : gm_bridge_lib.BRIDGE_SCRIPTS)
        {
            if (hasScript(o, s))
            {
                ours.add(s);
            }
        }
        return ours.isEmpty() ? "none" : String.join("+", ours);
    }

    /** The bridge's objvar roots on an object, "+"-separated, or "none". */
    private static String bridgeObjVars(obj_id o) throws InterruptedException
    {
        List<String> ours = new ArrayList<>();
        for (String root : HANDBACK_OBJVARS)
        {
            if (hasObjVar(o, root))
            {
                ours.add(root);
            }
        }
        return ours.isEmpty() ? "none" : String.join("+", ours);
    }

    /** "<oid>(scripts=<...> objvars=<...>)" for an object that carries something of the bridge's, else null. */
    private static String handbackEntry(obj_id o) throws InterruptedException
    {
        if (!isIdValid(o) || !exists(o))
        {
            return null;
        }
        String scripts = bridgeScripts(o);
        String objvars = bridgeObjVars(o);
        return scripts.equals("none") && objvars.equals("none") ? null : gm_bridge_lib.oidString(o) + "(scripts=" + scripts + " objvars=" + objvars + ")";
    }

    /** Detach the bridge's scripts from an object (not the observer: it goes last) and remove the bridge's objvar roots. */
    private static void scrub(obj_id o) throws InterruptedException
    {
        for (String s : gm_bridge_lib.BRIDGE_SCRIPTS)
        {
            if (!s.equals(OBSERVER) && hasScript(o, s))
            {
                detachScript(o, s);
            }
        }
        for (String root : HANDBACK_OBJVARS)
        {
            if (hasObjVar(o, root))
            {
                removeObjVar(o, root);
            }
        }
    }

    /** Every object of the character's inventory and datapad, looked into to the bottom, the inventory's first. */
    private static obj_id[] carried(obj_id self) throws InterruptedException
    {
        List<obj_id> all = new ArrayList<>();
        for (obj_id container : new obj_id[] { utils.getInventoryContainer(self), utils.getPlayerDatapad(self) })
        {
            obj_id[] inside = isIdValid(container) ? utils.getContents(container, true) : null;
            all.addAll(java.util.Arrays.asList(inside == null ? new obj_id[0] : inside));
        }
        return all.toArray(new obj_id[0]);
    }

    /**
     * One page of "handback" (read, bridge 10): what the bridge left on this character that the game saves with it and
     * that would outlive the bridge's removal. The bridge's scripts on the character, the objvar "invulnerable" (act
     * invulnerable; the game's own GM command sets the same), and every object of the inventory and the datapad
     * (looked into to the bottom) carrying a script or an objvar root of the bridge: a Chronicle holocron and its
     * watcher, for one. from is the first object looked at, in the order inventory then datapad; a page looks at most
     * at HANDBACK_MAX objects and lists at most HANDBACK_CHARS characters of items:
     * "handback <Name>: scripts=<...> objvars=<invulnerable|none> items=<...|none> from=<from> looked=<n> more=<0|1>";
     * with more=1 the next page is from=<from + n>. Read only.
     */
    private static String handbackPage(obj_id self, int from) throws InterruptedException
    {
        obj_id[] all = carried(self);
        StringBuilder items = new StringBuilder();
        int looked = 0;
        for (int i = from; i < all.length && looked < HANDBACK_MAX; ++i)
        {
            String entry = handbackEntry(all[i]);
            if (entry != null && items.length() + entry.length() + 1 > HANDBACK_CHARS)
            {
                break; // it is the first of the next page
            }
            ++looked;
            if (entry != null)
            {
                items.append(items.length() == 0 ? "" : ",").append(entry);
            }
        }
        return "handback " + getPlayerName(self) + ": scripts=" + bridgeScripts(self) + " objvars=" + (hasObjVar(self, "invulnerable") ? "invulnerable" : "none")
                + " items=" + (items.length() == 0 ? "none" : items.toString()) + " from=" + from + " looked=" + looked + " more=" + (from + looked < all.length ? "1" : "0");
    }

    /**
     * handback with a player (bridge 10): action read (or none), with from (a page, default 0), answers handbackPage
     * at once; action clean starts a clean job for this character (startClean), refused with from, and its result is
     * written when the job ends (detail[0] stays null: gmBridgeDo writes nothing then).
     */
    private static boolean doHandback(obj_id self, dictionary p, String[] detail, String id) throws InterruptedException
    {
        String action = gm_bridge_lib.str(p, "action");
        if (!action.isEmpty() && !action.equals("read") && !action.equals("clean"))
        {
            detail[0] = "action: read or clean (resume has no player)";
            return false;
        }
        if (action.equals("clean"))
        {
            if (gm_bridge_lib.evalOnStack())
            {
                detail[0] = "handback: only the game's console starts a clean (not an eval)";
                return false;
            }
            if (!gm_bridge_lib.str(p, "from").isEmpty())
            {
                detail[0] = "from: not with action=clean (a clean starts at the first object and keeps its own place)";
                return false;
            }
            startClean(self, "request", id, "", 0.0f);
            detail[0] = null;
            return true;
        }
        if (!wholeNumbers(p, detail, "from"))
        {
            return false;
        }
        detail[0] = handbackPage(self, gm_bridge_lib.num(p, "from", 0, 0, 1000000));
        return true;
    }

    /**
     * Start a clean job for this character (bridge 10, swg-gamemaster#566): "handback action=clean" with a player
     * (how=request), handback mode's job for each character of the game server (how=planet, gmHandbackClean), and the
     * job queued when a character's login or arrival is on a game server in handback mode (how=login: the game runs
     * OnLogin at every scene's ready, a login or an arrival from another game server). The job is kept on the character
     * (HANDBACK_JOB: "<how>|<id>|<mode>|<process>|<n>"). A live job it replaces ends here, in its one answer:
     * "stopped: moved to another game server" when it began on another game server process, else "stopped: a newer
     * clean of this character took over". mode: the handback mode's id the job belongs to, or "" for a request. The
     * work is done by gmHandbackStep, at least HANDBACK_DELAY seconds later, never in the handler that starts it.
     */
    private static void startClean(obj_id self, String how, String id, String mode, float delay) throws InterruptedException
    {
        String old = utils.getStringScriptVar(self, HANDBACK_JOB);
        if (old != null && !old.isEmpty())
        {
            String[] was = jobParts(old);
            endJob(self, old, was[0], was[1], false, "handback " + getPlayerName(self) + " stopped: "
                    + (was[3].equals(gm_bridge_lib.processToken()) ? "a newer clean of this character took over; the newer one answers" : "moved to another game server"));
        }
        String job = how + "|" + id + "|" + mode + "|" + gm_bridge_lib.processToken() + "|" + System.nanoTime();
        utils.setScriptVar(self, HANDBACK_JOB, job);
        utils.removeScriptVar(self, HANDBACK_TODO);
        utils.removeScriptVar(self, HANDBACK_ITEMS);
        dictionary d = new dictionary();
        d.put("job", job);
        d.put("phase", "clean");
        d.put("at", 0);
        d.put("cleaned", 0);
        d.put("looked", 0);
        d.put("checked", 0);
        d.put("left", "");
        d.put("more", 0);
        messageTo(self, "gmHandbackStep", d, Math.max(delay, HANDBACK_DELAY), false);
    }

    /** Whether a clean job exists for this character: no window of "ask" or countdown bar opens then (bridge 10). */
    private static boolean cleaning(obj_id self) throws InterruptedException
    {
        String job = utils.getStringScriptVar(self, HANDBACK_JOB);
        return job != null && !job.isEmpty();
    }

    /** The refusal of a new window or bar while cleaning. */
    private static final String CLEANING = "a handback clean of this character is running; no window opens until it ends";
    private static final String NO_WINDOW_LEASE = "this game server holds no live lease; no window opens";

    /** A job's parts: { how, id, mode, process }. */
    private static String[] jobParts(String job)
    {
        String[] p = (job == null ? "" : job).split("\\|", -1);
        return new String[] { p.length > 0 ? p[0] : "", p.length > 1 ? p[1] : "-", p.length > 2 ? p[2] : "", p.length > 3 ? p[3] : "" };
    }

    /** Whether this job's one answer was written here already (HANDBACK_ENDED keeps the last few). */
    private static boolean ended(obj_id self, String job) throws InterruptedException
    {
        String done = utils.getStringScriptVar(self, HANDBACK_ENDED);
        if (done == null || done.isEmpty())
        {
            return false;
        }
        for (String one : done.split(","))
        {
            if (one.equals(job))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * The one end of a job: its answer written (finishClean), the job remembered as ended, and its script variables
     * gone when it is the live one. Every way a job ends comes here, once.
     */
    private static void endJob(obj_id self, String job, String how, String id, boolean ok, String detail) throws InterruptedException
    {
        if (job.equals(utils.getStringScriptVar(self, HANDBACK_JOB)))
        {
            utils.removeScriptVar(self, HANDBACK_JOB);
            utils.removeScriptVar(self, HANDBACK_TODO);
            utils.removeScriptVar(self, HANDBACK_ITEMS);
        }
        String done = utils.getStringScriptVar(self, HANDBACK_ENDED);
        List<String> kept = new ArrayList<>();
        for (String one : done == null || done.isEmpty() ? new String[0] : done.split(","))
        {
            kept.add(one);
        }
        kept.add(job);
        while (kept.size() > 4)
        {
            kept.remove(0);
        }
        utils.setScriptVar(self, HANDBACK_ENDED, String.join(",", kept));
        finishClean(self, how, id, ok, detail);
    }

    /**
     * Take up to want units of this game server's clean budget for the current second (bridge 10): at most HANDBACK_RATE
     * units a second for all the clean jobs of this game server process together, a unit being one object looked at or
     * one container listed. Kept as a system property of the Java VM, like the lease. Returns what was taken (0: none
     * left this second; the step looks again HANDBACK_DELAY later).
     */
    private static int takeBudget(int want)
    {
        synchronized (System.getProperties())
        {
            long second = System.currentTimeMillis() / 1000L;
            long at = -1L;
            int used = 0;
            try
            {
                String[] v = System.getProperty(HANDBACK_RATE_PROPERTY, "-1 0").split(" ");
                at = Long.parseLong(v[0]);
                used = Integer.parseInt(v[1]);
            }
            catch (Throwable t)
            {
                at = -1L;
            }
            if (at != second)
            {
                used = 0;
            }
            int got = Math.max(0, Math.min(want, HANDBACK_RATE - used));
            System.setProperty(HANDBACK_RATE_PROPERTY, second + " " + (used + got));
            return got;
        }
    }

    /**
     * One step of a clean job, at most HANDBACK_STEP units of this game server's budget (takeBudget), the next step
     * HANDBACK_DELAY seconds later (a delay the game defers: a zero-delay message to self would run inside this one).
     * The job walks the inventory and the datapad from the top, one container's listing at a time (HANDBACK_TODO: the
     * containers still to list; HANDBACK_ITEMS: the listing being looked at), never listing the whole tree at once. In
     * the phase "clean" it scrubs each object that carries something of the bridge's; after the last it cleans the
     * character itself (the bridge's scripts other than the observer, its objvar roots, its script variables:
     * interests, a Chronicle draft, a survey's type, the NewsNet stamps heard). The phase "verify" walks again from the
     * top, so an object moved or added between steps is seen, and reads the character once more. Only when that finds
     * nothing is the observer detached, and only when the game says it went is the job reported clean; otherwise it
     * reports what is left and the observer stays. The windows of "ask" and the countdown bar are closed in the clean
     * phase and again right before the detach; no new one opens while the job exists (cleaning), and a page that cannot
     * be closed then fails the job, so no page outlives its handler and its end.
     *
     * Every job ends in exactly one answer (endJob), a result for a request and a "handback" event otherwise:
     * "handback <Name> cleaned: items=<objects cleaned> looked=<n> checked=<n> kept=<invulnerable|none>
     * left=<none|<oid>(scripts=<...> objvars=<...>),...> observer=<detached|stays>" (ok only with left=none and
     * observer=detached), "handback <Name> stopped: <why>" (moved to another game server, taken over, handback mode
     * resumed or replaced, logged out), or "handback <Name> failed: <why>" (a step's error, caught: the observer stays,
     * so the next login here in handback mode cleans the character). The objvar invulnerable is kept (the game's own GM
     * command sets it too) and named in kept. Not from an eval's code (gm_bridge_lib.evalOnStack).
     */
    public int gmHandbackStep(obj_id self, dictionary params) throws InterruptedException
    {
        String job = params == null ? null : params.getString("job");
        if (job == null || job.isEmpty() || gm_bridge_lib.evalOnStack() || ended(self, job))
        {
            return SCRIPT_CONTINUE; // not a job, an eval's call, or its one answer is written already
        }
        String[] parts = jobParts(job);
        String how = parts[0];
        String id = parts[1];
        String mode = parts[2];
        String name = getPlayerName(self);
        boolean here = parts[3].equals(gm_bridge_lib.processToken());
        if (!job.equals(utils.getStringScriptVar(self, HANDBACK_JOB)) || !here)
        {
            // not the live job here: it began on another game server process (the character moved), or a newer one took over
            endJob(self, job, how, id, false, "handback " + name + " stopped: " + (here ? "a newer clean of this character took over; the newer one answers" : "moved to another game server"));
            return SCRIPT_CONTINUE;
        }
        try
        {
            String liveMode = gm_bridge_lib.handbackModeId();
            if (!mode.isEmpty() && !mode.equals(liveMode))
            {
                endJob(self, job, how, id, false, "handback " + name + " stopped: " + (liveMode.isEmpty() ? "handback mode was resumed on this game server" : "a newer handback clean of this game server began")
                        + ", after " + params.getInt("cleaned") + " objects cleaned; the observer stays");
                return SCRIPT_CONTINUE;
            }
            if (!gm_bridge_lib.present(self, true))
            {
                endJob(self, job, how, id, false, "handback " + name + " stopped: the player is no longer connected and in the world here, after "
                        + params.getInt("cleaned") + " objects cleaned; the observer stays");
                return SCRIPT_CONTINUE;
            }
            int budget = takeBudget(HANDBACK_STEP);
            if (budget <= 0)
            {
                messageTo(self, "gmHandbackStep", params, HANDBACK_DELAY, false); // this game server's budget for the second is spent
                return SCRIPT_CONTINUE;
            }
            boolean clean = "clean".equals(params.getString("phase"));
            if (!walk(self, params, clean, budget))
            {
                messageTo(self, "gmHandbackStep", params, HANDBACK_DELAY, false);
                return SCRIPT_CONTINUE;
            }
            if (clean)
            {
                scrub(self);
                closeWindows(self);
                utils.removeScriptVarTree(self, INTEREST);
                utils.removeScriptVarTree(self, CHRONICLE);
                utils.removeScriptVar(self, SURVEY_VAR);
                utils.removeScriptVar(self, gm_news.VAR_HEARD);
                params.put("phase", "verify");
                params.put("at", 0);
                messageTo(self, "gmHandbackStep", params, HANDBACK_DELAY, false);
                return SCRIPT_CONTINUE;
            }
            // the verify's last step: the character itself, then the observer only if nothing is left
            List<String> mine = new ArrayList<>();
            for (String s : gm_bridge_lib.BRIDGE_SCRIPTS)
            {
                if (!s.equals(OBSERVER) && hasScript(self, s))
                {
                    mine.add(s);
                }
            }
            String scripts = String.join("+", mine);
            String objvars = bridgeObjVars(self);
            if (!scripts.isEmpty() || !objvars.equals("none"))
            {
                noteLeft(params, gm_bridge_lib.oidString(self) + "(scripts=" + (scripts.isEmpty() ? "none" : scripts) + " objvars=" + objvars + ")");
            }
            String left = params.getString("left");
            boolean nothingLeft = left == null || left.isEmpty();
            String detailHead = "handback " + name + " cleaned: items=" + params.getInt("cleaned") + " looked=" + params.getInt("looked") + " checked=" + params.getInt("checked")
                    + " kept=" + (hasObjVar(self, "invulnerable") ? "invulnerable" : "none") + " left=" + (nothingLeft ? "none" : left + (params.getInt("more") > 0 ? " (+" + params.getInt("more") + " more)" : ""));
            boolean detached = false;
            if (nothingLeft)
            {
                // the windows once more, right before the observer goes: none may outlive its handler and its end
                String open = closeWindows(self);
                if (!open.isEmpty())
                {
                    endJob(self, job, how, id, false, "handback " + name + " failed: a window could not be closed (page=" + open + "), after "
                            + params.getInt("cleaned") + " objects cleaned; the observer stays");
                    return SCRIPT_CONTINUE;
                }
                detached = detachScript(self, OBSERVER) && !hasScript(self, OBSERVER);
            }
            endJob(self, job, how, id, nothingLeft && detached, detailHead + " observer=" + (detached ? "detached" : "stays"));
            return SCRIPT_CONTINUE;
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            String why = String.valueOf(t).replace('\n', ' ').replace('\r', ' ');
            System.err.println("gm.gm_bridge_player: handback step of " + name + " failed: " + why);
            endJob(self, job, how, id, false, "handback " + name + " failed: " + (why.length() > 200 ? why.substring(0, 200) : why) + ", after "
                    + params.getInt("cleaned") + " objects cleaned; the observer stays");
            return SCRIPT_CONTINUE;
        }
    }

    /**
     * One step's walk of the inventory and the datapad, spending at most budget units (an object looked at, a container
     * listed). The containers still to list (HANDBACK_TODO, the inventory and the datapad at first) and the listing being
     * looked at (HANDBACK_ITEMS, from params "at") stay on the character between steps; an object that is a container is
     * added to the list when it is looked at, so each listing is one container's own objects. True when the walk is
     * over: nothing left to list or look at (the script variables are gone then, ready for the next phase).
     */
    private static boolean walk(obj_id self, dictionary params, boolean clean, int budget) throws InterruptedException
    {
        List<obj_id> todo = new ArrayList<>();
        obj_id[] kept = utils.hasScriptVar(self, HANDBACK_TODO) ? utils.getObjIdArrayScriptVar(self, HANDBACK_TODO) : null;
        obj_id[] items = utils.hasScriptVar(self, HANDBACK_ITEMS) ? utils.getObjIdArrayScriptVar(self, HANDBACK_ITEMS) : null;
        int at = params.getInt("at");
        if (kept == null && items == null && at == 0)
        {
            // the walk's start: the inventory, then the datapad
            for (obj_id top : new obj_id[] { utils.getInventoryContainer(self), utils.getPlayerDatapad(self) })
            {
                if (isIdValid(top))
                {
                    todo.add(top);
                }
            }
        }
        else if (kept != null)
        {
            todo.addAll(java.util.Arrays.asList(kept));
        }
        int looked = 0;
        while (budget > 0)
        {
            if (items == null || at >= items.length)
            {
                if (todo.isEmpty())
                {
                    items = null;
                    break;
                }
                obj_id container = todo.remove(0);
                --budget;
                List<obj_id> listing = new ArrayList<>();
                obj_id[] inside = isIdValid(container) && exists(container) ? getContents(container) : null;
                for (obj_id o : inside == null ? new obj_id[0] : inside)
                {
                    if (isIdValid(o))
                    {
                        listing.add(o);
                    }
                }
                items = listing.toArray(new obj_id[0]);
                at = 0;
                continue;
            }
            obj_id o = items[at++];
            --budget;
            ++looked;
            if (!isIdValid(o) || !exists(o))
            {
                continue;
            }
            String entry = handbackEntry(o);
            if (entry != null)
            {
                if (clean)
                {
                    scrub(o);
                    params.put("cleaned", params.getInt("cleaned") + 1);
                }
                else
                {
                    noteLeft(params, entry);
                }
            }
            if (getContainerType(o) != 0)
            {
                todo.add(o);
            }
        }
        params.put(clean ? "looked" : "checked", params.getInt(clean ? "looked" : "checked") + looked);
        boolean done = todo.isEmpty() && (items == null || at >= items.length);
        if (done)
        {
            utils.removeScriptVar(self, HANDBACK_TODO);
            utils.removeScriptVar(self, HANDBACK_ITEMS);
            params.put("at", 0);
            return true;
        }
        if (todo.isEmpty())
        {
            utils.removeScriptVar(self, HANDBACK_TODO); // only the listing in hand is left: it is not the walk's start
        }
        else
        {
            utils.setScriptVar(self, HANDBACK_TODO, todo.toArray(new obj_id[0]));
        }
        if (items == null || items.length == 0)
        {
            utils.removeScriptVar(self, HANDBACK_ITEMS);
        }
        else
        {
            utils.setScriptVar(self, HANDBACK_ITEMS, items);
        }
        params.put("at", at);
        return false;
    }

    /** Add what the verify found still there to the job's left (at most HANDBACK_CHARS characters, the rest counted in more). */
    private static void noteLeft(dictionary params, String entry)
    {
        String left = params.getString("left");
        left = left == null ? "" : left;
        if (left.length() + entry.length() + 1 > HANDBACK_CHARS)
        {
            params.put("more", params.getInt("more") + 1);
            return;
        }
        params.put("left", left.isEmpty() ? entry : left + "," + entry);
    }

    /**
     * A job's answer: a request's result, or for a job of handback mode (how=planet or login) a "handback" event,
     * written whatever the lease (it records a removal, not an observation):
     * {"type":"handback","id":"<id of the clean that set the mode>","player":..,"oid":..,"how":"planet|login","ok":<bool>,"detail":..}.
     */
    private static void finishClean(obj_id self, String how, String id, boolean ok, String detail) throws InterruptedException
    {
        if ("request".equals(how))
        {
            gm_bridge_lib.writeResult(id, ok, getPlayerName(self), detail, null);
            return;
        }
        gm_bridge_lib.writeEvent("handback", ",\"id\":" + gm_bridge_lib.json(id) + ",\"player\":" + gm_bridge_lib.json(getPlayerName(self))
                + ",\"oid\":" + gm_bridge_lib.json(gm_bridge_lib.oidString(self)) + ",\"how\":" + gm_bridge_lib.json(how) + ",\"ok\":" + ok + ",\"detail\":" + gm_bridge_lib.json(detail));
    }

    /**
     * handback action=clean without a player (gm.gm_bridge: one message for each character it queued, stamped with the
     * mode's id and the game server process that queued it, at least a second later). Every one ends in one answer: the
     * job it starts answers, or here "stopped: moved to another game server" (the character's authority is on another
     * game server process now), "stopped: handback mode was resumed ..." / "a newer handback clean ...", or "stopped:
     * the player is no longer connected and in the world here". One the logout already answered (OnLogout, while the
     * character was still queued) does nothing. Not from an eval's code.
     */
    public int gmHandbackClean(obj_id self, dictionary params) throws InterruptedException
    {
        String mode = params == null ? null : params.getString("mode");
        if (mode == null || mode.isEmpty() || gm_bridge_lib.evalOnStack())
        {
            return SCRIPT_CONTINUE;
        }
        String id = params.getString("id");
        id = id == null || id.isEmpty() ? "-" : id;
        String name = getPlayerName(self);
        String proc = params.getString("proc");
        if (proc == null || !proc.equals(gm_bridge_lib.processToken()))
        {
            utils.removeScriptVar(self, HANDBACK_QUEUED);
            finishClean(self, "planet", id, false, "handback " + name + " stopped: moved to another game server before the clean began; the observer stays");
            return SCRIPT_CONTINUE;
        }
        String queued = utils.getStringScriptVar(self, HANDBACK_QUEUED);
        if (queued == null || queued.isEmpty())
        {
            return SCRIPT_CONTINUE; // answered at the logout
        }
        if (!mode.equals(queued))
        {
            finishClean(self, "planet", id, false, "handback " + name + " stopped: a newer handback clean of this game server began before the clean began; the observer stays");
            return SCRIPT_CONTINUE; // the newer clean's own message comes for it
        }
        utils.removeScriptVar(self, HANDBACK_QUEUED);
        String liveMode = gm_bridge_lib.handbackModeId();
        if (!mode.equals(liveMode))
        {
            finishClean(self, "planet", id, false, "handback " + name + " stopped: " + (liveMode.isEmpty() ? "handback mode was resumed on this game server" : "a newer handback clean of this game server began")
                    + " before the clean began; the observer stays");
            return SCRIPT_CONTINUE;
        }
        if (!gm_bridge_lib.present(self, true))
        {
            finishClean(self, "planet", id, false, "handback " + name + " stopped: the player is no longer connected and in the world here; the observer stays");
            return SCRIPT_CONTINUE;
        }
        startClean(self, "planet", id, mode, 0.0f);
        return SCRIPT_CONTINUE;
    }

    /**
     * At a login or an arrival in handback mode (bridge 10): base_player.OnLogin has attached the observer again. The
     * clean is queued as a message to self a second later, so it runs once the login and the attachment have finished,
     * never inside OnAttach or OnLogin themselves. Its answer carries the id of the clean that set the mode.
     */
    private static void queueLoginClean(obj_id self) throws InterruptedException
    {
        String mode = gm_bridge_lib.handbackModeId();
        startClean(self, "login", gm_bridge_lib.handbackRequestId(mode), mode, 1.0f);
    }

    /**
     * At a logout (bridge 10): a clean job that runs ends now, in its one answer, and so does a clean of handback mode
     * still queued for the character (gm.gm_bridge set HANDBACK_QUEUED when it queued it). The observer stays: the next
     * login on a game server in handback mode cleans the character.
     */
    private static void endCleanAtLogout(obj_id self) throws InterruptedException
    {
        String name = getPlayerName(self);
        String job = utils.getStringScriptVar(self, HANDBACK_JOB);
        if (job != null && !job.isEmpty())
        {
            String[] parts = jobParts(job);
            endJob(self, job, parts[0], parts[1], false, "handback " + name + " stopped: the player logged out; the observer stays, and a login on a game server in handback mode cleans them");
        }
        String queued = utils.getStringScriptVar(self, HANDBACK_QUEUED);
        if (queued != null && !queued.isEmpty())
        {
            utils.removeScriptVar(self, HANDBACK_QUEUED);
            finishClean(self, "planet", gm_bridge_lib.handbackRequestId(queued), false, "handback " + name + " stopped: the player logged out before the clean began; the observer stays, and a login on a game server in handback mode cleans them");
        }
    }

    public int gmBridgeDo(obj_id self, dictionary p) throws InterruptedException
    {
        String id = p.getString("id");
        String verb = gm_bridge_lib.str(p, "verb");
        String[] detail = new String[1];
        List<String> objects = new ArrayList<>();
        boolean hasObjects = verb.equals("grant") || verb.equals("spawn") || verb.equals("scene") || verb.equals("chronicle") || verb.equals("prop") || verb.equals("waypoint");
        if (!gm_bridge_lib.present(self, true))
        {
            // bridge 10: the player is checked again as the verb runs, not only when the console handed it over
            String why = "player offline: not connected and in the world when the verb ran; nothing done";
            // a loot roll's refusals share one prefix, so the service knows nothing was rolled
            gm_bridge_lib.writeResult(id, false, getPlayerName(self), (verb.equals("grant") && gm_bridge_lib.str(p, "kind").equals("loot") ? LOOT_REFUSED : "") + why, hasObjects ? objects : null);
            return SCRIPT_CONTINUE;
        }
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
                case "prop":
                    ok = doProp(self, p, detail, objects);
                    break;
                case "narrate":
                    ok = gm_bridge_lib.str(p, "how").equals("timer") ? doTimer(self, p, detail) : doNarrate(self, p, detail);
                    break;
                case "timer_close":
                    ok = doTimerClose(self, p, detail);
                    break;
                case "situation":
                    ok = doSituation(self, p, detail);
                    break;
                case "ask":
                    ok = doAsk(self, p, detail);
                    break;
                case "waypoint":
                    ok = doWaypoint(self, p, detail, objects);
                    break;
                case "chronicle":
                    ok = doChronicle(self, p, detail, objects);
                    if (ok && detail[0] == null)
                    {
                        return SCRIPT_CONTINUE; // start: gmBridgeChronicleActivate writes the result
                    }
                    break;
                case "eval":
                    ok = gm_bridge_lib.runEval(gm_bridge_lib.str(p, "class"), self, p, detail);
                    break;
                case "interest":
                    ok = doInterest(self, p, detail);
                    break;
                case "effect":
                    ok = doEffect(self, p, detail);
                    break;
                case "handback":
                    ok = doHandback(self, p, detail, id);
                    if (ok && detail[0] == null)
                    {
                        return SCRIPT_CONTINUE; // action=clean: the job writes the result when it ends
                    }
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
            case "loot":
                return doLootGrant(self, p, detail, objects);
            default:
                detail[0] = "unknown kind " + kind;
                return false;
        }
    }

    /**
     * Bridge 10 (hello lootGrant=1): the loot tables a direct roll may use, as table or table:column. The
     * service reviews the same list (swg-gamemaster drivers/swg-source/loot.ts) and sends in allow what
     * each can roll.
     */
    public static final String[] LOOT_TABLES = {
        "creature/krayt_dragon_high",
        "creature/krayt_dragon_low",
        "creature/peko_peko_albatross_high",
        "creature/ris_armor_components:gurk_king",
        "creature/ris_armor_components:woolamander"
    };
    public static final int LOOT_COUNT_MAX = 50;
    public static final int LOOT_LEVEL_MAX = 90;
    /** How many loot item tables deep one roll may be followed (library.loot follows a row naming another table). */
    public static final int LOOT_DEPTH_MAX = 8;
    /** Where library.loot opens its tables. */
    public static final String LOOT_ROOT = "datatables/loot/";
    /** Every refusal of a loot grant made before anything was rolled starts so: nothing was given. */
    public static final String LOOT_REFUSED = "loot grant refused: ";
    /** The most characters an object id takes in a result (a positive long). */
    private static final int OID_CHARS = 19;
    /**
     * The most characters the units of one pair take: ":" and five digits. A static item's charges are at
     * most 500 (static_item only sets a count up to 500) and a component's count is its row's drop range.
     */
    private static final int UNITS_CHARS = 6;
    /**
     * Seconds after the roll that its result is settled (gmBridgeLootSettle). The game's object.autostack
     * stacks a new object one second after it is attached (msgStackItem); when the stack it joined lacked
     * that script it attaches it there, which stacks again one second later. Three seconds cover both.
     */
    public static final int LOOT_SETTLE = 3;

    /**
     * A direct roll of the game's own loot code into the player's inventory. Before anything is rolled:
     * name must be one of LOOT_TABLES, count 1 to 50, level 1 to 90, allow a comma-separated list of
     * outcome names; the table must exist, add no required items, and every outcome it can reach
     * (following nested item tables as the game does) must be in allow; the answer must fit in one
     * result, and the inventory must have room for count objects by the game's own test (below). A
     * refusal answers "loot grant refused: <why>" and fails.
     *
     * Then count rolls, each made as library.loot.makeLootInContainer makes one: a random row of the
     * table's column, a random row of the item table it names (following a nested loot_items row as
     * createLootItem does), and the game's own loot.createLootItem for that outcome (or
     * static_item.makeDynamicObject for a dynamic_ row, the call createLootItem makes for it). The bridge
     * takes those picks itself (rand, as the game does) instead of calling makeLootInContainer, because
     * makeLootInContainer answers only whether it made anything and its objects cannot be told from
     * anything else in the inventory: the creators return the object they made, so the bridge knows
     * exactly this roll's objects and never reports or destroys any other.
     *
     * The answer is written LOOT_SETTLE seconds later, after the game's own stacking has run, by
     * gmBridgeLootSettle: "rolled loot <name> L<level> x<made> of <count>:" and " <oid>=<outcome>:<units>"
     * for each object made, in the order made, where oid is the object that holds it then.
     */
    private boolean doLootGrant(obj_id self, dictionary p, String[] detail, List<String> objects) throws InterruptedException
    {
        String name = gm_bridge_lib.str(p, "name");
        if (!java.util.Arrays.asList(LOOT_TABLES).contains(name))
        {
            detail[0] = LOOT_REFUSED + "name: one of the reviewed loot tables (" + String.join(", ", LOOT_TABLES) + ")";
            return false;
        }
        String countText = gm_bridge_lib.str(p, "count");
        int count = countText.matches("[0-9]{1,3}") ? Integer.parseInt(countText) : 0;
        if (count < 1 || count > LOOT_COUNT_MAX)
        {
            detail[0] = LOOT_REFUSED + "count: a whole number from 1 to " + LOOT_COUNT_MAX;
            return false;
        }
        String levelText = gm_bridge_lib.str(p, "level");
        int level = levelText.matches("[0-9]{1,3}") ? Integer.parseInt(levelText) : 0;
        if (level < 1 || level > LOOT_LEVEL_MAX)
        {
            detail[0] = LOOT_REFUSED + "level: a whole number from 1 to " + LOOT_LEVEL_MAX;
            return false;
        }
        java.util.Set<String> allow = new java.util.HashSet<>();
        for (String part : gm_bridge_lib.str(p, "allow").split(","))
        {
            String one = part.trim();
            if (one.isEmpty())
            {
                continue;
            }
            if (!one.matches("[A-Za-z0-9_./-]{1,200}"))
            {
                detail[0] = LOOT_REFUSED + "allow: outcome names (static items, object templates, resource), separated by commas";
                return false;
            }
            allow.add(one);
        }
        if (allow.isEmpty())
        {
            detail[0] = LOOT_REFUSED + "allow: the outcomes the service checked, separated by commas";
            return false;
        }
        String[] parts = name.split(":");
        String table = LOOT_ROOT + "loot_types/" + parts[0] + ".iff";
        String column = parts.length > 1 ? parts[1] : "strItems";
        if (!dataTableOpen(table) || !dataTableHasColumn(table, column))
        {
            detail[0] = LOOT_REFUSED + "the game has no loot table " + name;
            return false;
        }
        if (dataTableHasColumn(table, "strRequiredItems"))
        {
            String[] required = dataTableGetStringColumnNoDefaults(table, "strRequiredItems");
            if (required != null && required.length > 0)
            {
                detail[0] = LOOT_REFUSED + name + " gives required items besides the roll";
                return false;
            }
        }
        String[] refs = dataTableGetStringColumnNoDefaults(table, column);
        if (refs == null || refs.length == 0)
        {
            detail[0] = LOOT_REFUSED + name + " has no rows to roll";
            return false;
        }
        java.util.Set<String> reach = new java.util.TreeSet<>();
        for (String ref : refs)
        {
            String why = lootOutcomes(ref, new ArrayList<>(), reach);
            if (why != null)
            {
                detail[0] = LOOT_REFUSED + why;
                return false;
            }
        }
        int longest = 0;
        for (String outcome : reach)
        {
            if (!allow.contains(outcome))
            {
                detail[0] = LOOT_REFUSED + name + " can roll " + outcome + ", which allow does not hold";
                return false;
            }
            longest = Math.max(longest, outcome.length());
        }
        String head = "rolled loot " + name + " L" + level + " x";
        // the answer lists every object; it must not be cut (gm_bridge_lib.DETAIL_MAX)
        // each pair is " <oid>=<outcome>:<units>"
        int fits = (gm_bridge_lib.DETAIL_MAX - head.length() - " of 50:".length() - 2) / (OID_CHARS + 2 + longest + UNITS_CHARS);
        if (count > fits)
        {
            detail[0] = LOOT_REFUSED + "count: at most " + fits + " rolls of " + name + " fit in one answer";
            return false;
        }
        obj_id inv = utils.getInventoryContainer(self);
        if (!isIdValid(inv))
        {
            detail[0] = LOOT_REFUSED + "no inventory";
            return false;
        }
        // The game's create call into a container (ServerWorld::createNewObject, then VolumeContainer::mayAdd)
        // takes an object while the container's current volume plus the object's volume stays within its total
        // (VolumeContainer::checkVolume). A container's current volume already holds what its bags hold
        // (VolumeContainer::childVolumeChanged carries it up), and getVolumeFree is that total less that current
        // volume: room inside a bag is never counted. Every outcome of the reviewed tables has volume 1 (their
        // object templates), so count objects need count of it. A larger object is checked as it is made (below).
        int free = getVolumeFree(inv);
        if (free < count)
        {
            detail[0] = LOOT_REFUSED + "the inventory has room for " + Math.max(0, free) + " of " + count + " item(s)";
            return false;
        }
        // what the inventory holds before the roll, with its units (a count of 0 is one), so that a stack this
        // roll's objects join can be told by its rise
        obj_id[] had = getContents(inv);
        had = had == null ? new obj_id[0] : had;
        long[] hadIds = new long[had.length];
        int[] hadUnits = new int[had.length];
        for (int i = 0; i < had.length; ++i)
        {
            hadIds[i] = isIdValid(had[i]) ? had[i].getValue() : 0L;
            hadUnits[i] = isIdValid(had[i]) ? lootUnits(had[i]) : 0;
        }
        String grant = gm_bridge_lib.str(p, "id");
        List<obj_id> madeIds = new ArrayList<>();
        List<String> madeOutcomes = new ArrayList<>();
        List<Integer> madeUnits = new ArrayList<>();
        try
        {
            for (int i = 0; i < count; ++i)
            {
                if (getVolumeFree(inv) < 1)
                {
                    LIVE_LOG("gm_bridge", "loot grant " + grant + ": the inventory is full after " + madeIds.size() + " object(s); " + (count - i) + " roll(s) not made");
                    break;
                }
                String outcome = lootPick(refs[rand(0, refs.length - 1)]);
                if (outcome == null || !allow.contains(outcome) || outcome.startsWith("resource"))
                {
                    continue; // the game's "resource" row makes nothing (createLootItem); the rest was refused above
                }
                obj_id o = outcome.startsWith("dynamic_") ? static_item.makeDynamicObject(outcome, inv, level) : loot.createLootItem(inv, outcome, level);
                if (!isIdValid(o) || !exists(o))
                {
                    continue; // the game made nothing: a template the inventory could not take
                }
                if (getVolumeFree(inv) < 0)
                {
                    // static items are made overloaded (static_item.createNewItemFunction, createObjectOverloaded):
                    // never past the room, so this one, just made by this roll, goes again
                    destroyObject(o);
                    LIVE_LOG("gm_bridge", "loot grant " + grant + ": destroyed " + gm_bridge_lib.oidString(o) + "=" + outcome + ", past the inventory's room; " + (count - i - 1) + " roll(s) not made");
                    break;
                }
                madeIds.add(o);
                madeOutcomes.add(outcome);
                madeUnits.add(lootUnits(o));
            }
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            // what was made before stays made and is answered
            System.err.println("gm.gm_bridge_player: loot grant " + grant + " failed part way: " + t);
        }
        long[] ids = new long[madeIds.size()];
        int[] units = new int[madeIds.size()];
        for (int i = 0; i < ids.length; ++i)
        {
            ids[i] = madeIds.get(i).getValue();
            units[i] = madeUnits.get(i);
        }
        dictionary d = new dictionary();
        d.put("id", grant);
        d.put("head", head);
        d.put("count", count);
        d.put("inv", inv);
        d.put("hadIds", hadIds);
        d.put("hadUnits", hadUnits);
        d.put("madeIds", ids);
        d.put("madeOutcomes", madeOutcomes.toArray(new String[0]));
        d.put("madeUnits", units);
        // persisted: should the character leave the game server first, the game keeps the message and it
        // runs when the character is next loaded, so a result always comes
        if (!messageTo(self, "gmBridgeLootSettle", d, LOOT_SETTLE, true))
        {
            detail[0] = settleLoot(d, objects); // not deferred: the objects as made, before any stacking
            return true;
        }
        return true; // detail stays null: gmBridgeLootSettle writes the result
    }

    /** The units an object holds: its count, a count of 0 being one (as library.loot.stackItem counts). */
    private static int lootUnits(obj_id o) throws InterruptedException
    {
        return Math.max(1, getCount(o));
    }

    /** What a stack is of, as the game's stacking tells it (library.loot.findItemToStack): its static item, else its template. */
    private static String lootKey(obj_id o) throws InterruptedException
    {
        String item = getStaticItemName(o);
        return item == null || item.isEmpty() ? getTemplateName(o) : item;
    }

    /**
     * The outcome a row of a loot type table rolls, picked as makeLootInContainer and createLootItem pick
     * it: a random row of the item table (column strItemType unless the row names one), and for a row
     * "loot_items/<table>:<column>" a random row of that table, and so on. Null when a table has no rows.
     */
    private static String lootPick(String ref) throws InterruptedException
    {
        for (int depth = 0; depth < LOOT_DEPTH_MAX; ++depth)
        {
            String[] parts = ref.split(":");
            String table = LOOT_ROOT + "loot_items/" + parts[0] + ".iff";
            String column = parts.length > 1 ? parts[1] : "strItemType";
            String[] rows = dataTableOpen(table) && dataTableHasColumn(table, column) ? dataTableGetStringColumnNoDefaults(table, column) : null;
            if (rows == null || rows.length == 0)
            {
                return null;
            }
            String row = rows[rand(0, rows.length - 1)];
            if (row.contains(".iff") || !row.startsWith("loot_items/"))
            {
                return row;
            }
            ref = row.substring("loot_items/".length());
        }
        return null;
    }

    /** The result of a loot grant, once the game's stacking has run (LOOT_SETTLE). */
    public int gmBridgeLootSettle(obj_id self, dictionary params) throws InterruptedException
    {
        List<String> objects = new ArrayList<>();
        String detail;
        try
        {
            detail = settleLoot(params, objects);
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            // the objects were made: answer them as made rather than nothing
            System.err.println("gm.gm_bridge_player: loot grant " + params.getString("id") + " settle failed: " + t);
            objects.clear();
            long[] ids = params.getLongArray("madeIds");
            String[] outcomes = params.getStringArray("madeOutcomes");
            int[] units = params.getIntArray("madeUnits");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; ids != null && i < ids.length; ++i)
            {
                objects.add(Long.toString(ids[i]));
                sb.append(' ').append(ids[i]).append('=').append(outcomes[i]).append(':').append(units[i]);
            }
            detail = params.getString("head") + objects.size() + " of " + params.getInt("count") + ":" + sb;
        }
        gm_bridge_lib.writeResult(params.getString("id"), true, getPlayerName(self), detail, objects);
        return SCRIPT_CONTINUE;
    }

    /**
     * Where each object a roll made is now. One still there holds its own units. One the game's stacking
     * destroyed (library.loot.stackItem adds its count to a like stack, then destroys it) is held by the
     * like object of the inventory (same static item, else same template) whose units rose since the roll
     * by at least its own; failing that, by the one that rose most; and when none rose (the player moved,
     * used or dropped it first), the answer says 0. Only objects of this roll are answered; the rise of an
     * object counts from its units before the roll, or for an object this roll made from its units when made.
     */
    private static String settleLoot(dictionary d, List<String> objects) throws InterruptedException
    {
        long[] hadIds = d.getLongArray("hadIds");
        int[] hadUnits = d.getIntArray("hadUnits");
        long[] ids = d.getLongArray("madeIds");
        String[] outcomes = d.getStringArray("madeOutcomes");
        int[] units = d.getIntArray("madeUnits");
        ids = ids == null ? new long[0] : ids;
        java.util.Map<Long, Integer> from = new java.util.HashMap<>();
        for (int i = 0; hadIds != null && i < hadIds.length; ++i)
        {
            from.put(hadIds[i], hadUnits[i]);
        }
        for (int i = 0; i < ids.length; ++i)
        {
            from.put(ids[i], units[i]);
        }
        java.util.Map<Long, Integer> rise = new java.util.LinkedHashMap<>();
        java.util.Map<Long, String> keyOf = new java.util.HashMap<>();
        obj_id inv = d.getObjId("inv");
        obj_id[] now = isIdValid(inv) && exists(inv) ? getContents(inv) : null;
        for (obj_id o : now == null ? new obj_id[0] : now)
        {
            // an object that came from elsewhere since the roll has no rise of this roll's
            if (isIdValid(o) && from.containsKey(o.getValue()) && lootUnits(o) > from.get(o.getValue()))
            {
                rise.put(o.getValue(), lootUnits(o) - from.get(o.getValue()));
                keyOf.put(o.getValue(), lootKey(o));
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ids.length; ++i)
        {
            obj_id made = getObjIdWithNull(ids[i]);
            long holder = 0L;
            if (isIdValid(made) && exists(made))
            {
                holder = ids[i];
            }
            else
            {
                long most = 0L;
                for (java.util.Map.Entry<Long, Integer> e : rise.entrySet())
                {
                    if (e.getValue() <= 0 || !outcomes[i].equals(keyOf.get(e.getKey())))
                    {
                        continue;
                    }
                    if (e.getValue() >= units[i])
                    {
                        holder = e.getKey();
                        break;
                    }
                    if (most == 0L || e.getValue() > rise.get(most))
                    {
                        most = e.getKey();
                    }
                }
                holder = holder != 0L ? holder : most;
                if (holder != 0L)
                {
                    rise.put(holder, Math.max(0, rise.get(holder) - units[i]));
                }
            }
            objects.add(Long.toString(holder));
            sb.append(' ').append(holder).append('=').append(outcomes[i]).append(':').append(units[i]);
        }
        return d.getString("head") + ids.length + " of " + d.getInt("count") + ":" + sb;
    }

    /**
     * Add to reach every outcome a row of a loot type table can roll, as library.loot.createLootItem
     * follows it: ref is an item table under loot_items/, with an optional column (default strItemType);
     * a row "loot_items/<table>:<column>" is another such table. Null, or why the bridge will not roll it.
     */
    private static String lootOutcomes(String ref, List<String> seen, java.util.Set<String> reach) throws InterruptedException
    {
        if (!ref.matches("[a-z0-9_]+(/[a-z0-9_]+)*(:[a-z0-9_]+)?") || seen.contains(ref) || seen.size() >= LOOT_DEPTH_MAX)
        {
            return "the loot item table " + ref + " is not one the bridge follows (a bad name, a loop, or more than " + LOOT_DEPTH_MAX + " deep)";
        }
        String[] parts = ref.split(":");
        String table = LOOT_ROOT + "loot_items/" + parts[0] + ".iff";
        String column = parts.length > 1 ? parts[1] : "strItemType";
        String[] rows = dataTableOpen(table) && dataTableHasColumn(table, column) ? dataTableGetStringColumnNoDefaults(table, column) : null;
        if (rows == null || rows.length == 0)
        {
            return "the loot item table " + ref + " has no rows the game can roll";
        }
        seen.add(ref);
        for (String row : rows)
        {
            if (row.contains(".iff") || !row.startsWith("loot_items/"))
            {
                reach.add(row); // createLootItem takes a row naming a template first

                continue;
            }
            // createLootItem follows a nested table only with its column
            if (row.split(":").length != 2)
            {
                return "the loot item table " + ref + " names " + row + " without one column";
            }
            String why = lootOutcomes(row.substring("loot_items/".length()), seen, reach);
            if (why != null)
            {
                return why;
            }
        }
        seen.remove(seen.size() - 1);
        return null;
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
        location world = getWorldLocation(self);
        String[] skills = getSkillListingForPlayer(self);
        int[] active = questGetAllActiveQuestIds(self);
        int[] completed = questGetAllCompletedQuestIds(self);
        int adminLevel = adminLevel(self);
        detail[0] = "level=" + getLevel(self) + " profession=" + getSkillTemplate(self) + " faction=" + factions.getFaction(self)
                + " scene=" + getCurrentSceneName() + " x=" + (int)world.x + " y=" + (int)world.y + " z=" + (int)world.z + " indoors=" + isIdValid(here.cell)
                + " cash=" + getCashBalance(self) + " bank=" + getBankBalance(self)
                + " skills=" + (skills == null ? 0 : skills.length)
                + " quests_active=" + (active == null ? 0 : active.length) + " quests_completed=" + (completed == null ? 0 : completed.length)
                + " god=" + isGod(self) + " admin=" + (adminLevel >= 0) + (adminLevel >= 0 ? " adminLevel=" + adminLevel : "");
        return true;
    }

    /**
     * The AdminLevel of the account's row in the server's admin table, or -1 when it has none. Not
     * base_class.isInAdminTable: that answers true for everyone while adminGodToAll is on.
     */
    private static int adminLevel(obj_id self) throws InterruptedException
    {
        String table = getConfigSetting("ConnectionServer", "adminAccountDataTable");
        String account = getPlayerAccountUsername(self);
        if (table == null || !table.startsWith("datatables/") || account == null || account.isEmpty())
        {
            return -1;
        }
        String[] admins = dataTableGetStringColumn(table, "AdminAccounts");
        for (int row = 0; admins != null && row < admins.length; ++row)
        {
            if (account.equalsIgnoreCase(admins[row]))
            {
                return dataTableGetInt(table, row, "AdminLevel");
            }
        }
        return -1;
    }

    /** Ground quests, as the QA quest tool does them: list, status, grant, complete (an active quest), clear; and signal, as the game's own sender does it. */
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
            {
                // The steps of this quest that wait for a signal, read as the game's own handler reads them.
                StringBuilder waits = new StringBuilder();
                String own = questGetQuestName(questId);
                for (String[] w : signalWaits(self))
                {
                    if (w[0].equals(own))
                    {
                        waits.append(" | waits task=").append(w[1]).append(" signals=").append(signalCounts(self, w));
                    }
                }
                detail[0] = state + waits;
                return true;
            }
            case "signal":
            {
                // Wake a step that waits for a signal, as the game's own sender does (groundquests.sendSignal).
                // The game's handler wakes EVERY waiting step that listens for the name, in every quest of the
                // player, so the signal is sent only when exactly one step listens: the one in this quest.
                String signal = gm_bridge_lib.str(p, "signal");
                if (!signal.matches("[A-Za-z0-9_-]{1,64}"))
                {
                    detail[0] = "signal: a signal name of letters, digits, _ and - (1 to 64)";
                    return false;
                }
                if (!active)
                {
                    detail[0] = state + " (only an active quest can get a signal)";
                    return false;
                }
                String own = questGetQuestName(questId);
                String[] target = null;
                List<String> others = new ArrayList<>();
                StringBuilder waitsFor = new StringBuilder();
                for (String[] w : signalWaits(self))
                {
                    if (w[0].equals(own))
                    {
                        waitsFor.append(waitsFor.length() == 0 ? "" : ",").append(w[2]);
                    }
                    if (!listensFor(w[2], signal))
                    {
                        continue;
                    }
                    if (target == null && w[0].equals(own))
                    {
                        target = w;
                    }
                    else
                    {
                        others.add(shortQuest(w[0]) + " task " + w[1]);
                    }
                }
                if (target == null)
                {
                    detail[0] = "quest " + name + " does not wait for signal " + signal + (waitsFor.length() == 0 ? " (no step of it waits for a signal now)" : " (it waits for: " + waitsFor + ")");
                    return false;
                }
                if (!others.isEmpty())
                {
                    detail[0] = "not sent: signal " + signal + " would also wake " + String.join(", ", others) + " (the game wakes every step that waits for it)";
                    return false;
                }
                String before = signalCounts(self, target);
                // sendSignal is a messageTo with no delay to the player, who is self: base_class.messageTo calls the
                // game's questSignal handler right here. It counts one signal; the step ends when that count
                // reaches the number the step needs, and with a number above 1 only the count goes up.
                groundquests.sendSignal(self, signal);
                detail[0] = "sent signal " + signal + " to quest " + name + " task " + target[1] + " (before: " + before + "); one signal counted: read status";
                return true;
            }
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

    /**
     * The steps that wait for a signal, from the objvars the game's wait_for_signal script keeps on the player
     * (quest.wait_for_signal.<quest>.<task>, set when a step starts and removed when it ends): exactly the
     * list its questSignal handler walks. Each is { quest, task, SIGNAL_NAME (comma list), NUM_REQUIRED (at least 1) }.
     */
    private static List<String[]> signalWaits(obj_id self) throws InterruptedException
    {
        List<String[]> waits = new ArrayList<>();
        String root = groundquests.getTaskTypeObjVar(self, "wait_for_signal");
        obj_var_list quests = root == null ? null : getObjVarList(self, root);
        for (int i = 0; quests != null && i < quests.getNumItems(); ++i)
        {
            String quest = quests.getObjVar(i).getName();
            int questId = questGetQuestId(quest);
            obj_var_list tasks = getObjVarList(self, root + "." + quest);
            for (int j = 0; questId != 0 && tasks != null && j < tasks.getNumItems(); ++j)
            {
                String task = tasks.getObjVar(j).getName();
                int taskId = utils.stringToInt(task);
                if (taskId < 0 || taskId > 15)
                {
                    continue;
                }
                String names = groundquests.getTaskStringDataEntry(questId, taskId, "SIGNAL_NAME");
                int needed = groundquests.getTaskIntDataEntry(questId, taskId, "NUM_REQUIRED"); // -1 with no column: one signal
                waits.add(new String[] { quest, task, names == null ? "" : names, Integer.toString(Math.max(1, needed)) });
            }
        }
        return waits;
    }

    /** Whether a step's SIGNAL_NAME list holds the name, matched as the game's handler matches it (split on commas, exact). */
    private static boolean listensFor(String names, String signal) throws InterruptedException
    {
        if (names == null || names.isEmpty())
        {
            return false;
        }
        for (String one : split(names, ','))
        {
            if (one.equals(signal))
            {
                return true;
            }
        }
        return false;
    }

    /** Each signal name of a waiting step with the signals counted so far: name(got/needed). */
    private static String signalCounts(obj_id self, String[] w) throws InterruptedException
    {
        StringBuilder out = new StringBuilder();
        String base = groundquests.getTaskTypeObjVar("wait_for_signal") + "." + w[0] + "." + w[1] + ".";
        for (String one : w[2].isEmpty() ? new String[0] : split(w[2], ','))
        {
            out.append(out.length() == 0 ? "" : ",").append(one).append('(').append(getIntObjVar(self, base + one + ".count")).append('/').append(w[3]).append(')');
        }
        return out.length() == 0 ? "(no signal name in the table)" : out.toString();
    }

    private static String shortQuest(String quest)
    {
        return quest.startsWith("quest/") ? quest.substring(6) : quest;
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
        if (!wholeNumbers(p, detail, "count", "radius", "level"))
        {
            return false;
        }
        int count = gm_bridge_lib.num(p, "count", 1, 1, 20);
        int radius = gm_bridge_lib.num(p, "radius", 15, 0, 100);
        int level = gm_bridge_lib.num(p, "level", -1, 1, 90);
        String payoutWhy = gm_bridge_lib.payoutRefusal(p);
        if (payoutWhy != null)
        {
            detail[0] = payoutWhy;
            return false;
        }
        boolean noLoot = gm_bridge_lib.noLoot(p);
        boolean noXp = gm_bridge_lib.noXp(p);
        if (!gm_bridge_lib.leased())
        {
            detail[0] = gm_bridge_lib.NOT_LEASED + "; nothing placed";
            return false;
        }
        location here = getLocation(self);
        boolean indoors = isIdValid(here.cell);
        StringBuilder stock = new StringBuilder();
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
            String why = gm_bridge_lib.leasePlaced(mob, null);
            if (why != null)
            {
                destroyObject(mob);
                detail[0] = "spawned " + mobile + " x" + objects.size() + " of " + count + ": " + why + payoutTail(noLoot, noXp, stock);
                return !objects.isEmpty();
            }
            // bridge 10: the game's own marks, as soon as it is made: no loot unless loot=stock, no experience with xp=none
            gm_bridge_lib.payout(mob, noLoot, noXp);
            if (!noLoot)
            {
                stock.append(stock.length() == 0 ? "" : ",").append(gm_bridge_lib.stockLoot(mob));
            }
            objects.add(gm_bridge_lib.oidString(mob));
        }
        detail[0] = "spawned " + mobile + " x" + objects.size() + (objects.size() < count ? " of " + count + " (unknown mobile or create failed)" : "")
                + (level > 0 ? " level " + level : "") + (indoors ? " (indoors, no scatter)" : "") + payoutTail(noLoot, noXp, stock);
        return !objects.isEmpty();
    }

    /** The end of a spawn or scene answer (bridge 10): ";" and gm_bridge_lib.payoutWords, with loot=stock " stock=" and each creature's stockLoot. */
    private static String payoutTail(boolean noLoot, boolean noXp, StringBuilder stock)
    {
        return ";" + gm_bridge_lib.payoutWords(noLoot, noXp) + (noLoot ? "" : " stock=" + (stock.length() == 0 ? "none" : stock.toString()));
    }

    /** Place an object for this player to find: gm.gm_prop reports the find and completes the chronicle task it belongs to. */
    private boolean doProp(obj_id self, dictionary p, String[] detail, List<String> objects) throws InterruptedException
    {
        String template = gm_bridge_lib.str(p, "template");
        String name = gm_bridge_lib.str(p, "name");
        String text = gm_bridge_lib.str(p, "text");
        String chronicle = gm_bridge_lib.str(p, "chronicle");
        if (!template.matches("object/[a-z0-9_/]{1,150}\\.iff"))
        {
            detail[0] = "template: a server object template, object/....iff";
            return false;
        }
        if (name.isEmpty() || name.length() > 40 || text.length() > 300)
        {
            detail[0] = "name: 1 to 40 characters; text: up to 300";
            return false;
        }
        if (!chronicle.isEmpty() && !isIdValid(activeChronicle(self, chronicle)))
        {
            detail[0] = "chronicle: not one of this player's active chronicles (the chronicle verb's status lists them)";
            return false;
        }
        String scripts = gm_bridge_lib.str(p, "scripts");
        if (!scripts.isEmpty() && !scripts.equals("keep"))
        {
            detail[0] = "scripts: keep, or leave it out";
            return false;
        }
        // bridge 10: every number is checked before anything is created
        if (!wholeNumbers(p, detail, "x", "z", "minutes", "task"))
        {
            return false;
        }
        int minutes = gm_bridge_lib.num(p, "minutes", 60, 1, 720);
        int task = gm_bridge_lib.num(p, "task", 1, 1, pgc_quests.PGC_QUEST_MAX_NUM_TASKS);
        if (!gm_bridge_lib.leased())
        {
            detail[0] = gm_bridge_lib.NOT_LEASED + "; nothing placed";
            return false;
        }
        location at = getLocation(self);
        if (!gm_bridge_lib.str(p, "x").isEmpty() && !gm_bridge_lib.str(p, "z").isEmpty())
        {
            // a place on this planet's ground, anywhere on it
            float x = gm_bridge_lib.num(p, "x", 0, -8000, 8000);
            float z = gm_bridge_lib.num(p, "z", 0, -8000, 8000);
            at = new location(x, getHeightAtLocation(x, z), z, getCurrentSceneName());
        }
        else if (!isIdValid(at.cell))
        {
            at = utils.getRandomAwayLocation(at, 2.0f, 4.0f);
        }
        obj_id made = createObject(template, at);
        if (!isIdValid(made))
        {
            detail[0] = "the object could not be created (unknown template?)";
            return false;
        }
        // bridge 10: a template that works through scripts of its own (a bank's, a terminal's menu) only with scripts=keep
        String own = scripts.equals("keep") ? "none" : gm_bridge_lib.ownScripts(made);
        if (!own.equals("none"))
        {
            destroyObject(made);
            detail[0] = gm_bridge_lib.scriptedRefusal(template, own);
            return false;
        }
        setName(made, name);
        setObjVar(made, gm_prop.VAR + ".player", getPlayerName(self));
        setObjVar(made, gm_prop.VAR + ".text", text);
        setObjVar(made, gm_prop.VAR + ".minutes", minutes);
        if (!chronicle.isEmpty())
        {
            setObjVar(made, gm_prop.VAR + ".chronicle", chronicle);
            setObjVar(made, gm_prop.VAR + ".task", task);
        }
        // it goes with the lease it was placed under; one the game saves, or one not set up, is destroyed again
        String why = gm_bridge_lib.leasePlaced(made, null);
        if (why == null && attachScript(made, "gm.gm_prop") != SCRIPT_CONTINUE)
        {
            why = "gm.gm_prop could not be attached";
        }
        if (why != null)
        {
            destroyObject(made);
            detail[0] = why + "; nothing placed";
            return false;
        }
        objects.add(gm_bridge_lib.oidString(made));
        location world = getWorldLocation(made);
        detail[0] = "placed \"" + name + "\" at " + (int)world.x + " " + (int)world.z + " on " + world.area + " for " + getPlayerName(self)
                + (chronicle.isEmpty() ? "" : "; using it completes task " + getIntObjVar(made, gm_prop.VAR + ".task") + " of chronicle " + chronicle);
        return true;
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
        if (!wholeNumbers(p, detail, "count", "radius", "level", "minutes"))
        {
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
        String payoutWhy = gm_bridge_lib.payoutRefusal(p);
        if (payoutWhy != null)
        {
            detail[0] = payoutWhy;
            return false;
        }
        boolean noLoot = gm_bridge_lib.noLoot(p);
        boolean noXp = gm_bridge_lib.noXp(p);
        if (!gm_bridge_lib.leased())
        {
            detail[0] = gm_bridge_lib.NOT_LEASED + "; nothing placed";
            return false;
        }
        location here = getLocation(self);
        boolean indoors = isIdValid(here.cell);
        StringBuilder stock = new StringBuilder();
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
            String why = gm_bridge_lib.leasePlaced(mob, null);
            if (why != null)
            {
                destroyObject(mob);
                detail[0] = "scene " + scene + ": " + mobile + " x" + objects.size() + " of " + count + ": " + why + payoutTail(noLoot, noXp, stock);
                return !objects.isEmpty();
            }
            // bridge 10: the game's own marks, as soon as it is made: no loot unless loot=stock, no experience with xp=none
            gm_bridge_lib.payout(mob, noLoot, noXp);
            if (!noLoot)
            {
                stock.append(stock.length() == 0 ? "" : ",").append(gm_bridge_lib.stockLoot(mob));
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
                + ", level " + level + (toughness.isEmpty() ? "" : " " + toughness) + (hold ? ", holding (cannot be attacked until told to attack)" : "") + ", gone in " + minutes + " min"
                + payoutTail(noLoot, noXp, stock);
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

    private static String percent(int imperial)
    {
        return "Imperial " + imperial + "% / Rebel " + (100 - imperial) + "%" + (imperial > 52 ? " (Imperial hold)" : imperial < 48 ? " (Rebel hold)" : " (contested)");
    }

    /** A display name: a packed string id is localized; an NPC without one falls back to its creature name. */
    private static String shownName(obj_id o) throws InterruptedException
    {
        String name = getName(o);
        if (name != null && name.matches("@?[a-z0-9_/]+:[a-z0-9_]+"))
        {
            // a string id, with or without its @: the localized text, else its key in plain words
            String key = name.substring(name.indexOf(':') + 1);
            string_id sid = new string_id(name.substring(name.startsWith("@") ? 1 : 0, name.indexOf(':')), key);
            String text = localize(sid);
            name = text == null || text.isEmpty() ? key.replace('_', ' ') : text;
        }
        if (name == null || name.isEmpty())
        {
            name = isPlayer(o) ? getPlayerName(o) : getCreatureName(o);
        }
        return name == null ? "?" : name;
    }

    private static String factionOf(obj_id who) throws InterruptedException
    {
        String faction = factions.getFaction(who);
        if (faction == null || faction.isEmpty())
        {
            return factions.isOnLeave(who) ? "on leave" : "neutral";
        }
        return faction + (isPlayer(who) ? (factions.isDeclared(who) ? " (special forces)" : factions.isCovert(who) ? " (combatant)" : "") : "");
    }

    /**
     * Read-only: where the player is, how the war stands there, who the character is, and who and what
     * is near. Each part is gathered on its own, so one that fails is reported and the rest still arrive.
     */
    private static boolean doSituation(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        int range = gm_bridge_lib.num(p, "range", 64, 16, 128);
        StringBuilder sb = new StringBuilder();
        String scene = getCurrentSceneName();
        location world = getWorldLocation(self);

        // where
        try
        {
            sb.append("WHERE\n");
            sb.append("planet: ").append(scene).append(isSpaceScene() ? " (space)" : "").append("\n");
            sb.append("position: ").append((int)world.x).append(" ").append((int)world.z).append(utils.isNightTime() ? ", night" : ", day").append("\n");
            region[] cities = getRegionsWithMunicipalAtPoint(world, regions.MUNI_TRUE);
            String city = cities == null || cities.length == 0 || cities[0] == null ? null : cities[0].getName();
            if (city != null && city.startsWith("@"))
            {
                string_id sid = utils.unpackString(city);
                String text = sid == null ? null : localize(sid);
                city = text == null || text.isEmpty() ? (sid == null ? city : sid.getAsciiId()) : text;
            }
            map_location near = planetary_map.findClosestLocation(world, "city", "");
            if (city != null)
            {
                sb.append("city: ").append(city).append("\n");
            }
            else if (near != null)
            {
                location there = new location((float)near.getX(), 0.0f, (float)near.getY(), scene);
                String name = near.getLocationName();
                if (name != null && name.startsWith("@"))
                {
                    string_id sid = utils.unpackString(name);
                    String text = sid == null ? null : localize(sid);
                    name = text == null || text.isEmpty() ? name : text;
                }
                sb.append("city: none (wilderness); nearest is ").append(name).append(", ").append((int)getDistance(new location(world.x, 0.0f, world.z, scene), there)).append(" m away\n");
            }
            else
            {
                sb.append("city: none\n");
            }
            int cityId = getCityAtLocation(world, 0);
            if (cityId > 0 && cityExists(cityId))
            {
                int f = cityGetFaction(cityId);
                sb.append("player city: ").append(cityGetName(cityId)).append(f == -615855020 ? " (Imperial aligned)" : f == 370444368 ? " (Rebel aligned)" : " (unaligned)").append("\n");
            }
            location local = getLocation(self);
            if (isIdValid(local.cell))
            {
                obj_id building = getTopMostContainer(self);
                String cell = getCellName(local.cell);
                sb.append("indoors: ").append(isIdValid(building) ? getTemplateName(building) : "a building").append(cell == null ? "" : ", room " + cell).append("\n");
            }
            else
            {
                sb.append("indoors: no\n");
            }
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            sb.append("(where: could not be read: ").append(t).append(")\n");
        }

        // the war
        try
        {
            sb.append("WAR\n");
            String gcwRegion = gcw.getGcwRegion(self);
            if (gcwRegion != null && !gcwRegion.isEmpty())
            {
                sb.append("this region (").append(gcwRegion).append("): ").append(percent(gcw.getImperialPercentileByRegion(self))).append("\n");
            }
            else
            {
                sb.append("this region: no Galactic Civil War scoring here\n");
            }
            sb.append("planet ").append(scene).append(": ").append(percent(getGcwGroupImperialScorePercentile(scene))).append("\n");
            sb.append("galaxy: ").append(percent(getGcwGroupImperialScorePercentile("galaxy"))).append("\n");
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            sb.append("(war: could not be read: ").append(t).append(")\n");
        }

        // the character
        try
        {
            sb.append("CHARACTER\n");
            String template = getSkillTemplate(self);
            String profession = template == null || template.isEmpty() ? "none" : skill.getProfessionName(template);
            sb.append("name: ").append(getPlayerName(self)).append("\n");
            sb.append("profession: ").append(profession == null || profession.isEmpty() ? template : profession).append(" (").append(template).append("), level ").append(getLevel(self)).append("\n");
            sb.append("species: ").append(utils.getPlayerSpeciesName(getSpecies(self))).append(getGender(self) == GENDER_FEMALE ? ", female" : ", male").append("\n");
            sb.append("faction: ").append(factionOf(self));
            int rank = pvpGetCurrentGcwRank(self);
            if (rank > 0)
            {
                sb.append(", war rank ").append(rank);
            }
            sb.append("\n");
            if (template != null && template.startsWith("force"))
            {
                sb.append("jedi: yes\n");
            }
            int guild = getGuildId(self);
            if (guild > 0)
            {
                sb.append("guild: ").append(guildGetName(guild)).append("\n");
            }
            obj_id group = getGroupObject(self);
            String[] members = isIdValid(group) ? getGroupMemberNames(group) : null;
            sb.append("group: ").append(members == null || members.length < 2 ? "alone" : String.join(", ", members)).append("\n");
            List<String> doing = new ArrayList<>();
            if (getState(self, STATE_COMBAT) == 1)
            {
                doing.add("in combat");
            }
            if (isIncapacitated(self) || isDead(self))
            {
                doing.add("down");
            }
            if (isIdValid(getMountId(self)))
            {
                doing.add("mounted");
            }
            if (getPerformanceType(self) != 0)
            {
                doing.add("performing");
            }
            if (isAwayFromKeyBoard(self))
            {
                doing.add("away from keyboard");
            }
            sb.append("now: ").append(doing.isEmpty() ? "idle" : String.join(", ", doing)).append("\n");
            obj_id target = getLookAtTarget(self);
            if (isIdValid(target) && exists(target))
            {
                sb.append("looking at: ").append(shownName(target)).append("\n");
            }
            obj_id weapon = getCurrentWeapon(self);
            if (isIdValid(weapon))
            {
                sb.append("weapon: ").append(getTemplateName(weapon)).append("\n");
            }
            int born = getPlayerBirthDate(self);
            sb.append("history: ").append(getPlayerPlayedTime(self) / 3600).append(" h played");
            if (born > 0)
            {
                sb.append(", character ").append(getCurrentBirthDate() - born).append(" days old");
            }
            int[] active = questGetAllActiveQuestIds(self);
            int[] done = questGetAllCompletedQuestIds(self);
            String[] badges = getCompletedCollectionSlotsInBook(self, "badge_book");
            sb.append(", ").append(active == null ? 0 : active.length).append(" quests active, ").append(done == null ? 0 : done.length).append(" completed, ")
                    .append(badges == null ? 0 : badges.length).append(" badges\n");
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            sb.append("(character: could not be read: ").append(t).append(")\n");
        }

        // who is near
        try
        {
            sb.append("NEARBY (within ").append(range).append(" m)\n");
            obj_id[] players = getPlayerCreaturesInRange(self, (float)range);
            int shown = 0;
            for (obj_id other : players == null ? new obj_id[0] : players)
            {
                if (!isIdValid(other) || other.equals(self) || !exists(other) || isGod(other) || stealth.hasInvisibleBuff(other))
                {
                    continue;
                }
                if (++shown > 12)
                {
                    continue;
                }
                String template = getSkillTemplate(other);
                String profession = template == null || template.isEmpty() ? "?" : skill.getProfessionName(template);
                sb.append("player: ").append(getPlayerName(other)).append(", ").append(profession == null || profession.isEmpty() ? template : profession).append(" ").append(getLevel(other))
                        .append(", ").append(factionOf(other)).append(", ").append((int)getDistance(self, other)).append(" m\n");
            }
            sb.append(shown == 0 ? "players: none\n" : shown > 12 ? "players: " + shown + " in all\n" : "");
            obj_id[] npcs = getNPCsInRange(self, (float)range);
            java.util.Map<String, int[]> kinds = new java.util.LinkedHashMap<>();
            int total = 0;
            for (obj_id npc : npcs == null ? new obj_id[0] : npcs)
            {
                if (!isIdValid(npc) || !exists(npc) || isPlayer(npc) || isDead(npc))
                {
                    continue;
                }
                ++total;
                boolean actor = hasScript(npc, "gm.gm_actor");
                String key = shownName(npc) + (actor ? " [your scene actor " + gm_bridge_lib.oidString(npc) + "]" : "");
                int[] k = kinds.get(key);
                if (k == null)
                {
                    // count, lowest level, highest level, hostile to the player, fighting, nearest distance
                    k = new int[] { 0, 999, 0, 0, 0, 9999 };
                    kinds.put(key, k);
                }
                int level = getLevel(npc);
                k[0]++;
                k[1] = Math.min(k[1], level);
                k[2] = Math.max(k[2], level);
                k[3] |= !isInvulnerable(npc) && (aiIsAggressive(npc) || pvpIsEnemy(self, npc)) ? 1 : 0;
                k[4] |= getState(npc, STATE_COMBAT) == 1 ? 1 : 0;
                k[5] = Math.min(k[5], (int)getDistance(self, npc));
            }
            // hostile kinds first, then the nearest
            List<java.util.Map.Entry<String, int[]>> ordered = new ArrayList<>(kinds.entrySet());
            ordered.sort((a, b) -> a.getValue()[3] != b.getValue()[3] ? b.getValue()[3] - a.getValue()[3] : a.getValue()[5] - b.getValue()[5]);
            int lines = 0;
            for (java.util.Map.Entry<String, int[]> e : ordered)
            {
                if (++lines > 14)
                {
                    break;
                }
                int[] k = e.getValue();
                sb.append("npc: ").append(k[0] > 1 ? k[0] + " x " : "").append(e.getKey()).append(", level ").append(k[1] == k[2] ? "" + k[1] : k[1] + "-" + k[2])
                        .append(k[3] == 1 ? ", hostile" : "").append(k[4] == 1 ? ", fighting" : "").append(", ").append(k[5]).append(" m\n");
            }
            sb.append(total == 0 ? "npcs: none\n" : kinds.size() > 14 ? "npcs: " + total + " in all, " + kinds.size() + " kinds; 14 shown\n" : "");
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            sb.append("(nearby: could not be read: ").append(t).append(")\n");
        }
        if (gm_bridge_lib.num(p, "full", 0, 0, 1) == 1)
        {
            profile(self, sb);
        }
        detail[0] = sb.toString().trim();
        return true;
    }

    private static String listOf(List<String> names, int max)
    {
        if (names.isEmpty())
        {
            return "none";
        }
        return names.size() <= max ? String.join(", ", names) : String.join(", ", names.subList(0, max)) + ", and " + (names.size() - max) + " more";
    }

    // the highest damage any weapon in the game's own item table has; a weapon far above it was made by a developer
    private static int weaponCeiling = -1;

    private static int weaponCeiling() throws InterruptedException
    {
        if (weaponCeiling < 0)
        {
            int[] max = dataTableGetIntColumn(static_item.WEAPON_STAT_BALANCE_TABLE, "max_damage");
            int top = 0;
            for (int m : max == null ? new int[0] : max)
            {
                top = Math.max(top, m);
            }
            weaponCeiling = top;
        }
        return weaponCeiling;
    }

    /**
     * The fuller picture of a character, for planning a story: careers, gear, what they own, where they
     * belong, their war record and badges. Read-only. No account name or id is written.
     */
    private static void profile(obj_id self, StringBuilder sb) throws InterruptedException
    {
        // a part that cannot be read says so, and the rest still shows
        StringBuilder out = sb;
        sb.append("CAREERS\n");
        try
        {
            String[] skills = getSkillListingForPlayer(self);
            List<String> expertise = new ArrayList<>();
            String pilot = null;
            int chronicler = 0;
            for (String s : skills == null ? new String[0] : skills)
            {
                if (s.startsWith("expertise_"))
                {
                    expertise.add(s.substring("expertise_".length()));
                }
                else if (s.startsWith("pilot_") && (pilot == null || s.endsWith("_master") || (!pilot.endsWith("_master") && s.compareTo(pilot) > 0)))
                {
                    pilot = s;
                }
                else if (s.startsWith("class_chronicles_"))
                {
                    ++chronicler;
                }
            }
            out.append("expertise: ").append(expertise.isEmpty() ? "none chosen" : expertise.size() + " boxes: " + listOf(expertise, 24)).append("\n");
            out.append("pilot: ").append(pilot == null ? "no" : pilot.substring("pilot_".length()).replace('_', ' ')).append("\n");
            out.append("beast master: ").append(beast_lib.isBeastMaster(self) ? "yes" : "no").append("\n");
            out.append("chronicler: ").append(chronicler == 0 ? "no" : chronicler + " skill boxes").append("\n");
        }
        catch (Throwable t)
        {
            if (t instanceof InterruptedException)
            {
                throw (InterruptedException)t;
            }
            out.append("(careers: could not be read: ").append(t).append(")\n");
        }

        sb.append("GEAR\n");
        try
        {
            obj_id weapon = getCurrentWeapon(self);
            if (!isIdValid(weapon) || getTemplateName(weapon).contains("unarmed"))
            {
                out.append("weapon: unarmed\n");
            }
            else
            {
                int min = getWeaponMinDamage(weapon);
                int max = getWeaponMaxDamage(weapon);
                out.append("weapon: ").append(shownName(weapon)).append(", damage ").append(min).append("-").append(max).append(", speed ").append(getWeaponAttackSpeed(weapon));
                int ceiling = weaponCeiling();
                if (ceiling > 0 && max > 2 * ceiling)
                {
                    out.append("  OUT OF SCALE: the strongest weapon in the game's own table does ").append(ceiling)
                            .append(". A developer's weapon: fights cannot be balanced against it");
                }
                out.append("\n");
            }
        }
        catch (Throwable t)
        {
            if (t instanceof InterruptedException)
            {
                throw (InterruptedException)t;
            }
            out.append("(weapon: could not be read: ").append(t).append(")\n");
        }
        try
        {
            obj_id[] worn = getAllWornItems(self, true);
            List<String> items = new ArrayList<>();
            for (obj_id item : worn == null ? new obj_id[0] : worn)
            {
                if (!isIdValid(item) || isGameObjectTypeOf(getGameObjectType(item), GOT_weapon))
                {
                    continue;
                }
                String worn_template = getTemplateName(item);
                if (worn_template == null || worn_template.contains("inventory") || worn_template.contains("/hair/") || worn_template.contains("datapad") || worn_template.contains("mission_bag") || worn_template.contains("/bank"))
                {
                    continue; // what every character carries: not gear
                }
                String name = shownName(item);
                dictionary row = static_item.isStaticItem(item) ? static_item.getMasterItemDictionary(item) : null;
                int level = row == null ? 0 : row.getInt("required_level");
                items.add(level > 1 ? name + " (level " + level + ")" : name);
            }
            out.append("worn: ").append(listOf(items, 20)).append("\n");
        }
        catch (Throwable t)
        {
            if (t instanceof InterruptedException)
            {
                throw (InterruptedException)t;
            }
            out.append("(worn: could not be read: ").append(t).append(")\n");
        }

        sb.append("OWNS\n");
        try
        {
            String[] label = { "vehicles and mounts", "pets", "familiars" };
            int[] type = { callable.CALLABLE_TYPE_RIDEABLE, callable.CALLABLE_TYPE_COMBAT_PET, callable.CALLABLE_TYPE_FAMILIAR };
            for (int i = 0; i < type.length; ++i)
            {
                obj_id[] devices = callable.getDatapadCallablesByType(self, type[i]);
                List<String> names = new ArrayList<>();
                for (obj_id d : devices == null ? new obj_id[0] : devices)
                {
                    names.add(shownName(d));
                }
                out.append(label[i]).append(": ").append(listOf(names, 10)).append("\n");
            }
            obj_id[] ships = space_transition.findShipControlDevicesForPlayer(self);
            List<String> shipNames = new ArrayList<>();
            for (obj_id d : ships == null ? new obj_id[0] : ships)
            {
                shipNames.add(shownName(d));
            }
            out.append("ships: ").append(listOf(shipNames, 10)).append("\n");
        }
        catch (Throwable t)
        {
            if (t instanceof InterruptedException)
            {
                throw (InterruptedException)t;
            }
            out.append("(datapad: could not be read: ").append(t).append(")\n");
        }

        sb.append("BELONGS\n");
        try
        {
            obj_id home = getHouseId(self);
            if (isIdValid(home) && exists(home))
            {
                location at = getWorldLocation(home);
                out.append("residence: ").append(shownName(home)).append(" on ").append(at.area).append(" at ").append((int)at.x).append(" ").append((int)at.z).append("\n");
            }
            else
            {
                out.append("residence: ").append(isIdValid(home) ? "declared (the building is not loaded now)" : "none declared").append("\n");
            }
            int city = getCitizenOfCityId(self);
            if (city > 0)
            {
                out.append("city: citizen of ").append(cityGetName(city)).append(self.equals(cityGetLeader(city)) ? " (its mayor)" : "").append("\n");
            }
            else
            {
                out.append("city: no citizenship\n");
            }
            int guild = getGuildId(self);
            if (guild > 0)
            {
                String title = guildGetMemberTitle(guild, self);
                out.append("guild: ").append(guildGetName(guild)).append(" <").append(guildGetAbbrev(guild)).append(">")
                        .append(self.equals(guildGetLeader(guild)) ? ", its leader" : "")
                        .append(title == null || title.isEmpty() ? "" : ", title \"" + title + "\"").append("\n");
            }
            else
            {
                out.append("guild: none\n");
            }
        }
        catch (Throwable t)
        {
            if (t instanceof InterruptedException)
            {
                throw (InterruptedException)t;
            }
            out.append("(home: could not be read: ").append(t).append(")\n");
        }

        sb.append("WAR RECORD\n");
        try
        {
            out.append("now: rank ").append(pvpGetCurrentGcwRank(self)).append(", rating ").append(pvpGetCurrentGcwRating(self)).append("\n");
            out.append("lifetime: ").append(pvpGetLifetimeGcwPoints(self)).append(" war points, ").append(pvpGetLifetimePvpKills(self)).append(" players defeated; highest rank held: Imperial ")
                    .append(pvpGetMaxGcwImperialRank(self)).append(", Rebel ").append(pvpGetMaxGcwRebelRank(self)).append("\n");
        }
        catch (Throwable t)
        {
            if (t instanceof InterruptedException)
            {
                throw (InterruptedException)t;
            }
            out.append("(war record: could not be read: ").append(t).append(")\n");
        }

        sb.append("BADGES\n");
        try
        {
            String[] badges = getCompletedCollectionSlotsInBook(self, "badge_book");
            List<String> places = new ArrayList<>();
            List<String> others = new ArrayList<>();
            for (String b : badges == null ? new String[0] : badges)
            {
                if (b.startsWith("exp_") || b.startsWith("bdg_exp_"))
                {
                    places.add(b.replaceFirst("^(bdg_)?exp_", "").replace('_', ' '));
                }
                else
                {
                    others.add(b.replace('_', ' '));
                }
            }
            out.append("places visited (exploration badges): ").append(listOf(places, 30)).append("\n");
            out.append("other badges: ").append(listOf(others, 30)).append("\n");
        }
        catch (Throwable t)
        {
            if (t instanceof InterruptedException)
            {
                throw (InterruptedException)t;
            }
            out.append("(badges: could not be read: ").append(t).append(")\n");
        }
    }

    private static final String CHRONICLE = "gm_chronicle";
    private static final String[] CHRONICLE_PLANETS = { "tatooine", "naboo", "corellia", "rori", "talus", "dantooine", "lok", "yavin4", "endor", "dathomir", "kashyyyk_main", "mustafar" };

    /** Free text for a chronicle: filtered, and without the characters its task format splits on. */
    private static String chronicleText(dictionary p, String key, int max, String[] detail) throws InterruptedException
    {
        String text = p.getString(key) == null ? "" : p.getString(key).trim();
        if (text.isEmpty() || text.length() > max)
        {
            detail[0] = key + ": 1 to " + max + " characters";
            return null;
        }
        return pgc_quests.useFilteredQuestText(text.replace('~', '-').replace('\n', ' ').replace('\r', ' '));
    }

    /**
     * A Chronicles quest authored from outside, in steps: draft (title, text, by), task (one per call, checked
     * against the relic table), start (the game's own shared-holocron creation, then activation), and status,
     * advance and abandon for a quest that is running.
     */
    private boolean doChronicle(obj_id self, dictionary p, String[] detail, List<String> objects) throws InterruptedException
    {
        String action = gm_bridge_lib.str(p, "action");
        switch (action)
        {
            case "draft":
            {
                String title = chronicleText(p, "title", 60, detail);
                String text = title == null ? null : chronicleText(p, "text", 500, detail);
                String by = gm_bridge_lib.str(p, "by");
                if (text == null)
                {
                    return false;
                }
                if (!by.matches("[A-Za-z][A-Za-z '-]{1,30}"))
                {
                    detail[0] = "by: the chronicler's name, letters, 2 to 31 characters";
                    return false;
                }
                utils.removeScriptVarTree(self, CHRONICLE);
                utils.setScriptVar(self, CHRONICLE + ".title", title);
                utils.setScriptVar(self, CHRONICLE + ".text", text);
                utils.setScriptVar(self, CHRONICLE + ".by", by);
                utils.setScriptVar(self, CHRONICLE + ".n", 0);
                detail[0] = "draft started: " + title;
                return true;
            }
            case "task":
            {
                if (!utils.hasScriptVar(self, CHRONICLE + ".n"))
                {
                    detail[0] = "no draft: start one with action=draft";
                    return false;
                }
                int n = utils.getIntScriptVar(self, CHRONICLE + ".n");
                if (n >= pgc_quests.PGC_QUEST_MAX_NUM_TASKS)
                {
                    detail[0] = "a chronicle has at most " + pgc_quests.PGC_QUEST_MAX_NUM_TASKS + " tasks";
                    return false;
                }
                String relic = gm_bridge_lib.str(p, "relic");
                String[] info = relic.matches("[a-z0-9_]{1,80}") ? getCollectionSlotInfo(relic) : null;
                if (info == null || !"saga_relic_book".equals(info[COLLECTION_INFO_INDEX_BOOK]))
                {
                    detail[0] = "relic: not a chronicle relic (a slot of saga_relic_book in collection.tab)";
                    return false;
                }
                String type = info[COLLECTION_INFO_INDEX_COLLECTION];
                String title = chronicleText(p, "title", 60, detail);
                String text = title == null ? null : chronicleText(p, "text", 300, detail);
                if (text == null)
                {
                    return false;
                }
                String spec = n + "~" + relic + "~" + title + "~" + text;
                switch (type)
                {
                    case pgc_quests.SAGA_DESTROY_MULTIPLE:
                    case pgc_quests.SAGA_CRAFT_ITEM:
                        spec += "~x~" + gm_bridge_lib.num(p, "count", 1, 1, 50);
                        break;
                    case pgc_quests.SAGA_DESTROY_MULTIPLE_LOOT:
                    {
                        String message = chronicleText(p, "message", 200, detail);
                        if (message == null)
                        {
                            return false;
                        }
                        spec += "~x~" + gm_bridge_lib.num(p, "count", 1, 1, 50) + "~" + message + "~" + gm_bridge_lib.num(p, "drop", 50, 1, 100);
                        break;
                    }
                    case pgc_quests.SAGA_COMM_MESSAGE:
                    {
                        String message = chronicleText(p, "message", 500, detail);
                        if (message == null)
                        {
                            return false;
                        }
                        spec += "~x~" + message;
                        break;
                    }
                    case pgc_quests.SAGA_GOTO_LOCATION:
                        if (relic.equals(pgc_quests.PGC_RELIC_SLOT_GOTO_GENERIC_LOC))
                        {
                            String planet = gm_bridge_lib.str(p, "planet");
                            if (!java.util.Arrays.asList(CHRONICLE_PLANETS).contains(planet))
                            {
                                detail[0] = "planet: one of " + String.join(", ", CHRONICLE_PLANETS);
                                return false;
                            }
                            String place = chronicleText(p, "place", 40, detail);
                            if (place == null)
                            {
                                return false;
                            }
                            if (gm_bridge_lib.str(p, "x").isEmpty() || gm_bridge_lib.str(p, "z").isEmpty())
                            {
                                detail[0] = "x and z: the world coordinates to travel to";
                                return false;
                            }
                            spec += "~" + gm_bridge_lib.num(p, "x", 0, -8000, 8000) + ":0:" + gm_bridge_lib.num(p, "z", 0, -8000, 8000) + ":" + planet + ":" + place.replace(':', ' ');
                        }
                        break;
                    case pgc_quests.SAGA_PVP_OBJECTIVE:
                        spec += "~" + gm_bridge_lib.num(p, "count", 1, 1, 20);
                        break;
                    case pgc_quests.SAGA_PERFORM:
                    {
                        // bridge 10 (hello chroniclePerform=1): gm.gm_chronicle completes it (the game's own check never does)
                        String cell = pgc_quests.getStringRelicData("cell_name", getCollectionSlotCategoryInfo(relic));
                        if (cell == null || cell.isEmpty())
                        {
                            detail[0] = "relic " + relic + " names no room to perform in (no cell_name in its row of collection.tab)";
                            return false;
                        }
                        // a fifth field, so the game's builder weighs the task and marks the quest as entertaining
                        spec += "~0";
                        break;
                    }
                    case pgc_quests.SAGA_RETRIEVE_ITEM:
                        detail[0] = "relic " + relic + " is a retrieve task, which the game never completes; use a find task and place the object with prop";
                        return false;
                    default:
                        detail[0] = "relic " + relic + " is a " + type + " task, which cannot be used here (use kill, kill and loot, travel, comm, craft, pvp or perform relics)";
                        return false;
                }
                String what = gm_bridge_lib.str(p, "what");
                int performType = -1;
                if (type.equals(pgc_quests.SAGA_PERFORM))
                {
                    if (!what.isEmpty() && !what.matches("[0-3]"))
                    {
                        detail[0] = "what: a whole number from 0 to 3 (0 any performance, 1 dance, 2 music, 3 juggling)";
                        return false;
                    }
                    performType = what.isEmpty() ? 0 : Integer.parseInt(what);
                }
                else if (!what.isEmpty())
                {
                    detail[0] = "what: only a perform relic takes a performance type";
                    return false;
                }
                boolean anywhere = relic.equals(pgc_quests.PGC_RELIC_SLOT_GOTO_GENERIC_LOC);
                if (!anywhere && !gm_bridge_lib.str(p, "planet").isEmpty())
                {
                    // a waypoint for a task whose relic has none: the game makes it when the task becomes active
                    String planet = gm_bridge_lib.str(p, "planet");
                    String place = java.util.Arrays.asList(CHRONICLE_PLANETS).contains(planet) ? chronicleText(p, "place", 40, detail) : null;
                    if (place == null || gm_bridge_lib.str(p, "x").isEmpty() || gm_bridge_lib.str(p, "z").isEmpty())
                    {
                        detail[0] = "a waypoint needs planet (one of " + String.join(", ", CHRONICLE_PLANETS) + "), x, z and place";
                        return false;
                    }
                    utils.setScriptVar(self, CHRONICLE + ".w" + n, gm_bridge_lib.num(p, "x", 0, -8000, 8000) + ":" + gm_bridge_lib.num(p, "z", 0, -8000, 8000) + ":" + planet + ":" + place.replace(':', ' '));
                }
                String target = gm_bridge_lib.str(p, "target");
                if (!target.isEmpty())
                {
                    boolean kill = type.equals(pgc_quests.SAGA_DESTROY_MULTIPLE) || type.equals(pgc_quests.SAGA_DESTROY_MULTIPLE_LOOT);
                    if (!kill || !target.matches("[a-z0-9_]{1,80}"))
                    {
                        detail[0] = "target: a creature name from creatures.tab, on a kill task only";
                        return false;
                    }
                    utils.setScriptVar(self, CHRONICLE + ".c" + n, target);
                }
                if (gm_bridge_lib.num(p, "with", 0, 0, 1) == 1)
                {
                    if (n == 0)
                    {
                        detail[0] = "with: the first task has no task before it to be open with";
                        return false;
                    }
                    utils.setScriptVar(self, CHRONICLE + ".p" + n, 1);
                }
                if (performType >= 0)
                {
                    utils.setScriptVar(self, CHRONICLE + ".h" + n, performType);
                }
                else
                {
                    utils.removeScriptVar(self, CHRONICLE + ".h" + n);
                }
                utils.setScriptVar(self, CHRONICLE + ".t" + n, spec);
                utils.setScriptVar(self, CHRONICLE + ".n", n + 1);
                detail[0] = "task " + (n + 1) + " added: " + type.substring("saga_relic_".length()) + " " + relic;
                return true;
            }
            case "start":
            {
                int n = utils.hasScriptVar(self, CHRONICLE + ".n") ? utils.getIntScriptVar(self, CHRONICLE + ".n") : 0;
                if (n < 1)
                {
                    detail[0] = "the draft has no tasks";
                    return false;
                }
                if (pgc_quests.hasMaxActivatedQuests(self))
                {
                    detail[0] = "the player already has " + pgc_quests.PGC_QUEST_MAX_NUM_QUESTS + " chronicles active, the most the game allows";
                    return false;
                }
                dictionary quest = new dictionary();
                quest.put("isShared", true);
                quest.put("questName", utils.getStringScriptVar(self, CHRONICLE + ".title"));
                quest.put("questDescription", utils.getStringScriptVar(self, CHRONICLE + ".text"));
                quest.put("quest_creator_id", self);
                quest.put("quest_creator_name", utils.getStringScriptVar(self, CHRONICLE + ".by"));
                // The player's own station id: the game then treats the quest as self-made, so it opens no rating
                // window (whose chronicler payout would go to the creator id, this player) and pays no chronicle
                // tokens. The name shown is still the chronicler's.
                quest.put("quest_creator_station_id", getPlayerStationId(self));
                quest.put("totalTasks", n);
                for (int i = 0; i < n; ++i)
                {
                    quest.put("" + i, utils.getStringScriptVar(self, CHRONICLE + ".t" + i));
                }
                utils.setScriptVar(self, CHRONICLE + ".before", chronicleHolocrons(self));
                utils.setScriptVar(self, CHRONICLE + ".made", n);
                utils.removeScriptVar(self, CHRONICLE + ".n");
                messageTo(self, "handleSharedPgcHolocronCreation", quest, 0, false);
                dictionary next = new dictionary();
                next.put("id", p.getString("id"));
                messageTo(self, "gmBridgeChronicleActivate", next, 2, false);
                return true; // detail stays null: gmBridgeChronicleActivate writes the result
            }
            case "status":
            {
                obj_id[] active = pgc_quests.getActivateQuestHolocrons(self);
                StringBuilder sb = new StringBuilder("active=" + (active == null ? 0 : active.length) + " of " + pgc_quests.PGC_QUEST_MAX_NUM_QUESTS);
                for (obj_id h : active == null ? new obj_id[0] : active)
                {
                    sb.append("\n").append(gm_bridge_lib.oidString(h)).append(" \"").append(pgc_quests.getQuestName(h)).append("\" by ")
                            .append(getStringObjVar(h, pgc_quests.PCG_QUEST_CREATOR_NAME_OBJVAR))
                            .append(hasObjVar(h, pgc_quests.PCG_QUEST_COMPLETE_OBJVAR) ? " complete" : " task " + openTasks(h))
                            .append(" of ").append(getIntObjVar(h, pgc_quests.PCG_QUEST_NUM_TASKS_OBJVAR));
                    objects.add(gm_bridge_lib.oidString(h));
                }
                detail[0] = sb.toString();
                return true;
            }
            case "advance":
            case "abandon":
            {
                obj_id holocron = activeChronicle(self, gm_bridge_lib.str(p, "oid"));
                if (!isIdValid(holocron))
                {
                    detail[0] = "oid: not one of this player's active chronicles (action=status lists them)";
                    return false;
                }
                String name = pgc_quests.getQuestName(holocron);
                if (action.equals("abandon"))
                {
                    pgc_quests.setQuestAbandoned(getContainedBy(holocron), self);
                    destroyObject(holocron);
                    detail[0] = "abandoned and removed: " + name;
                    return true;
                }
                if (hasObjVar(holocron, pgc_quests.PCG_QUEST_COMPLETE_OBJVAR))
                {
                    detail[0] = "already complete: " + name;
                    return false;
                }
                int wanted = gm_bridge_lib.num(p, "task", 0, 0, pgc_quests.PGC_QUEST_MAX_NUM_TASKS);
                int completed = gm_bridge_lib.completeChronicleTask(holocron, wanted);
                if (completed == 0)
                {
                    detail[0] = "task " + wanted + " is not open now (done already, or its turn has not come): " + name;
                    return false;
                }
                detail[0] = "task " + completed + " of " + getIntObjVar(holocron, pgc_quests.PCG_QUEST_NUM_TASKS_OBJVAR) + " completed: " + name
                        + (hasObjVar(holocron, pgc_quests.PCG_QUEST_COMPLETE_OBJVAR) ? " (the chronicle is now complete)" : "");
                return true;
            }
            default:
                detail[0] = "action: draft, task, start, status, advance or abandon";
                return false;
        }
    }

    /** The numbers of the tasks open now, as "2" or "2+3": the tasks of the current phase that are not done. */
    private static String openTasks(obj_id holocron) throws InterruptedException
    {
        String phase = pgc_quests.getPhaseObjVarString(getIntObjVar(holocron, pgc_quests.PCG_QUEST_CUR_QUEST_PHASE_OBJVAR));
        StringBuilder open = new StringBuilder();
        for (int s = 0; s < pgc_quests.PGC_QUEST_MAX_NUM_TASKS_PER_PHASE; ++s)
        {
            String base = pgc_quests.getPgcBaseObjVar(phase, pgc_quests.getTaskObjVarString(s));
            if (!hasObjVar(holocron, base))
            {
                break;
            }
            if (!hasObjVar(holocron, base + ".task_complete"))
            {
                open.append(open.length() > 0 ? "+" : "").append(getIntObjVar(holocron, base + ".task_index") + 1);
            }
        }
        return open.length() > 0 ? open.toString() : "?";
    }

    /** Move everything stored under one name on an object to another name. */
    private static void moveObjVars(obj_id o, String from, String to) throws InterruptedException
    {
        obj_var_list list = getObjVarList(o, from);
        if (list == null)
        {
            return;
        }
        for (int i = 0; i < list.getNumItems(); ++i)
        {
            obj_var ov = list.getObjVar(i);
            if (ov == null)
            {
                continue;
            }
            if (ov instanceof obj_var_list)
            {
                moveObjVars(o, from + "." + ov.getName(), to + "." + ov.getName());
            }
            else
            {
                utils.copyObjVar(o, to + ".", ov);
            }
        }
        removeObjVar(o, from);
    }

    /** Put the watcher on a chronicle before it is activated, so its "chronicle" events start with activated. */
    private static boolean watchChronicle(obj_id holocron, obj_id player) throws InterruptedException
    {
        setObjVar(holocron, "gm_chronicle.player", getPlayerName(player));
        if (!hasScript(holocron, "gm.gm_chronicle"))
        {
            attachScript(holocron, "gm.gm_chronicle");
        }
        return true;
    }

    /** Chronicle holocrons lying in the player's inventory (not yet activated). */
    private static obj_id[] chronicleHolocrons(obj_id self) throws InterruptedException
    {
        List<obj_id> found = new ArrayList<>();
        obj_id[] items = getContents(utils.getInventoryContainer(self));
        for (obj_id item : items == null ? new obj_id[0] : items)
        {
            if (isIdValid(item) && pgc_quests.isPgcQuestObject(item))
            {
                found.add(item);
            }
        }
        return found.toArray(new obj_id[0]);
    }

    private static obj_id activeChronicle(obj_id self, String oid) throws InterruptedException
    {
        obj_id[] active = oid.matches("[1-9][0-9]{0,18}") ? pgc_quests.getActivateQuestHolocrons(self) : null;
        for (obj_id h : active == null ? new obj_id[0] : active)
        {
            if (gm_bridge_lib.oidString(h).equals(oid))
            {
                return h;
            }
        }
        return null;
    }

    /** Second half of chronicle start: the holocron the game just made is activated, as the menu would. */
    public int gmBridgeChronicleActivate(obj_id self, dictionary params) throws InterruptedException
    {
        String id = params.getString("id");
        List<String> objects = new ArrayList<>();
        String detail;
        boolean ok = false;
        if (!gm_bridge_lib.present(self, true))
        {
            // bridge 10: checked again here; nothing is activated for a player who is no longer in the world
            utils.removeScriptVarTree(self, CHRONICLE);
            gm_bridge_lib.writeResult(id, false, getPlayerName(self), "player offline: not connected and in the world when the chronicle was to be activated; not activated", objects);
            return SCRIPT_CONTINUE;
        }
        try
        {
            obj_id[] before = utils.getObjIdArrayScriptVar(self, CHRONICLE + ".before");
            obj_id made = null;
            for (obj_id h : chronicleHolocrons(self))
            {
                boolean old = false;
                for (obj_id b : before == null ? new obj_id[0] : before)
                {
                    old = old || b.equals(h);
                }
                if (!old && hasObjVar(h, pgc_quests.PCG_QUEST_SHARED_HOLOCRON_OBJVAR))
                {
                    made = h;
                }
            }
            int tasks = utils.hasScriptVar(self, CHRONICLE + ".made") ? utils.getIntScriptVar(self, CHRONICLE + ".made") : 0;
            // The game writes each task into a phase of its own. A task marked "with" moves into the
            // phase of the task before it (up to the game's four to a phase), so both are open together.
            int[] phaseOf = new int[tasks];
            int[] slotOf = new int[tasks];
            int phase = -1;
            int slot = 0;
            for (int i = 0; isIdValid(made) && i < tasks; ++i)
            {
                if (i > 0 && utils.hasScriptVar(self, CHRONICLE + ".p" + i) && slot + 1 < pgc_quests.PGC_QUEST_MAX_NUM_TASKS_PER_PHASE)
                {
                    ++slot;
                }
                else
                {
                    ++phase;
                    slot = 0;
                }
                phaseOf[i] = phase;
                slotOf[i] = slot;
                String from = pgc_quests.getPgcBaseObjVar(pgc_quests.getPhaseObjVarString(i), pgc_quests.getTaskObjVarString(0));
                String to = pgc_quests.getPgcBaseObjVar(pgc_quests.getPhaseObjVarString(phase), pgc_quests.getTaskObjVarString(slot));
                if (!from.equals(to))
                {
                    moveObjVars(made, from, to);
                }
            }
            for (int i = phase + 1; isIdValid(made) && i < tasks; ++i)
            {
                removeObjVar(made, pgc_quests.getPhaseObjVarString(i)); // the phases the moved tasks left empty
            }
            for (int i = 0; isIdValid(made) && i < tasks; ++i)
            {
                String base = pgc_quests.getPgcBaseObjVar(pgc_quests.getPhaseObjVarString(phaseOf[i]), pgc_quests.getTaskObjVarString(slotOf[i]));
                if (utils.hasScriptVar(self, CHRONICLE + ".w" + i))
                {
                    String[] w = utils.getStringScriptVar(self, CHRONICLE + ".w" + i).split(":", 4);
                    setObjVar(made, base + ".waypoint", new location(Float.parseFloat(w[0]), 0.0f, Float.parseFloat(w[1]), w[2]));
                    setObjVar(made, base + ".waypointName", w[3]);
                }
                if (utils.hasScriptVar(self, CHRONICLE + ".c" + i))
                {
                    setObjVar(made, base + ".social_group", "-"); // not the relic's group: only the named creature counts
                    setObjVar(made, base + ".creature_name", utils.getStringScriptVar(self, CHRONICLE + ".c" + i));
                }
                if (utils.hasScriptVar(self, CHRONICLE + ".h" + i))
                {
                    // a perform task's kind of performance, read before the relic's own "what" (pgc_quests.getIntPgcTaskData)
                    setObjVar(made, base + ".what", utils.getIntScriptVar(self, CHRONICLE + ".h" + i));
                }
            }
            utils.removeScriptVarTree(self, CHRONICLE);
            if (!isIdValid(made))
            {
                detail = "the game did not create the chronicle (inventory full, or a task it could not build)";
            }
            else if (!watchChronicle(made, self) || !pgc_quests.activateQuestHolocron(made, self))
            {
                destroyObject(made);
                detail = "the chronicle could not be activated (no datapad?); it was removed";
            }
            else
            {
                ok = true;
                objects.add(gm_bridge_lib.oidString(made));
                detail = "chronicle started: \"" + pgc_quests.getQuestName(made) + "\", " + getIntObjVar(made, pgc_quests.PCG_QUEST_NUM_TASKS_OBJVAR) + " task(s), in the player's journal";
            }
        }
        catch (InterruptedException e)
        {
            throw e;
        }
        catch (Throwable t)
        {
            detail = "exception: " + t;
        }
        gm_bridge_lib.writeResult(id, ok, getPlayerName(self), detail, objects);
        return SCRIPT_CONTINUE;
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
                detail[0] = "how: message, box, comm, mail or timer";
                return false;
        }
    }

    /** Script variable on the player: the page id of the countdown bar the bridge has open. One bar a player. */
    public static final String TIMER_VAR = "gm_timer.pid";
    /** The longest countdown bar, in seconds. */
    public static final int TIMER_MAX = 3600;

    /**
     * narrate how=timer: the game's countdown bar (sui.SUI_COUNTDOWNTIMER) with our own prompt, through the
     * game's text filter: text 1 to 200 characters, seconds 1 to 3600 (the bar's whole time), elapsed 0 to
     * seconds - 1 (the time already gone; default 0). The bar draws no title, and shows the seconds left after
     * the prompt. The client counts down by itself and does not close the bar at zero, and a second bar is
     * drawn over the first: so an open bar is closed first, and gmBridgeTimerEnd closes this one at zero if it
     * is still the open one. Nothing is saved: the page id is a script variable on the player.
     * Each step is checked, as the game's own countdown does (sui.countdownTimerSUI): when setting the page,
     * showing it, keeping its id or scheduling its end fails, the page is closed and forgotten, and the
     * answer is a failure. An open bar that cannot be closed (the player's client is not connected) is
     * a failure too, and no new bar is drawn. Opening requires a live lease and no character handback clean.
     */
    private boolean doTimer(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        String lease = gm_bridge_lib.leaseId();
        if (lease.isEmpty())
        {
            detail[0] = "narrate: " + NO_WINDOW_LEASE;
            return false;
        }
        if (cleaning(self))
        {
            detail[0] = CLEANING;
            return false;
        }
        String text = p.getString("text") == null ? "" : p.getString("text").trim();
        if (text.isEmpty() || text.length() > 200)
        {
            detail[0] = "text: 1 to 200 characters for timer";
            return false;
        }
        String secondsText = gm_bridge_lib.str(p, "seconds");
        int seconds = secondsText.matches("[0-9]{1,5}") ? Integer.parseInt(secondsText) : -1;
        if (seconds < 1 || seconds > TIMER_MAX)
        {
            detail[0] = "seconds: 1 to " + TIMER_MAX + " (the bar's whole time)";
            return false;
        }
        String elapsedText = gm_bridge_lib.str(p, "elapsed");
        int elapsed = elapsedText.isEmpty() ? 0 : elapsedText.matches("[0-9]{1,5}") ? Integer.parseInt(elapsedText) : -1;
        if (elapsed < 0 || elapsed >= seconds)
        {
            detail[0] = "elapsed: 0 to seconds - 1 (the time already gone)";
            return false;
        }
        text = pgc_quests.useFilteredQuestText(text);
        String closed = closeTimer(self, -1);
        if (closed == null)
        {
            detail[0] = "the open bar (page=" + utils.getIntScriptVar(self, TIMER_VAR) + ") could not be closed; no new bar";
            return false;
        }
        closed = closed.isEmpty() ? "" : " (" + closed + ")";
        int pid = createSUIPage(sui.SUI_COUNTDOWNTIMER, self, self, "noHandler");
        if (pid < 0)
        {
            detail[0] = "the bar could not be opened" + closed;
            return false;
        }
        dictionary end = new dictionary();
        end.put("pageId", pid);
        if (!setSUIProperty(pid, sui.COUNTDOWNTIMER_PROMPT, sui.PROP_TEXT, text)
                || !setSUIProperty(pid, sui.THIS, sui.COUNTDOWNTIMER_TIMEVALUE, elapsed + "," + seconds)
                || !showSUIPage(pid)
                || !utils.setScriptVar(self, TIMER_VAR, pid)
                || !messageTo(self, "gmBridgeTimerEnd", end, seconds - elapsed, false))
        {
            // a partial bar: close it (a page never shown is only dropped) and forget its id
            forceCloseSUIPage(pid);
            if (utils.hasScriptVar(self, TIMER_VAR) && utils.getIntScriptVar(self, TIMER_VAR) == pid)
            {
                utils.removeScriptVar(self, TIMER_VAR);
            }
            detail[0] = "the bar could not be opened" + closed;
            return false;
        }
        utils.setScriptVar(self, TIMER_LEASE, lease);
        startWindowLook(self); // bridge 10: the bar closes once its lease is not the live lease
        detail[0] = "timer shown page=" + pid + " seconds=" + seconds + " left=" + (seconds - elapsed) + closed;
        return true;
    }

    /**
     * timer_close: closes the bridge's countdown bar of the player. With page (the id narrate how=timer
     * answered), only that bar: a later one is left open. Answers "closed page=<n>" when it closed, "gone
     * page=<n>" when the game no longer has that page (both forget it), and a failure, keeping the id, when
     * the page is there but cannot be closed.
     */
    private static boolean doTimerClose(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        String page = gm_bridge_lib.str(p, "page");
        long pageId = page.matches("[0-9]{1,10}") ? Long.parseLong(page) : -1;
        if (!page.isEmpty() && (pageId < 0 || pageId > Integer.MAX_VALUE))
        {
            detail[0] = "page: the page id narrate how=timer answered, or leave it out";
            return false;
        }
        if (!utils.hasScriptVar(self, TIMER_VAR))
        {
            detail[0] = "no bar open";
            return true;
        }
        int open = utils.getIntScriptVar(self, TIMER_VAR);
        if (!page.isEmpty() && pageId != open)
        {
            detail[0] = "page " + page + " is not the open bar (page=" + open + "); left open";
            return false;
        }
        String closed = closeTimer(self, open);
        if (closed == null)
        {
            detail[0] = "page " + open + " could not be closed (the player's client is not connected); still the open bar";
            return false;
        }
        detail[0] = closed;
        return true;
    }

    /**
     * Closes the open bar (any, with pid -1; else only that page). Answers "" when there is none to close,
     * "closed page=<n>" when it closed, "gone page=<n>" when the game no longer has the page (the player's
     * pages are dropped at logout), forgetting the id in both; null, keeping the id, when the page is there
     * but could not be closed. forceCloseSUIPage fails only for a missing page or a page whose player has no
     * client (ServerUIManager::closePage); setting a property, which only the bridge's own page would carry
     * and which is never shown, tells the two apart (it fails only for a missing page).
     */
    private static String closeTimer(obj_id self, int pid) throws InterruptedException
    {
        if (!utils.hasScriptVar(self, TIMER_VAR) || (pid >= 0 && utils.getIntScriptVar(self, TIMER_VAR) != pid))
        {
            return "";
        }
        int open = utils.getIntScriptVar(self, TIMER_VAR);
        String result;
        if (forceCloseSUIPage(open))
        {
            result = "closed page=" + open;
        }
        else if (!setSUIProperty(open, sui.THIS, "gmBridgeProbe", "1"))
        {
            result = "gone page=" + open;
        }
        else
        {
            return null;
        }
        utils.removeScriptVar(self, TIMER_VAR);
        utils.removeScriptVar(self, TIMER_LEASE);
        return result;
    }

    /**
     * The bar's time is over: close it, if it is still the open bar (a later bar is not closed by an earlier
     * timer). A bar that cannot be closed now keeps its id; the next timer or timer_close tries again.
     */
    public int gmBridgeTimerEnd(obj_id self, dictionary params) throws InterruptedException
    {
        closeTimer(self, params.getInt("pageId"));
        return SCRIPT_CONTINUE;
    }

    /**
     * Script variables on the player for each window "ask" has open: gm_ask.<page id>.id, .kind, .choices,
     * .lease (the id of the lease it was opened under, "" without one), .ends (the game time, in whole seconds, from
     * which it answers nothing: getGameTime() + seconds when it opened) and .closing (set while a close of it failed:
     * it answers nothing and is closed again at its end or next look); gm_ask.pids lists the open page ids.
     */
    public static final String ASK = "gm_ask";
    /** The open page ids of "ask", comma-separated. */
    public static final String ASK_PIDS = ASK + ".pids";
    /** The longest a window of "ask" stays open, in seconds, and its time when the call gives none. */
    public static final int ASK_MAX = 3600;
    /** Script variable on the player: the id of the lease the countdown bar was opened under. */
    public static final String TIMER_LEASE = "gm_timer.lease";
    /**
     * Script variable on the player: the game time a look at the lease of its windows was queued (gmBridgeWindowLook).
     * A script variable stays through a detach of the observer, so it is never trusted alone (startWindowLook).
     */
    public static final String WINDOW_LOOK = "gm_window.look";
    private static final String[] WAYPOINT_COLORS = { "blue", "green", "orange", "yellow", "purple", "white" };

    /**
     * A window that asks the player something. The answer comes later, as an "answer" event
     * written by gmBridgeAnswer: a window's answer goes to a script of the window's owner, and the
     * owner is the player, who has this script.
     *   kind=yesno: yes and no
     *   kind=list:  choices, 2 to 8 of them, each 1 to 80 characters, separated by |
     *   kind=text:  a line the player types (the game allows 127 characters)
     *   kind=ok:    a message with OK only; OK answers "yes" (bridge 8)
     * ask is the id the caller gives the question; title is up to 60 characters, text 1 to 1000.
     * seconds (1 to 3600, default 3600): the window's time. At its end gmBridgeAskEnd closes it on the
     * client and drops its record, and no answer is written. Opening requires a live lease. The window
     * closes the same way once that lease ends (gmBridgeWindowLook, within LEASE_LOOK seconds). A click
     * is answered only before the window's end and under the lease it was opened under (gmBridgeAnswer).
     * action=close (with ask): closes every window of that question now, the same way; nothing is written.
     * No new window opens while a handback clean of the character runs (cleaning); action=close still does.
     */
    private static boolean doAsk(obj_id self, dictionary p, String[] detail) throws InterruptedException
    {
        String ask = gm_bridge_lib.str(p, "ask");
        if (!ask.matches("[A-Za-z0-9_-]{1,40}"))
        {
            detail[0] = "ask: the question's id ([A-Za-z0-9_-]{1,40})";
            return false;
        }
        String action = gm_bridge_lib.str(p, "action");
        if (action.equals("close"))
        {
            String closed = closeAsks(self, ask, null);
            detail[0] = closed.isEmpty() ? "no window ask=" + ask : "closed ask=" + ask + " page=" + closed;
            return true;
        }
        if (!action.isEmpty() && !action.equals("open"))
        {
            detail[0] = "action: open (the default) or close";
            return false;
        }
        String lease = gm_bridge_lib.leaseId();
        if (lease.isEmpty())
        {
            detail[0] = "ask: " + NO_WINDOW_LEASE;
            return false;
        }
        if (cleaning(self))
        {
            detail[0] = CLEANING;
            return false;
        }
        String secondsText = gm_bridge_lib.str(p, "seconds");
        int seconds = secondsText.isEmpty() ? ASK_MAX : secondsText.matches("[0-9]{1,5}") ? Integer.parseInt(secondsText) : -1;
        if (seconds < 1 || seconds > ASK_MAX)
        {
            detail[0] = "seconds: 1 to " + ASK_MAX + " (how long the window stays open)";
            return false;
        }
        String title = gm_bridge_lib.str(p, "title");
        if (title.length() > 60)
        {
            detail[0] = "title: up to 60 characters";
            return false;
        }
        title = title.isEmpty() ? " " : title;
        String text = gm_bridge_lib.str(p, "text");
        if (text.isEmpty() || text.length() > 1000)
        {
            detail[0] = "text: 1 to 1000 characters";
            return false;
        }
        text = pgc_quests.useFilteredQuestText(text);
        String kind = gm_bridge_lib.str(p, "kind");
        String[] choices = gm_bridge_lib.str(p, "choices").split("\\|");
        int pid;
        switch (kind)
        {
            case "yesno":
                // The engine tells a script two things only: closed with OK, or closed with cancel,
                // and a window that is closed without a button is a cancel. So "no" is the window's
                // third button, which presses OK and leaves a mark, as the game's own three-button
                // windows do (library.jedi_trials), and the cancel button is hidden.
                pid = createSUIPage(sui.SUI_MSGBOX, self, self, "gmBridgeAnswer");
                setSUIProperty(pid, sui.MSGBOX_TITLE, sui.PROP_TEXT, title);
                setSUIProperty(pid, sui.MSGBOX_PROMPT, sui.PROP_TEXT, text);
                sui.msgboxButtonSetup(pid, sui.YES_NO_CANCEL);
                sui.msgboxHideBtnMiddle(pid);
                setSUIProperty(pid, sui.MSGBOX_BTN_REVERT, "OnPress", "RevertWasPressed=1\r\nparent.btnOk.press=t");
                subscribeToSUIProperty(pid, sui.MSGBOX_BTN_REVERT, "RevertWasPressed");
                showSUIPage(pid);
                break;
            case "list":
                if (choices.length < 2 || choices.length > 8)
                {
                    detail[0] = "choices: 2 to 8, separated by |";
                    return false;
                }
                for (int i = 0; i < choices.length; ++i)
                {
                    choices[i] = choices[i].trim();
                    if (choices[i].isEmpty() || choices[i].length() > 80)
                    {
                        detail[0] = "choices: each 1 to 80 characters";
                        return false;
                    }
                    choices[i] = pgc_quests.useFilteredQuestText(choices[i]);
                }
                pid = sui.listbox(self, self, text, sui.OK_CANCEL, title, choices, "gmBridgeAnswer", true, false);
                break;
            case "text":
                pid = sui.inputbox(self, self, text, sui.OK_CANCEL, title, sui.INPUT_NORMAL, null, "gmBridgeAnswer", null);
                break;
            case "ok":
                pid = sui.msgbox(self, self, text, sui.OK_ONLY, title, sui.MSG_NORMAL, "gmBridgeAnswer");
                break;
            default:
                detail[0] = "kind: yesno, list, text or ok";
                return false;
        }
        if (pid < 0)
        {
            detail[0] = "the window could not be opened";
            return false;
        }
        utils.setScriptVar(self, ASK + "." + pid + ".id", ask);
        utils.setScriptVar(self, ASK + "." + pid + ".kind", kind);
        utils.setScriptVar(self, ASK + "." + pid + ".lease", lease);
        utils.setScriptVar(self, ASK + "." + pid + ".ends", getGameTime() + seconds);
        if (kind.equals("list"))
        {
            utils.setScriptVar(self, ASK + "." + pid + ".choices", choices);
        }
        String pids = utils.getStringScriptVar(self, ASK_PIDS);
        utils.setScriptVar(self, ASK_PIDS, (pids == null || pids.isEmpty() ? "" : pids + ",") + pid);
        dictionary end = new dictionary();
        end.put("pageId", pid);
        end.put("ask", ask);
        if (!messageTo(self, "gmBridgeAskEnd", end, seconds, false))
        {
            closeAsk(self, pid); // a window that could not be given its end is not left open
            detail[0] = "the window could not be given its time; closed again";
            return false;
        }
        startWindowLook(self);
        detail[0] = "asked " + ask + " (" + kind + "); the answer is an \"answer\" event";
        return true;
    }

    /** The page ids of "ask" open now. */
    private static List<Integer> askPids(obj_id self) throws InterruptedException
    {
        List<Integer> out = new ArrayList<>();
        String pids = utils.getStringScriptVar(self, ASK_PIDS);
        for (String s : pids == null ? new String[0] : pids.split(","))
        {
            if (s.matches("[0-9]{1,10}"))
            {
                out.add(Integer.valueOf(s));
            }
        }
        return out;
    }

    /** Forget a window of "ask": its record and its place in ASK_PIDS. A click on it is then ignored (gmBridgeAnswer). */
    private static void forgetAsk(obj_id self, int pid) throws InterruptedException
    {
        utils.removeScriptVarTree(self, ASK + "." + pid);
        List<String> keep = new ArrayList<>();
        for (int other : askPids(self))
        {
            if (other != pid)
            {
                keep.add(Integer.toString(other));
            }
        }
        if (keep.isEmpty())
        {
            utils.removeScriptVar(self, ASK_PIDS);
        }
        else
        {
            utils.setScriptVar(self, ASK_PIDS, String.join(",", keep));
        }
    }

    /**
     * Close a window of "ask" on the client (forceCloseSUIPage, which drops the page on the game server too, so a later
     * click reaches no handler; it fails only for a page the game no longer has or a player whose client is not
     * connected, and the engine drops a player's pages at logout; the probe of closeTimer tells the two apart). True
     * when the page is gone: its record is forgotten. False when the page is still there: its record is kept, marked
     * .closing, so it answers nothing and its end, the next look and a handback clean try again.
     */
    private static boolean closeAsk(obj_id self, int pid) throws InterruptedException
    {
        if (forceCloseSUIPage(pid) || !setSUIProperty(pid, sui.THIS, "gmBridgeProbe", "1"))
        {
            forgetAsk(self, pid);
            return true;
        }
        utils.setScriptVar(self, ASK + "." + pid + ".closing", 1);
        return false;
    }

    /**
     * Close every window of the question ask (null: every window of "ask"); answers their page ids, comma-separated
     * ("" for none). Into open, when given, go the ids of those still open (closeAsk).
     */
    private static String closeAsks(obj_id self, String ask, List<String> open) throws InterruptedException
    {
        List<String> closed = new ArrayList<>();
        for (int pid : askPids(self))
        {
            if (ask == null || ask.equals(utils.getStringScriptVar(self, ASK + "." + pid + ".id")))
            {
                if (!closeAsk(self, pid) && open != null)
                {
                    open.add(Integer.toString(pid));
                }
                closed.add(Integer.toString(pid));
            }
        }
        return String.join(",", closed);
    }

    /** A window's time is over: close it, if it is still open as that question (gmBridgeAnswer may have ended it). */
    public int gmBridgeAskEnd(obj_id self, dictionary params) throws InterruptedException
    {
        int pid = params.getInt("pageId");
        String ask = params.getString("ask");
        if (ask != null && ask.equals(utils.getStringScriptVar(self, ASK + "." + pid + ".id")))
        {
            closeAsk(self, pid);
        }
        return SCRIPT_CONTINUE;
    }

    /**
     * Queue a look at the lease of the player's windows (gmBridgeWindowLook), unless one is queued. The game's own list
     * of the player's queued messages says so (hasMessageTo); a message sent in this frame only joins that list at the
     * frame's end (MessageToQueue), so a marker set within the last second counts too. The marker alone is not trusted:
     * it survives a detach of the observer, which drops the look it stood for.
     */
    private static void startWindowLook(obj_id self) throws InterruptedException
    {
        int now = getGameTime();
        if (hasMessageTo(self, "gmBridgeWindowLook")
                || (utils.hasScriptVar(self, WINDOW_LOOK) && now - utils.getIntScriptVar(self, WINDOW_LOOK) <= 1))
        {
            return;
        }
        if (messageTo(self, "gmBridgeWindowLook", null, gm_bridge_lib.LEASE_LOOK, false))
        {
            utils.setScriptVar(self, WINDOW_LOOK, now);
        }
        else
        {
            utils.removeScriptVar(self, WINDOW_LOOK); // not queued: the next window, or bar, tries again
        }
    }

    /**
     * Every LEASE_LOOK seconds while the player has a window of "ask" or the countdown bar open that was opened under a
     * lease: a window whose lease is not the live lease (it ran out, was ended, handback mode ended it, or a new one
     * was taken since) is closed on the client and its record dropped. A bar that cannot be closed now (the client is
     * not connected) keeps its id and is looked at again.
     */
    public int gmBridgeWindowLook(obj_id self, dictionary params) throws InterruptedException
    {
        utils.removeScriptVar(self, WINDOW_LOOK);
        String live = gm_bridge_lib.leaseId();
        boolean again = false;
        for (int pid : askPids(self))
        {
            String stamp = utils.getStringScriptVar(self, ASK + "." + pid + ".lease");
            if (utils.hasScriptVar(self, ASK + "." + pid + ".closing"))
            {
                again |= !closeAsk(self, pid); // a close that failed before: once more
            }
            else if (stamp != null && !stamp.isEmpty())
            {
                if (stamp.equals(live))
                {
                    again = true;
                }
                else
                {
                    again |= !closeAsk(self, pid);
                }
            }
        }
        String timer = utils.getStringScriptVar(self, TIMER_LEASE);
        if (utils.hasScriptVar(self, TIMER_VAR) && timer != null && !timer.isEmpty())
        {
            again |= timer.equals(live) || closeTimer(self, -1) == null;
        }
        if (again)
        {
            startWindowLook(self);
        }
        return SCRIPT_CONTINUE;
    }

    /**
     * Close every window of the bridge's that has a lifetime: those of "ask" and the countdown bar (handback clean), and
     * drop the marker of a queued look (it would outlive a detach). Answers the page ids still open, comma-separated
     * ("" when all are closed or gone).
     */
    private static String closeWindows(obj_id self) throws InterruptedException
    {
        List<String> open = new ArrayList<>();
        closeAsks(self, null, open);
        if (utils.hasScriptVar(self, TIMER_VAR) && closeTimer(self, -1) == null)
        {
            open.add(Integer.toString(utils.getIntScriptVar(self, TIMER_VAR)));
        }
        utils.removeScriptVar(self, WINDOW_LOOK);
        return String.join(",", open);
    }

    /**
     * The player answered or closed a window of "ask": one "answer" event with the question's id,
     * and answer "yes", "no", "choice" (with index, from 0, and text), "text" (with text) or "closed".
     * Only a window still in its time (.ends, the game time compared as the game's delayed messages compare it, so
     * a click the end's message has not caught yet, late under load, is still too late) and under the lease it was
     * opened under (.lease non-empty and the live lease; the look may not have closed it yet) answers, and only once
     * for its question: the first answer forgets its window and closes every other window of the same question id
     * (the service may ask one question on two pages), before its one event. A click that does not answer forgets
     * its window, closes it, and writes nothing.
     */
    public int gmBridgeAnswer(obj_id self, dictionary params) throws InterruptedException
    {
        int pid = params.getInt("pageId");
        String var = ASK + "." + pid;
        if (!utils.hasScriptVar(self, var + ".id"))
        {
            return SCRIPT_CONTINUE;
        }
        if (utils.hasScriptVar(self, var + ".closing")
                || !utils.hasScriptVar(self, var + ".ends") || getGameTime() >= utils.getIntScriptVar(self, var + ".ends")
                || !gm_bridge_lib.leaseLive(utils.getStringScriptVar(self, var + ".lease")))
        {
            closeAsk(self, pid);
            return SCRIPT_CONTINUE;
        }
        String askId = utils.getStringScriptVar(self, var + ".id");
        String kind = utils.getStringScriptVar(self, var + ".kind");
        StringBuilder sb = new StringBuilder(",\"id\":").append(gm_bridge_lib.json(utils.getStringScriptVar(self, var + ".id")));
        sb.append(",\"player\":").append(gm_bridge_lib.json(getPlayerName(self)));
        sb.append(",\"oid\":").append(gm_bridge_lib.json(gm_bridge_lib.oidString(self)));
        sb.append(",\"kind\":").append(gm_bridge_lib.json(kind));
        String answer = "closed";
        if (sui.getIntButtonPressed(params) == sui.BP_OK)
        {
            if (kind.equals("yesno"))
            {
                String no = params.getString(sui.MSGBOX_BTN_REVERT + ".RevertWasPressed");
                answer = no != null && !no.isEmpty() ? "no" : "yes";
            }
            else if (kind.equals("list"))
            {
                String[] choices = utils.getStringArrayScriptVar(self, var + ".choices");
                int row = sui.getListboxSelectedRow(params);
                // OK with no row selected is no choice
                if (row >= 0 && row < choices.length)
                {
                    answer = "choice";
                    sb.append(",\"index\":").append(row).append(",\"text\":").append(gm_bridge_lib.json(choices[row]));
                }
            }
            else if (kind.equals("ok"))
            {
                answer = "yes";
            }
            else
            {
                String typed = sui.getInputBoxText(params);
                typed = typed == null ? "" : typed.trim();
                answer = "text";
                sb.append(",\"text\":").append(gm_bridge_lib.json(typed.length() > sui.MAX_INPUT_LENGTH ? typed.substring(0, sui.MAX_INPUT_LENGTH) : typed));
            }
        }
        forgetAsk(self, pid);
        closeAsks(self, askId, null); // its siblings: one question, one answer
        gm_bridge_lib.writeEvent("answer", sb.append(",\"answer\":").append(gm_bridge_lib.json(answer)).toString());
        return SCRIPT_CONTINUE;
    }

    /**
     * A waypoint in the player's datapad, with no quest. The game saves a datapad's waypoints with
     * the character, so it stays until it is removed, by this verb or by the player.
     *   add:    planet, x, z, name (1 to 60 characters), color (optional); the result's object
     *           is the waypoint's id
     *   remove: oid, which must be a waypoint in this player's datapad
     *   list:   the datapad's waypoints: id, planet, x, z and name
     */
    private static boolean doWaypoint(obj_id self, dictionary p, String[] detail, List<String> objects) throws InterruptedException
    {
        String action = gm_bridge_lib.str(p, "action");
        obj_id[] have = getWaypointsInDatapad(self);
        have = have == null ? new obj_id[0] : have;
        if (action.equals("list"))
        {
            StringBuilder sb = new StringBuilder("waypoints: " + have.length);
            for (obj_id w : have)
            {
                location at = getWaypointLocation(w);
                sb.append("\n").append(gm_bridge_lib.oidString(w)).append(' ').append(at.area).append(' ').append(Math.round(at.x)).append(' ').append(Math.round(at.z))
                        .append(' ').append(getWaypointName(w));
            }
            detail[0] = sb.toString();
            return true;
        }
        if (action.equals("remove"))
        {
            String oid = gm_bridge_lib.str(p, "oid");
            for (obj_id w : have)
            {
                if (gm_bridge_lib.oidString(w).equals(oid))
                {
                    destroyWaypointInDatapad(w, self);
                    objects.add(oid);
                    detail[0] = "waypoint removed";
                    return true;
                }
            }
            detail[0] = "oid: not a waypoint in this player's datapad";
            return false;
        }
        if (!action.equals("add"))
        {
            detail[0] = "action: add, remove or list";
            return false;
        }
        String planet = gm_bridge_lib.str(p, "planet");
        if (!java.util.Arrays.asList(CHRONICLE_PLANETS).contains(planet))
        {
            detail[0] = "planet: one of " + String.join(", ", CHRONICLE_PLANETS);
            return false;
        }
        if (gm_bridge_lib.str(p, "x").isEmpty() || gm_bridge_lib.str(p, "z").isEmpty())
        {
            detail[0] = "x and z: where on the planet's ground";
            return false;
        }
        String name = gm_bridge_lib.str(p, "name");
        if (name.isEmpty() || name.length() > 60)
        {
            detail[0] = "name: 1 to 60 characters";
            return false;
        }
        String color = gm_bridge_lib.str(p, "color");
        if (!color.isEmpty() && !java.util.Arrays.asList(WAYPOINT_COLORS).contains(color))
        {
            detail[0] = "color: one of " + String.join(", ", WAYPOINT_COLORS);
            return false;
        }
        int x = gm_bridge_lib.num(p, "x", 0, -8000, 8000);
        int z = gm_bridge_lib.num(p, "z", 0, -8000, 8000);
        obj_id w = createWaypointInDatapad(self, new location(x, 0.0f, z, planet));
        if (!isIdValid(w))
        {
            detail[0] = "the waypoint could not be created";
            return false;
        }
        setWaypointName(w, pgc_quests.useFilteredQuestText(name));
        if (!color.isEmpty())
        {
            setWaypointColor(w, color);
        }
        setWaypointActive(w, true);
        objects.add(gm_bridge_lib.oidString(w));
        detail[0] = "waypoint " + gm_bridge_lib.oidString(w) + " at " + planet + " " + x + " " + z;
        return true;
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
