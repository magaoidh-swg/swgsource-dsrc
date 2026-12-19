package script.gm;

import script.*;
import script.library.*;

/**
 * GM bridge chronicle watcher: attached to each chronicle the "chronicle" verb starts. It reports how
 * the quest moves on as "chronicle" events: activated, task (each completed task, once), complete,
 * abandoned, destroyed. It observes what the game's own script (quest.task.pgc.quest_holocron) is
 * told and where the holocron is kept, and changes nothing. Contract: swg-gamemaster
 * docs/design/gm-bridge-protocol.md.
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

    private static void lookSoon(obj_id self) throws InterruptedException
    {
        messageTo(self, "gmChronicleLook", null, LOOK_DELAY, false);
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
        // runs before quest_holocron's handler (attached last), so the page's phase is still there (issue #313)
        int page = params.getInt("pageId");
        LIVE_LOG("gm_bridge", "ChroniclesMessageBoxCompleted page=" + page + " button=" + params.getString("buttonPressed")
                + " phase=" + utils.getStringScriptVar(self, pgc_quests.getPhaseStringVarName(page, "message_box"))
                + " task=" + utils.getStringScriptVar(self, pgc_quests.getTaskStringVarName(page, "message_box")) + " inDevice=" + inDevice(self));
        lookSoon(self);
        return SCRIPT_CONTINUE;
    }

    public int CheckPerformanceComplete(obj_id self, dictionary params) throws InterruptedException
    {
        lookSoon(self);
        return SCRIPT_CONTINUE;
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
