package script.gm;

import script.*;
import script.library.*;

/**
 * GM bridge chronicle watcher: attached to each chronicle the "chronicle" verb starts. It reports how
 * the quest moves on as "chronicle" events: activated, task (each completed task, once), complete,
 * abandoned, destroyed. It observes what the game's own script (quest.task.pgc.quest_holocron) is
 * told and where the holocron is kept, and changes nothing, except a perform task (bridge 10): it
 * times and completes that in place of the game's own handlers, which never complete one (below).
 * Contract: swg-gamemaster docs/design/gm-bridge-protocol.md.
 */
public class gm_chronicle extends script.base_script
{
    public gm_chronicle()
    {
    }

    public static final String VAR = "gm_chronicle";
    // seconds to wait before looking, so the game's own handling of the same moment has finished
    public static final int LOOK_DELAY = 1;

    private static void event(obj_id self, String kind, int task) throws InterruptedException
    {
        if (!gm_bridge_lib.leased())
        {
            return; // bridge 10: no observation without the service's lease on this game server
        }
        StringBuilder sb = new StringBuilder(",\"player\":").append(gm_bridge_lib.json(getStringObjVar(self, VAR + ".player")));
        sb.append(",\"oid\":").append(gm_bridge_lib.json(gm_bridge_lib.oidString(self)));
        sb.append(",\"kind\":").append(gm_bridge_lib.json(kind));
        sb.append(",\"title\":").append(gm_bridge_lib.json(pgc_quests.getQuestName(self)));
        if (task > 0)
        {
            sb.append(",\"task\":").append(task);
        }
        sb.append(",\"tasks\":").append(getIntObjVar(self, pgc_quests.PCG_QUEST_NUM_TASKS_OBJVAR));
        gm_bridge_lib.writeEvent("chronicle", sb.toString());
    }

    /** A look in a moment; bridge 10: none is queued without the lease (the first look with one reports what changed). */
    private static void lookSoon(obj_id self) throws InterruptedException
    {
        if (gm_bridge_lib.leased())
        {
            messageTo(self, "gmChronicleLook", null, LOOK_DELAY, false);
        }
    }

    private static boolean inDevice(obj_id self) throws InterruptedException
    {
        obj_id holder = getContainedBy(self);
        return isIdValid(holder) && pgc_quests.PGC_QUEST_CONTROL_DEVICE_TEMPLATE.equals(getTemplateName(holder));
    }

    /** Report what has changed since the last look: tasks completed, then the end. Each once. */
    private static void look(obj_id self) throws InterruptedException
    {
        // without the lease nothing is reported or marked told: the next look with one reports what changed
        if (!hasObjVar(self, VAR + ".active") || !gm_bridge_lib.leased())
        {
            return;
        }
        boolean complete = hasObjVar(self, pgc_quests.PCG_QUEST_COMPLETE_OBJVAR);
        boolean running = inDevice(self);
        // one bit per task already reported; tasks of one phase can finish in any order
        int told = getIntObjVar(self, VAR + ".told");
        int total = getIntObjVar(self, pgc_quests.PCG_QUEST_NUM_TASKS_OBJVAR);
        int done = told;
        if (complete)
        {
            done = (1 << total) - 1;
        }
        else if (running)
        {
            for (int n = 1; n <= total; ++n)
            {
                int[] place = gm_bridge_lib.chronicleTaskPlace(self, n);
                if (place != null && hasObjVar(self, pgc_quests.getPgcBaseObjVar(pgc_quests.getPhaseObjVarString(place[0]), pgc_quests.getTaskObjVarString(place[1])) + ".task_complete"))
                {
                    done |= 1 << (n - 1);
                }
            }
        }
        for (int n = 1; n <= total; ++n)
        {
            if ((done & (1 << (n - 1))) != 0 && (told & (1 << (n - 1))) == 0)
            {
                event(self, "task", n);
            }
        }
        if (done != told)
        {
            setObjVar(self, VAR + ".told", done);
        }
        if (complete || !running)
        {
            removeObjVar(self, VAR + ".active");
            event(self, complete ? "complete" : "abandoned", 0);
        }
    }

    public int handleQuestHolocronActivated(obj_id self, dictionary params) throws InterruptedException
    {
        setObjVar(self, VAR + ".active", true);
        setObjVar(self, VAR + ".told", 0);
        event(self, "activated", 0);
        messageTo(self, "gmChronicleShowOpen", null, 2, false);
        return SCRIPT_CONTINUE;
    }

    /** The game marks only a quest's first task as active in the journal. Mark every task of the first phase. */
    public int gmChronicleShowOpen(obj_id self, dictionary params) throws InterruptedException
    {
        String phase = pgc_quests.getPhaseObjVarString(0);
        for (int s = 1; s < pgc_quests.PGC_QUEST_MAX_NUM_TASKS_PER_PHASE; ++s)
        {
            String base = pgc_quests.getPgcBaseObjVar(phase, pgc_quests.getTaskObjVarString(s));
            if (!hasObjVar(self, base))
            {
                break;
            }
            if (!hasObjVar(self, base + ".task_complete"))
            {
                setPlayerQuestTaskStatus(self, getIntObjVar(self, base + ".task_index"), pgc_quests.PQ_TASK_ACTIVE);
            }
        }
        return SCRIPT_CONTINUE;
    }

    public int gmChronicleLook(obj_id self, dictionary params) throws InterruptedException
    {
        look(self);
        return SCRIPT_CONTINUE;
    }

    // The moments a task can complete on. The game's script handles each; this one looks afterwards.

    public int receiveCreditForKill(obj_id self, dictionary params) throws InterruptedException
    {
        lookSoon(self);
        return SCRIPT_CONTINUE;
    }

    public int recivedGcwCreditForKill(obj_id self, dictionary params) throws InterruptedException
    {
        lookSoon(self);
        return SCRIPT_CONTINUE;
    }

    public int handleCommMessageTaskCompletion(obj_id self, dictionary params) throws InterruptedException
    {
        lookSoon(self);
        return SCRIPT_CONTINUE;
    }

    public int ChroniclesMessageBoxCompleted(obj_id self, dictionary params) throws InterruptedException
    {
        if (!gm_bridge_lib.leased())
        {
            return SCRIPT_CONTINUE; // bridge 10: without the lease nothing is read, logged or queued; the game's handler runs
        }
        // runs before quest_holocron's handler (attached last), so the page's phase is still there (issue #313)
        int page = params.getInt("pageId");
        LIVE_LOG("gm_bridge", "ChroniclesMessageBoxCompleted page=" + page + " button=" + params.getString("buttonPressed")
                + " phase=" + utils.getStringScriptVar(self, pgc_quests.getPhaseStringVarName(page, "message_box"))
                + " task=" + utils.getStringScriptVar(self, pgc_quests.getTaskStringVarName(page, "message_box")) + " inDevice=" + inDevice(self));
        lookSoon(self);
        return SCRIPT_CONTINUE;
    }

    /*
     * Perform tasks (bridge 10, hello chroniclePerform=1). The game's own handlers on the holocron
     * (quest.task.pgc.quest_holocron startPerform and CheckPerformanceComplete) never complete one: the
     * check reads the played time of the holocron, which is no player, so the time left never runs out;
     * and an outdoor start reads the name of no cell. This script runs before them (attached last, so
     * first in the object's script list, before and after a reload) and does the same work right for the
     * quests the bridge starts, then returns SCRIPT_OVERRIDE so theirs does not run. A
     * CheckPerformanceComplete that is not one of this script's timers (they carry gmEnd) is left to the
     * game: SCRIPT_CONTINUE. The game's stopPerform still clears the two script variables, which ends a
     * performance's claim here too.
     */

    /** The scripts the game attaches while a character dances, plays music or juggles: perform types 1, 2, 3 (groundquests.PERFORM_*). */
    private static final String[] PERFORMING = { null, "systems.skills.performance.active_dance", "systems.skills.performance.active_music", "systems.skills.performance.active_juggle" };

    /** The kind of performance the player is giving now: 1 dance, 2 music, 3 juggling, 0 none. */
    private static int performingNow(obj_id player) throws InterruptedException
    {
        for (int kind = 1; kind < PERFORMING.length; ++kind)
        {
            if (hasScript(player, PERFORMING[kind]))
            {
                return kind;
            }
        }
        return 0;
    }

    /** Whether the player stands in a cell of that name; never outdoors. */
    private static boolean inCell(obj_id player, String cellName) throws InterruptedException
    {
        location at = getLocation(player);
        if (at == null || !isIdValid(at.cell) || cellName == null || cellName.isEmpty())
        {
            return false;
        }
        return cellName.equals(getCellName(at.cell));
    }

    private static void clearPerform(obj_id self, String base) throws InterruptedException
    {
        utils.removeScriptVar(self, base + ".performEndTime");
        utils.removeScriptVar(self, base + ".performCurrentlyPerforming");
    }

    /** Each open perform task of the current phase that this performance satisfies starts its clock. */
    public int startPerform(obj_id self, dictionary params) throws InterruptedException
    {
        obj_id player = pgc_quests.getQuestPlayer(self);
        if (!gm_bridge_lib.present(player, true))
        {
            return SCRIPT_OVERRIDE;
        }
        int kind = params == null ? 0 : params.getInt(groundquests.PERFORM_TYPE);
        int played = getPlayerPlayedTime(player);
        String phase = pgc_quests.getActivePhaseObjVarString(self);
        for (int s = 0; s < pgc_quests.PGC_QUEST_MAX_NUM_TASKS_PER_PHASE; ++s)
        {
            String task = pgc_quests.getTaskObjVarString(s);
            if (!pgc_quests.SAGA_PERFORM.equals(pgc_quests.getActiveTaskTaskType(self, phase, task)) || pgc_quests.isTaskComplete(self, phase, task))
            {
                continue;
            }
            String base = pgc_quests.getPgcBaseObjVar(phase, task);
            String[] relic = getCollectionSlotCategoryInfo(pgc_quests.getRelicName(self, phase, task));
            int want = pgc_quests.getIntPgcTaskData(self, base, "what", relic);
            if ((want != 0 && want != kind) || !inCell(player, pgc_quests.getStringPgcTaskData(self, base, "cell_name", relic)) || played < 0)
            {
                clearPerform(self, base);
                continue;
            }
            int duration = pgc_quests.getIntPgcTaskData(self, base, "duration", relic);
            if (duration <= 0)
            {
                duration = 10; // as the game's own handler
            }
            int end = played + duration;
            utils.setScriptVar(self, base + ".performEndTime", end);
            utils.setScriptVar(self, base + ".performCurrentlyPerforming", true);
            checkPerformLater(self, phase, task, end, duration);
        }
        return SCRIPT_OVERRIDE;
    }

    private static void checkPerformLater(obj_id self, String phase, String task, int end, int delay) throws InterruptedException
    {
        dictionary d = new dictionary();
        d.put("phaseString", phase);
        d.put("taskString", task);
        d.put("gmEnd", end);
        messageTo(self, "CheckPerformanceComplete", d, Math.max(1, delay), false);
    }

    /**
     * A perform task completes when its clock has run out by the player's played time, the task is still
     * open in the current phase, and the player is still giving that kind of performance in that cell. A
     * timer of an earlier start (the player stopped and began again) does nothing: the new start's timer decides.
     * Only this script's timers are handled here (SCRIPT_OVERRIDE); one without gmEnd is the game's and goes on to
     * the game's handler (SCRIPT_CONTINUE).
     */
    public int CheckPerformanceComplete(obj_id self, dictionary params) throws InterruptedException
    {
        if (params == null || !params.containsKey("gmEnd"))
        {
            // not one of this script's timers (checkPerformLater): the game's own, left to the game's handler
            lookSoon(self);
            return SCRIPT_CONTINUE;
        }
        String phase = params.getString("phaseString");
        String task = params.getString("taskString");
        if (phase == null || task == null || !phase.equals(pgc_quests.getActivePhaseObjVarString(self)) || pgc_quests.isTaskComplete(self, phase, task)
                || !pgc_quests.SAGA_PERFORM.equals(pgc_quests.getActiveTaskTaskType(self, phase, task)))
        {
            return SCRIPT_OVERRIDE;
        }
        String base = pgc_quests.getPgcBaseObjVar(phase, task);
        int end = params.getInt("gmEnd");
        if (!utils.hasScriptVar(self, base + ".performCurrentlyPerforming") || !utils.hasScriptVar(self, base + ".performEndTime")
                || utils.getIntScriptVar(self, base + ".performEndTime") != end)
        {
            return SCRIPT_OVERRIDE; // stopped, or a stale timer
        }
        obj_id player = pgc_quests.getQuestPlayer(self);
        String[] relic = getCollectionSlotCategoryInfo(pgc_quests.getRelicName(self, phase, task));
        int want = pgc_quests.getIntPgcTaskData(self, base, "what", relic);
        int kind = gm_bridge_lib.present(player, true) ? performingNow(player) : 0;
        if (kind == 0 || (want != 0 && want != kind) || !inCell(player, pgc_quests.getStringPgcTaskData(self, base, "cell_name", relic)))
        {
            clearPerform(self, base);
            return SCRIPT_OVERRIDE;
        }
        int played = getPlayerPlayedTime(player);
        if (played < 0 || end - played > 1)
        {
            checkPerformLater(self, phase, task, end, played < 0 ? 10 : end - played);
            return SCRIPT_OVERRIDE;
        }
        clearPerform(self, base);
        pgc_quests.setTaskComplete(self, phase, task);
        lookSoon(self);
        return SCRIPT_OVERRIDE;
    }

    public int OnCraftedPrototype(obj_id self, dictionary params) throws InterruptedException
    {
        lookSoon(self);
        return SCRIPT_CONTINUE;
    }

    public int pqOnArrivedAtLocation(obj_id self, dictionary params) throws InterruptedException
    {
        lookSoon(self);
        return SCRIPT_CONTINUE;
    }

    /** Completing and abandoning both move the holocron out of its device, back to the inventory. */
    public int OnTransferred(obj_id self, obj_id sourceContainer, obj_id destContainer, obj_id transferer) throws InterruptedException
    {
        lookSoon(self);
        return SCRIPT_CONTINUE;
    }

    public int OnDestroy(obj_id self) throws InterruptedException
    {
        if (hasObjVar(self, VAR + ".active"))
        {
            // removed while it was running (the bridge's abandon removes it at once)
            event(self, hasObjVar(self, pgc_quests.PCG_QUEST_COMPLETE_OBJVAR) ? "complete" : "abandoned", 0);
        }
        else if (!hasObjVar(self, VAR + ".told"))
        {
            event(self, "destroyed", 0);
        }
        return SCRIPT_CONTINUE;
    }
}
