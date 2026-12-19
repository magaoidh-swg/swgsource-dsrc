package script.gm;

import script.*;
import script.library.*;

/**
 * GM bridge (bridge 10, swg-gamemaster#566): the game's lair script, systems.npc_lair.npc_lair, for a lair the
 * bridge's "lair" verb places. The verb names this class in the lair's objvar poi.script, and the game's own launcher
 * (theme_park.poi.launch, launchPoi) attaches whatever that objvar names, so this script runs in place of the stock
 * one on that lair only. It is the stock script in every handler; it adds only what happens at the moment the lair
 * makes something, before the handler that made it goes on:
 *  - spawnMobile, through which the stock script makes every creature of the lair's first wave, its later waves, its
 *    defenders and its respawns: nothing is made while the lair's lease stamp is not the live lease's (the stock
 *    callers check what it returns); the creature it returns is marked (gm_bridge_lib.payout) and stamped with the
 *    lair's lease (gm.gm_lease) at once, so it goes with the lease on its own, and a creature whose stamp or script
 *    cannot be put on it is destroyed at once and logged (gm_bridge_lib.lairCreature: fail closed);
 *  - handleSpawnBossMonster: the stock handler, making no boss while the stamp is not live, with the mark and the stamp
 *    between each boss's creation and the startCombat it is given; a boss that fails them is destroyed, never fights;
 *  - setHpAndXpValues, which the stock script calls on the lair's objective (the building or object players destroy)
 *    as soon as it is made: with xp=none the objective gets combat.zeroXP too, since its destruction pays combat
 *    experience through the same check (systems.combat.credit_for_kills, xp.assessCombatResults). It never gets the
 *    no-loot mark: it is not a creature and leaves no corpse.
 * Nothing is marked by distance. What to mark is read from the lair (gm_bridge_lib.PAYOUT_NO_LOOT, PAYOUT_NO_XP).
 * Never attached by hand: the bridge's lair gets it from the game's launcher.
 */
public class gm_lair extends script.systems.npc_lair.npc_lair
{
    public gm_lair()
    {
    }

    /** The stock method, then the creature it made is marked and stamped. Every other spawnMobile comes here. */
    public obj_id spawnMobile(String name, obj_id target, int level, boolean randomLoc) throws InterruptedException
    {
        obj_id lair = getSelf();
        if (!live(lair))
        {
            return null; // the lease this lair was placed under is over: it makes nothing more, and goes at its next look
        }
        obj_id mobile = super.spawnMobile(name, target, level, randomLoc);
        return made(lair, mobile) ? mobile : null;
    }

    /** The stock method, then the objective gets combat.zeroXP when the lair was placed with xp=none. */
    public void setHpAndXpValues(obj_id poiBaseObject, obj_id target) throws InterruptedException
    {
        super.setHpAndXpValues(poiBaseObject, target);
        if (isIdValid(poiBaseObject) && isIdValid(target) && hasObjVar(poiBaseObject, gm_bridge_lib.PAYOUT_NO_XP) && !hasObjVar(target, gm_bridge_lib.ZERO_XP))
        {
            setObjVar(target, gm_bridge_lib.ZERO_XP, 1);
        }
    }

    /**
     * The stock handler (systems.npc_lair.npc_lair handleSpawnBossMonster, sent by systems.npc_lair.lair_destruct when
     * the objective is nearly destroyed) line for line, but each boss is marked and stamped as soon as it exists,
     * before it is stopped floating and before it is set on a player. A boss that could not be created is skipped,
     * where the stock handler would set objvars on nothing.
     */
    public int handleSpawnBossMonster(obj_id self, dictionary params) throws InterruptedException
    {
        String lairType = getStringObjVar(self, "spawning.lairType");
        if (lairType == null)
        {
            return SCRIPT_CONTINUE;
        }
        String lairDatatable = "datatables/npc_lair/" + lairType + ".iff";
        if (!dataTableHasColumn(lairDatatable, "bossMonster"))
        {
            return SCRIPT_CONTINUE;
        }
        String[] bossMonsters = dataTableGetStringColumnNoDefaults(lairDatatable, "bossMonster");
        if (bossMonsters == null || bossMonsters.length < 1)
        {
            return SCRIPT_CONTINUE;
        }
        if (!live(self))
        {
            return SCRIPT_CONTINUE; // no boss under a lease that is over
        }
        location spawnLoc = getLocation(self);
        obj_id target = params.getObjId("npc_lair");
        int lairLevel = getIntObjVar(self, "spawning.intDifficultyLevel");
        for (String bossMonster : bossMonsters)
        {
            int baseLevel = utils.dataTableGetInt(CREATURE_TABLE, bossMonster, "BaseLevel");
            obj_id mobile = baseLevel < lairLevel ? create.object(bossMonster, spawnLoc, lairLevel) : create.object(bossMonster, spawnLoc);
            if (!made(self, mobile))
            {
                continue; // not created, or destroyed at once: it never fights
            }
            setObjVar(mobile, "npc_lair.target", target);
            stopFloating(mobile);
            obj_id[] enemies = getPlayerCreaturesInRange(self, 65.0f);
            if (enemies != null && enemies.length > 0)
            {
                obj_id victim = enemies[rand(0, (enemies.length - 1))];
                startCombat(mobile, victim);
            }
        }
        return SCRIPT_CONTINUE;
    }

    /** Whether the lease this lair was placed under is the live one: only then does it make a creature. */
    private static boolean live(obj_id lair) throws InterruptedException
    {
        return isIdValid(lair) && hasObjVar(lair, gm_bridge_lib.LEASE_STAMP) && gm_bridge_lib.leaseLive(getStringObjVar(lair, gm_bridge_lib.LEASE_STAMP));
    }

    /**
     * A creature the lair just made: the payout marks the lair asks for, and the lair's lease stamp with gm.gm_lease.
     * False when it was not made, or failed them and was destroyed at once (gm_bridge_lib.lairCreature).
     */
    private static boolean made(obj_id lair, obj_id mobile) throws InterruptedException
    {
        if (!isIdValid(lair) || !isIdValid(mobile))
        {
            return false;
        }
        String stamp = hasObjVar(lair, gm_bridge_lib.LEASE_STAMP) ? getStringObjVar(lair, gm_bridge_lib.LEASE_STAMP) : null;
        return gm_bridge_lib.lairCreature(lair, mobile, stamp, hasObjVar(lair, gm_bridge_lib.PAYOUT_NO_LOOT), hasObjVar(lair, gm_bridge_lib.PAYOUT_NO_XP));
    }
}
