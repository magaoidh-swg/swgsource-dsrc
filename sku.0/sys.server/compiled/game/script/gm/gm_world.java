package script.gm;

import script.*;
import script.library.*;

/**
 * GM bridge world keeper: an unseen object placed by the "world" verb that keeps a few characters
 * standing or walking around its spot. It spawns them, puts back the ones that were defeated, and
 * takes them with it when it is removed. Nothing here is saved over a restart: the caller places
 * the keeper again. Contract: swg-gamemaster docs/design/gm-bridge-protocol.md.
 */
public class gm_world extends script.base_script
{
    public gm_world()
    {
    }

    public static final String VAR = "gm_world_keeper";
    // seconds between two looks at the characters it keeps
    public static final int LOOK = 30;

    public int OnAttach(obj_id self) throws InterruptedException
    {
        keep(self);
        messageTo(self, "gmWorldLook", null, LOOK, false);
        return SCRIPT_CONTINUE;
    }

    public int OnDestroy(obj_id self) throws InterruptedException
    {
        for (obj_id kid : kids(self))
        {
            if (isIdValid(kid) && exists(kid) && !isDead(kid))
            {
                destroyObject(kid);
            }
        }
        return SCRIPT_CONTINUE;
    }

    public int gmWorldLook(obj_id self, dictionary params) throws InterruptedException
    {
        keep(self);
        messageTo(self, "gmWorldLook", null, LOOK, false);
        return SCRIPT_CONTINUE;
    }

    /** The characters it keeps now, by slot; an empty slot is null. */
    public static obj_id[] kids(obj_id self) throws InterruptedException
    {
        int count = getIntObjVar(self, VAR + ".count");
        obj_id[] out = new obj_id[Math.max(0, count)];
        for (int i = 0; i < out.length; ++i)
        {
            out[i] = hasObjVar(self, VAR + ".kid." + i) ? getObjIdObjVar(self, VAR + ".kid." + i) : null;
        }
        return out;
    }

    /** Fill every slot whose character is missing; one that was defeated comes back after the respawn time. */
    private void keep(obj_id self) throws InterruptedException
    {
        // bridge 10: no character comes once the keeper's lease is not the live one (gm.gm_lease removes the keeper)
        String stamp = getStringObjVar(self, gm_bridge_lib.LEASE_STAMP);
        if (stamp == null || !stamp.equals(gm_bridge_lib.leaseId()))
        {
            return;
        }
        String mobile = getStringObjVar(self, VAR + ".mobile");
        String name = getStringObjVar(self, VAR + ".name");
        String mood = getStringObjVar(self, VAR + ".mood");
        String change = getStringObjVar(self, gm_bridge.WORLD_VAR);
        int count = getIntObjVar(self, VAR + ".count");
        int radius = getIntObjVar(self, VAR + ".radius");
        int level = getIntObjVar(self, VAR + ".level");
        int yaw = getIntObjVar(self, VAR + ".yaw");
        int respawn = getIntObjVar(self, VAR + ".respawn");
        boolean attackable = getIntObjVar(self, VAR + ".attackable") == 1;
        boolean wander = getIntObjVar(self, VAR + ".wander") == 1;
        boolean listens = getIntObjVar(self, VAR + ".listens") == 1;
        location center = getLocation(self);
        int now = getGameTime();
        for (int i = 0; i < count; ++i)
        {
            String slot = VAR + ".kid." + i;
            if (hasObjVar(self, slot))
            {
                obj_id kid = getObjIdObjVar(self, slot);
                if (isIdValid(kid) && exists(kid) && !isDead(kid))
                {
                    continue;
                }
                // gone: wait out the respawn time, counted from when it was first missed
                if (!hasObjVar(self, VAR + ".gone." + i))
                {
                    setObjVar(self, VAR + ".gone." + i, now);
                    continue;
                }
                if (now - getIntObjVar(self, VAR + ".gone." + i) < respawn)
                {
                    continue;
                }
            }
            location at = new location(center);
            if (radius > 0)
            {
                at = utils.getRandomAwayLocation(center, Math.min(2.0f, radius), (float)radius);
                at.y = getHeightAtLocation(at.x, at.z);
            }
            obj_id mob = level > 0 ? create.object(mobile, at, level) : create.object(mobile, at);
            // bridge 10: each character goes with the keeper's lease, or is not kept
            if (!isIdValid(mob) || gm_bridge_lib.leasePlaced(mob, stamp) != null)
            {
                if (isIdValid(mob))
                {
                    destroyObject(mob);
                }
                setObjVar(self, VAR + ".failed", 1);
                return;
            }
            setObjVar(mob, gm_bridge.WORLD_VAR, change);
            // bridge 10: marked as soon as it is made: no loot unless loot=stock, no experience with xp=none (gm_payout.*)
            gm_bridge_lib.payout(mob, hasObjVar(self, gm_bridge_lib.PAYOUT_NO_LOOT), hasObjVar(self, gm_bridge_lib.PAYOUT_NO_XP));
            if (name != null && !name.isEmpty())
            {
                setName(mob, pgc_quests.useFilteredQuestText(name));
            }
            if (!attackable)
            {
                setInvulnerable(mob, true);
            }
            ai_lib.setDefaultCalmBehavior(mob, wander ? ai_lib.BEHAVIOR_LOITER : ai_lib.BEHAVIOR_SENTINEL);
            if (!wander)
            {
                setYaw(mob, yaw);
            }
            if (mood != null && !mood.isEmpty())
            {
                ai_lib.setMood(mob, mood);
            }
            if (listens)
            {
                // an actor of the scene named after the change: it reports what players say near it
                setObjVar(mob, gm_actor.VAR + ".scene", change);
                attachScript(mob, "gm.gm_actor");
            }
            setObjVar(self, slot, mob);
            removeObjVar(self, VAR + ".gone." + i);
        }
    }
}
