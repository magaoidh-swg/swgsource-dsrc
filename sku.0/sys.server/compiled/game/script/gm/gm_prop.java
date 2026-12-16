package script.gm;

import script.*;
import script.library.*;

/**
 * GM bridge prop: an object the "prop" verb places for one player to find. Using or opening it writes a "prop"
 * event, shows its text, and completes the task of the chronicle it belongs to, when that task is the
 * one the player is on. It removes itself after it is found, or when its time runs out. Contract:
 * swg-gamemaster docs/design/gm-bridge-protocol.md.
 */
public class gm_prop extends script.base_script
{
    public gm_prop()
    {
    }

    public static final String VAR = "gm_prop";

    private static void event(obj_id self, String kind, obj_id who) throws InterruptedException
    {
        StringBuilder sb = new StringBuilder(",\"player\":").append(gm_bridge_lib.json(getStringObjVar(self, VAR + ".player")));
        sb.append(",\"oid\":").append(gm_bridge_lib.json(gm_bridge_lib.oidString(self)));
        sb.append(",\"kind\":").append(gm_bridge_lib.json(kind));
        sb.append(",\"name\":").append(gm_bridge_lib.json(getAssignedName(self)));
        if (isIdValid(who))
        {
            sb.append(",\"who\":").append(gm_bridge_lib.json(getPlayerName(who)));
        }
        if (hasObjVar(self, VAR + ".chronicle"))
        {
            sb.append(",\"chronicle\":").append(gm_bridge_lib.json(getStringObjVar(self, VAR + ".chronicle")));
        }
        gm_bridge_lib.writeEvent("prop", sb.toString());
    }

    public int OnAttach(obj_id self) throws InterruptedException
    {
        messageTo(self, "gmPropExpire", null, getIntObjVar(self, VAR + ".minutes") * 60, false);
        return SCRIPT_CONTINUE;
    }

    public int OnObjectMenuRequest(obj_id self, obj_id player, menu_info menuInfo) throws InterruptedException
    {
        menuInfo.addRootMenu(menu_info_types.ITEM_USE, new string_id("ui_radial", "item_use"));
        return SCRIPT_CONTINUE;
    }

    public int OnObjectMenuSelect(obj_id self, obj_id player, int item) throws InterruptedException
    {
        if (item == menu_info_types.ITEM_USE)
        {
            found(self, player);
        }
        return SCRIPT_CONTINUE;
    }

    /** A prop that is a container is found by opening it, which is what a player does with a crate. */
    public int OnAboutToOpenContainer(obj_id self, obj_id opener) throws InterruptedException
    {
        if (isIdValid(opener) && isPlayer(opener))
        {
            found(self, opener);
        }
        return SCRIPT_CONTINUE;
    }

    /** The task this prop completes is the one the player is on: complete it. False when it is not their turn for it. */
    private static boolean completeTask(obj_id self, obj_id player) throws InterruptedException
    {
        String want = getStringObjVar(self, VAR + ".chronicle");
        int task = getIntObjVar(self, VAR + ".task");
        obj_id[] active = pgc_quests.getActivateQuestHolocrons(player);
        for (obj_id h : active == null ? new obj_id[0] : active)
        {
            if (!gm_bridge_lib.oidString(h).equals(want) || hasObjVar(h, pgc_quests.PCG_QUEST_COMPLETE_OBJVAR))
            {
                continue;
            }
            int phase = getIntObjVar(h, pgc_quests.PCG_QUEST_CUR_QUEST_PHASE_OBJVAR);
            if (phase + 1 != task)
            {
                return false;
            }
            pgc_quests.setTaskComplete(h, pgc_quests.getPhaseObjVarString(phase), pgc_quests.getTaskObjVarString(0));
            messageTo(h, "gmChronicleLook", null, 1, false);
            return true;
        }
        return false;
    }

    private static void found(obj_id self, obj_id player) throws InterruptedException
    {
        if (hasObjVar(self, VAR + ".found"))
        {
            sendSystemMessage(player, "There is nothing more here.", "");
            return;
        }
        String owner = getStringObjVar(self, VAR + ".player");
        if (owner == null || !owner.equalsIgnoreCase(getPlayerName(player)))
        {
            sendSystemMessage(player, "This was left for someone else.", "");
            return;
        }
        if (hasObjVar(self, VAR + ".chronicle") && !completeTask(self, player))
        {
            sendSystemMessage(player, "Not yet. Something else comes first.", "");
            return;
        }
        setObjVar(self, VAR + ".found", true);
        String text = getStringObjVar(self, VAR + ".text");
        if (text != null && !text.isEmpty())
        {
            sendSystemMessage(player, text, "");
        }
        event(self, "found", player);
        messageTo(self, "gmPropGone", null, 8, false);
    }

    public int gmPropGone(obj_id self, dictionary params) throws InterruptedException
    {
        destroyObject(self);
        return SCRIPT_CONTINUE;
    }

    public int gmPropExpire(obj_id self, dictionary params) throws InterruptedException
    {
        if (!hasObjVar(self, VAR + ".found"))
        {
            event(self, "expired", null);
        }
        destroyObject(self);
        return SCRIPT_CONTINUE;
    }
}
