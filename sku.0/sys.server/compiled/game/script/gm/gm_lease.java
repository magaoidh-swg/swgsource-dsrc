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
 * lair's creatures carry the lair's stamp and this script from their creation (gm.gm_lair), and any
 * of its creatures (poi.baseObject) within LAIR_RANGE without it get the same stamp and script and go with it;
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
