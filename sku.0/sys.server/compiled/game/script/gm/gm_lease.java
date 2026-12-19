package script.gm;

import script.*;
import script.library.*;

/**
 * GM bridge lease: attached to everything the bridge places in the world (actors, props, the
 * creatures of spawn, the objects and keepers of world and the characters a keeper spawns, lairs),
 * which carries the objvar gm_lease.id, the id of the bridge's lease it was placed under
 * (gm_bridge_lib.leasePlaced). Every LEASE_LOOK seconds it compares that with the live lease's id on
 * this game server: while they are the same it only looks again. Once they differ (the lease ran out,
 * was ended, or a new one was taken since) it removes its object: a creature is made invulnerable and
 * taken out of combat first, so that no script of the game puts the removal off for the fight; a
 * lair's creatures (poi.baseObject) within LAIR_RANGE get the same stamp and script and go with it;
 * a corpse goes with its loot. The look after a removal comes as before, so a removal the game
 * refused is tried again. Nothing is saved. Contract: swg-gamemaster docs/design/gm-bridge-protocol.md.
 */
public class gm_lease extends script.base_script
{
    public gm_lease()
    {
    }

    /** How far from a lair its creatures are looked for when it goes (metres). */
    public static final float LAIR_RANGE = 256.0f;

    public int OnAttach(obj_id self) throws InterruptedException
    {
        start(self);
        return SCRIPT_CONTINUE;
    }

    public int OnInitialize(obj_id self) throws InterruptedException
    {
        start(self);
        return SCRIPT_CONTINUE;
    }

    /** The first look; once for each game server the object is on (a second timer would only look twice). */
    private void start(obj_id self) throws InterruptedException
    {
        if (!utils.hasScriptVar(self, "gm_lease.looking"))
        {
            utils.setScriptVar(self, "gm_lease.looking", 1);
            messageTo(self, "gmLeaseLook", null, gm_bridge_lib.LEASE_LOOK, false);
        }
    }

    public int gmLeaseLook(obj_id self, dictionary params) throws InterruptedException
    {
        messageTo(self, "gmLeaseLook", null, gm_bridge_lib.LEASE_LOOK, false);
        String stamp = getStringObjVar(self, gm_bridge_lib.LEASE_STAMP);
        if (stamp == null || stamp.isEmpty() || !stamp.equals(gm_bridge_lib.leaseId()))
        {
            remove(self, stamp);
        }
        return SCRIPT_CONTINUE;
    }

    /*
     * What a lair's creatures pay (bridge 10, swg-gamemaster#566). The lair's own script (systems.npc_lair.npc_lair)
     * makes its building and creatures in these handlers of the lair object, which every script on it receives. On a
     * lair the bridge placed, each one queues a mark with no delay, after the game's handler of the same message has
     * made what it makes: everything within MARK_RANGE whose poi.baseObject is the lair, and a creature whose
     * npc_lair.target is such an object (the boss), is given the game's no-loot and no-experience marks
     * (gm_bridge_lib.payout), unless the lair was placed with loot=stock or xp=stock (gm_payout.*). They return
     * SCRIPT_CONTINUE, so the game's handlers run as before; on any other object they do nothing.
     */

    /** How far from a lair what it makes is looked for when it is marked (metres): it spawns within 25 m. */
    public static final float MARK_RANGE = 64.0f;

    public int makeSomeMobiles(obj_id self, dictionary params) throws InterruptedException
    {
        return markSoon(self);
    }

    public int spawnCreatures(obj_id self, dictionary params) throws InterruptedException
    {
        return markSoon(self);
    }

    public int doTheater(obj_id self, dictionary params) throws InterruptedException
    {
        return markSoon(self);
    }

    public int handleSpawnNextDefender(obj_id self, dictionary params) throws InterruptedException
    {
        return markSoon(self);
    }

    public int handleSpawnBossMonster(obj_id self, dictionary params) throws InterruptedException
    {
        return markSoon(self);
    }

    public int handleRespawnCreature(obj_id self, dictionary params) throws InterruptedException
    {
        return markSoon(self);
    }

    private int markSoon(obj_id self) throws InterruptedException
    {
        if (hasObjVar(self, "poi.script") && !(hasObjVar(self, gm_bridge_lib.PAYOUT_LOOT) && hasObjVar(self, gm_bridge_lib.PAYOUT_XP)))
        {
            messageTo(self, "gmLeaseMark", null, 0, false);
        }
        return SCRIPT_CONTINUE;
    }

    public int gmLeaseMark(obj_id self, dictionary params) throws InterruptedException
    {
        boolean loot = hasObjVar(self, gm_bridge_lib.PAYOUT_LOOT);
        boolean xp = hasObjVar(self, gm_bridge_lib.PAYOUT_XP);
        obj_id[] near = getObjectsInRange(getLocation(self), MARK_RANGE);
        for (obj_id o : near == null ? new obj_id[0] : near)
        {
            if (!isIdValid(o) || o.equals(self) || isPlayer(o))
            {
                continue;
            }
            obj_id base = hasObjVar(o, "poi.baseObject") ? getObjIdObjVar(o, "poi.baseObject") : null;
            obj_id target = base == null && hasObjVar(o, "npc_lair.target") ? getObjIdObjVar(o, "npc_lair.target") : null;
            if (self.equals(base) || (isIdValid(target) && hasObjVar(target, "poi.baseObject") && self.equals(getObjIdObjVar(target, "poi.baseObject"))))
            {
                gm_bridge_lib.payout(o, loot, xp);
            }
        }
        return SCRIPT_CONTINUE;
    }

    private static void remove(obj_id self, String stamp) throws InterruptedException
    {
        if (isMob(self))
        {
            setInvulnerable(self, true);
            stopCombat(self);
            setState(self, STATE_COMBAT, false);
        }
        else if (hasObjVar(self, "poi.script"))
        {
            obj_id[] near = getCreaturesInRange(getLocation(self), LAIR_RANGE);
            for (obj_id c : near == null ? new obj_id[0] : near)
            {
                if (isIdValid(c) && !isPlayer(c) && hasObjVar(c, "poi.baseObject") && self.equals(getObjIdObjVar(c, "poi.baseObject"))
                        && !hasScript(c, "gm.gm_lease"))
                {
                    setObjVar(c, gm_bridge_lib.LEASE_STAMP, stamp == null ? "" : stamp);
                    attachScript(c, "gm.gm_lease");
                    remove(c, stamp);
                }
            }
        }
        removePlanetaryMapLocation(self);
        destroyObject(self);
    }
}
