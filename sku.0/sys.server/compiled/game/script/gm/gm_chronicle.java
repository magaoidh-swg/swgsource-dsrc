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
        if (!hasObjVar(self, VAR + ".active"))
        {
            return;
        }
        boolean complete = hasObjVar(self, pgc_quests.PCG_QUEST_COMPLETE_OBJVAR);
        boolean running = inDevice(self);
        int told = getIntObjVar(self, VAR + ".told");
        int total = getIntObjVar(self, pgc_quests.PCG_QUEST_NUM_TASKS_OBJVAR);
        // the bridge writes one task to a phase, so the phase number is the number of tasks done
        int done = complete ? total : (running ? getIntObjVar(self, pgc_quests.PCG_QUEST_CUR_QUEST_PHASE_OBJVAR) : told);
        for (int n = told + 1; n <= done; ++n)
        {
            event(self, "task", n);
        }
        if (done > told)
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
