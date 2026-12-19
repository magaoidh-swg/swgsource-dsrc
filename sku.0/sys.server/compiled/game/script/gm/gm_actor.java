package script.gm;

import script.*;
import script.library.*;

/**
 * GM bridge actor: an NPC spawned by the "scene" verb. It reports what it senses as "scene" events
 * and carries out the "actor" verb's actions, sent as "gmActorDo". Contract: swg-gamemaster
 * docs/design/gm-bridge-protocol.md.
 */
public class gm_actor extends script.base_script
{
    public gm_actor()
    {
    }

    public static final String VAR = "gm_actor";
    public static final String VOLUME = "gmActorNear";
    public static final float NEAR_RANGE = 16.0f;
    public static final int TEXT_MAX = 400;
    // minimum seconds between two "heard" events from one actor
    public static final int HEARD_GAP = 1;
    // seconds after spawning in which near is reported once and left not at all (the volume settles)
    public static final int SETTLE = 10;

    private static void event(obj_id self, String kind, obj_id who, String text) throws InterruptedException
    {
        if (!gm_bridge_lib.leased())
        {
            return; // bridge 10: without the service's lease the actor reports nothing (gm.gm_lease removes it)
        }
        StringBuilder sb = new StringBuilder(",\"scene\":").append(gm_bridge_lib.json(getStringObjVar(self, VAR + ".scene")));
        sb.append(",\"actor\":").append(gm_bridge_lib.json(gm_bridge_lib.oidString(self)));
        sb.append(",\"kind\":").append(gm_bridge_lib.json(kind));
        if (isIdValid(who))
        {
            sb.append(",\"who\":").append(gm_bridge_lib.json(isPlayer(who) ? getPlayerName(who) : getName(who)));
            sb.append(",\"who_oid\":").append(gm_bridge_lib.json(gm_bridge_lib.oidString(who)));
        }
        if (text != null)
        {
            sb.append(",\"text\":").append(gm_bridge_lib.json(text.length() > TEXT_MAX ? text.substring(0, TEXT_MAX) : text));
        }
        gm_bridge_lib.writeEvent("scene", sb.toString());
    }

    public int OnAttach(obj_id self) throws InterruptedException
    {
        utils.setScriptVar(self, VAR + ".born", getGameTime());
        createTriggerVolume(VOLUME, NEAR_RANGE, true);
        return SCRIPT_CONTINUE;
    }

    public int OnHearSpeech(obj_id self, obj_id speaker, String text) throws InterruptedException
    {
        if (!isPlayer(speaker) || text == null || text.isEmpty())
        {
            return SCRIPT_CONTINUE;
        }
        int now = getGameTime();
        if (utils.hasScriptVar(self, VAR + ".heard") && now - utils.getIntScriptVar(self, VAR + ".heard") < HEARD_GAP)
        {
            return SCRIPT_CONTINUE;
        }
        utils.setScriptVar(self, VAR + ".heard", now);
        event(self, "heard", speaker, text);
        return SCRIPT_CONTINUE;
    }

    public int OnTriggerVolumeEntered(obj_id self, String volumeName, obj_id breacher) throws InterruptedException
    {
        if (VOLUME.equals(volumeName) && isPlayer(breacher))
        {
            String seen = VAR + ".near." + breacher;
            if (settling(self) && utils.hasScriptVar(self, seen))
            {
                return SCRIPT_CONTINUE;
            }
            utils.setScriptVar(self, seen, 1);
            event(self, "near", breacher, null);
            react(self, "near", breacher);
        }
        return SCRIPT_CONTINUE;
    }

    public int OnTriggerVolumeExited(obj_id self, String volumeName, obj_id breacher) throws InterruptedException
    {
        if (VOLUME.equals(volumeName) && isPlayer(breacher) && !settling(self))
        {
            event(self, "left", breacher, null);
        }
        return SCRIPT_CONTINUE;
    }

    private static boolean settling(obj_id self) throws InterruptedException
    {
        return utils.hasScriptVar(self, VAR + ".born") && getGameTime() - utils.getIntScriptVar(self, VAR + ".born") < SETTLE;
    }

    /**
     * One event per threshold: the first hit, half health, a quarter. A killing blow runs no reaction.
     * Bridge 10: that a threshold was reported and that its reaction ran are kept apart: a reaction held
     * for one character waits, at every later hit, until that character's hit runs it, once.
     */
    public int OnCreatureDamaged(obj_id self, obj_id attacker, obj_id weapon, int[] damage) throws InterruptedException
    {
        keepHold(self);
        int max = getMaxHealth(self);
        int pct = max > 0 ? getHealth(self) * 100 / max : 100;
        int stage = pct <= 25 ? 3 : pct <= 50 ? 2 : 1;
        int seen = utils.hasScriptVar(self, VAR + ".stage") ? utils.getIntScriptVar(self, VAR + ".stage") : 0;
        boolean lethal = getHealth(self) <= 0;
        String[] kinds = { "attacked", "half", "low" };
        if (stage > seen)
        {
            utils.setScriptVar(self, VAR + ".stage", stage);
            int total = 0;
            for (int d : damage == null ? new int[0] : damage)
            {
                total += d;
            }
            String numbers = "damage=" + total + " health=" + getHealth(self) + "/" + max + (lethal ? " lethal" : "");
            for (int s = seen + 1; s <= stage; ++s)
            {
                event(self, kinds[s - 1], attacker, numbers);
            }
        }
        for (int s = 1; s <= stage && !lethal; ++s)
        {
            if (!utils.hasScriptVar(self, VAR + ".ran." + kinds[s - 1]) && react(self, kinds[s - 1], attacker))
            {
                utils.setScriptVar(self, VAR + ".ran." + kinds[s - 1], 1);
            }
        }
        return SCRIPT_CONTINUE;
    }

    /** How far a target or the character of a reaction may be from the actor (metres). */
    public static final float REACH = 200.0f;
    /** Seconds between two looks of a held attack at the actor's hate list. */
    public static final int HOLD_LOOK = 2;

    /** Whether the actor may act on who now: a player, connected, in the world, on the actor's scene, within REACH. */
    private static boolean reachable(obj_id self, obj_id who) throws InterruptedException
    {
        if (!gm_bridge_lib.present(who, false))
        {
            return false;
        }
        location there = getLocation(who);
        location here = getLocation(self);
        float d = getDistance(self, who);
        return there != null && here != null && here.area != null && here.area.equals(there.area) && d >= 0.0f && d <= REACH;
    }

    /**
     * A held attack (bridge 10): the actor attacks the one character its reaction named and no one else for
     * as long as the fight lasts. Every hit and every HOLD_LOOK seconds, anyone else is taken off its hate
     * list; once the character is out of reach or the actor is out of combat, the hold ends, and when the
     * character went out of reach the actor stands down (as calm) and writes a "held" event.
     */
    private static void startHold(obj_id self, obj_id who) throws InterruptedException
    {
        utils.setScriptVar(self, VAR + ".hold", who);
        utils.setScriptVar(self, VAR + ".holds", utils.getIntScriptVar(self, VAR + ".holds") + 1);
        dictionary d = new dictionary();
        d.put("n", utils.getIntScriptVar(self, VAR + ".holds"));
        messageTo(self, "gmActorHold", d, HOLD_LOOK, false);
    }

    private static void endHold(obj_id self) throws InterruptedException
    {
        utils.removeScriptVar(self, VAR + ".hold");
    }

    /** Keep a held attack on its character; false once the hold has ended. */
    private static boolean keepHold(obj_id self) throws InterruptedException
    {
        if (!utils.hasScriptVar(self, VAR + ".hold"))
        {
            return false;
        }
        obj_id who = utils.getObjIdScriptVar(self, VAR + ".hold");
        if (!reachable(self, who))
        {
            endHold(self);
            stopCombat(self);
            clearHateList(self);
            setInvulnerable(self, true);
            event(self, "held", who, "attack: the character is out of reach; the actor stood down");
            return false;
        }
        obj_id[] hated = getHateList(self);
        for (obj_id h : hated == null ? new obj_id[0] : hated)
        {
            if (isIdValid(h) && !h.equals(who))
            {
                removeHateTarget(self, h);
            }
        }
        if (!ai_lib.isInCombat(self) && !isOnHateList(self, who))
        {
            endHold(self); // the fight is over
            return false;
        }
        if (isOnHateList(self, who))
        {
            forceHateTarget(self, who);
        }
        return true;
    }

    public int gmActorHold(obj_id self, dictionary params) throws InterruptedException
    {
        if (params.getInt("n") == utils.getIntScriptVar(self, VAR + ".holds") && keepHold(self))
        {
            messageTo(self, "gmActorHold", params, HOLD_LOOK, false);
        }
        return SCRIPT_CONTINUE;
    }

    public int OnIncapacitated(obj_id self, obj_id attacker) throws InterruptedException
    {
        defeated(self, attacker);
        return SCRIPT_CONTINUE;
    }

    public int OnDeath(obj_id self, obj_id killer, obj_id corpseId) throws InterruptedException
    {
        defeated(self, killer);
        return SCRIPT_CONTINUE;
    }

    private static void defeated(obj_id self, obj_id by) throws InterruptedException
    {
        if (utils.hasScriptVar(self, VAR + ".defeated"))
        {
            return;
        }
        utils.setScriptVar(self, VAR + ".defeated", 1);
        if (hasObjVar(self, VAR + ".react.defeated.say") && gm_bridge_lib.leased())
        {
            chat.chat(self, getStringObjVar(self, VAR + ".react.defeated.say"));
        }
        event(self, "defeated", by, null);
    }

    public int OnGiveItem(obj_id self, obj_id item, obj_id giver) throws InterruptedException
    {
        if (isPlayer(giver))
        {
            event(self, "gift", giver, getTemplateName(item));
        }
        return SCRIPT_CONTINUE;
    }

    public int OnSawEmote(obj_id self, obj_id performer, String emote) throws InterruptedException
    {
        if (isPlayer(performer) && getLookAtTarget(performer) == self)
        {
            event(self, "emote", performer, emote);
        }
        return SCRIPT_CONTINUE;
    }

    public int gmActorExpire(obj_id self, dictionary params) throws InterruptedException
    {
        event(self, "expired", null, null);
        destroyObject(self);
        return SCRIPT_CONTINUE;
    }

    /**
     * A reaction loaded in advance: say a line, then one action. Runs with no round trip to the agent.
     * Bridge 10: none without the service's lease, and a reaction set with "only" runs only for that one
     * character, checked here, when it fires, with that character a player in reach (see reachable); anyone
     * else, a pet or an NPC included, gets nothing, and one "held" event for each moment and each of them.
     * Whether it ran.
     */
    private static boolean react(obj_id self, String when, obj_id who) throws InterruptedException
    {
        String base = VAR + ".react." + when;
        if (!gm_bridge_lib.leased() || (!hasObjVar(self, base + ".say") && !hasObjVar(self, base + ".then")))
        {
            return false;
        }
        if (hasObjVar(self, base + ".only"))
        {
            String only = getStringObjVar(self, base + ".only");
            boolean named = only.equals(gm_bridge_lib.oidString(who));
            if (!named || !reachable(self, who))
            {
                String told = VAR + ".held." + when + "." + gm_bridge_lib.oidString(who);
                if (!utils.hasScriptVar(self, told))
                {
                    utils.setScriptVar(self, told, 1);
                    event(self, "held", who, when + (named ? ": the character is not a player in reach" : ": the reaction is only for " + only));
                }
                return false;
            }
        }
        String did = "";
        if (hasObjVar(self, base + ".say"))
        {
            String line = getStringObjVar(self, base + ".say");
            chat.chat(self, line);
            did = "said \"" + line + "\"";
        }
        if (hasObjVar(self, base + ".then"))
        {
            String[] detail = new String[1];
            String then = getStringObjVar(self, base + ".then");
            act(self, then, who, new dictionary(), detail);
            if (then.equals("attack") && hasObjVar(self, base + ".only"))
            {
                startHold(self, who); // the actor fights the named character and no one else
                detail[0] += ", only " + gm_bridge_lib.oidString(who);
            }
            did += (did.isEmpty() ? "" : "; ") + detail[0];
        }
        if (!did.isEmpty())
        {
            event(self, "reacted", who, when + ": " + did);
        }
        return true;
    }

    public int gmActorDo(obj_id self, dictionary p) throws InterruptedException
    {
        String id = p.getString("id");
        String[] detail = new String[1];
        boolean ok;
        try
        {
            obj_id target = p.containsKey("target_oid") ? getObjIdWithNull(Long.parseLong(p.getString("target_oid"))) : null;
            // bridge 10: checked again here, as the action runs (a player, connected, in the world, on this scene)
            if (isIdValid(target) && !reachable(self, target))
            {
                ok = false;
                detail[0] = "target is not a player in the world within 200 m of the actor";
            }
            else
            {
                ok = act(self, gm_bridge_lib.str(p, "do"), target, p, detail);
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
        gm_bridge_lib.writeResult(id, ok, null, detail[0], null);
        return SCRIPT_CONTINUE;
    }

    private static boolean needTarget(obj_id target, String[] detail)
    {
        if (isIdValid(target))
        {
            return true;
        }
        detail[0] = "this action needs target (an online player near the actor)";
        return false;
    }

    private static boolean act(obj_id self, String action, obj_id target, dictionary p, String[] detail) throws InterruptedException
    {
        String text = p.getString("text") == null ? "" : p.getString("text").trim();
        switch (action)
        {
            case "say":
                if (text.isEmpty() || text.length() > TEXT_MAX)
                {
                    detail[0] = "text: 1 to " + TEXT_MAX + " characters";
                    return false;
                }
                if (isIdValid(target))
                {
                    faceTo(self, target);
                }
                chat.chat(self, pgc_quests.useFilteredQuestText(text));
                detail[0] = "said";
                return true;
            case "emote":
                if (!text.matches("[a-z0-9_]{1,40}"))
                {
                    detail[0] = "text: an animation name ([a-z0-9_]{1,40})";
                    return false;
                }
                ai_lib.doAction(self, text);
                detail[0] = "animation " + text;
                return true;
            case "mood":
                if (!text.matches("[a-z0-9_]{1,40}"))
                {
                    detail[0] = "text: a mood name ([a-z0-9_]{1,40})";
                    return false;
                }
                ai_lib.setMood(self, text);
                detail[0] = "mood " + text;
                return true;
            case "name":
                if (text.isEmpty() || text.length() > 40)
                {
                    detail[0] = "text: 1 to 40 characters";
                    return false;
                }
                setName(self, pgc_quests.useFilteredQuestText(text));
                detail[0] = "named";
                return true;
            case "move":
            {
                location to = isIdValid(target) ? getLocation(target) : getLocation(self);
                if (!isIdValid(target))
                {
                    to.x += gm_bridge_lib.num(p, "dx", 0, -100, 100);
                    to.z += gm_bridge_lib.num(p, "dz", 0, -100, 100);
                }
                ai_lib.aiStopFollowing(self);
                if (gm_bridge_lib.str(p, "run").equals("1"))
                {
                    setMovementRun(self);
                }
                else
                {
                    setMovementWalk(self);
                }
                vector destination = new vector(to.x, to.y, to.z);
                if (isIdValid(to.cell))
                {
                    destination = getTransform_o2w(to.cell).rotateTranslate_l2p(destination);
                }
                pathTo(self, to);
                detail[0] = "moving to " + (int)destination.x + " " + (int)destination.z;
                return true;
            }
            case "follow":
                if (!needTarget(target, detail))
                {
                    return false;
                }
                ai_lib.aiFollow(self, target);
                detail[0] = "following";
                return true;
            case "stay":
                ai_lib.aiStopFollowing(self);
                stop(self);
                detail[0] = "staying";
                return true;
            case "face":
                if (!needTarget(target, detail))
                {
                    return false;
                }
                faceTo(self, target);
                detail[0] = "facing";
                return true;
            case "attack":
                if (!needTarget(target, detail))
                {
                    return false;
                }
                if (!reachable(self, target))
                {
                    detail[0] = "not attacking: the target is not a player in the world within 200 m of the actor";
                    return false;
                }
                endHold(self); // an attack replaces a held one; a reaction's own attack holds again
                setInvulnerable(self, false);
                ai_lib.aiStopFollowing(self);
                startCombat(self, target);
                addHate(self, target, 1000.0f);
                detail[0] = "attacking";
                return true;
            case "calm":
                endHold(self);
                stopCombat(self);
                clearHateList(self);
                setInvulnerable(self, true);
                detail[0] = "stood down, cannot be attacked";
                return true;
            case "flee":
            {
                endHold(self);
                stopCombat(self);
                clearHateList(self);
                setInvulnerable(self, true);
                setMovementRun(self);
                if (isIdValid(target))
                {
                    flee(self, target, 60.0f, 90.0f);
                }
                else
                {
                    location away = utils.getRandomAwayLocation(getLocation(self), 60.0f, 90.0f);
                    pathTo(self, away);
                }
                messageTo(self, "gmActorExpire", null, 20, false);
                detail[0] = "fleeing, gone in 20 s";
                return true;
            }
            case "react":
            {
                String when = gm_bridge_lib.str(p, "when");
                String then = gm_bridge_lib.str(p, "then");
                if (!when.matches("near|attacked|half|low|defeated"))
                {
                    detail[0] = "when: near, attacked, half, low or defeated";
                    return false;
                }
                if (!then.isEmpty() && (when.equals("defeated") || !then.matches("attack|calm|flee|leave")))
                {
                    detail[0] = "then: attack, calm, flee or leave (none for defeated)";
                    return false;
                }
                if (text.length() > TEXT_MAX || (text.isEmpty() && then.isEmpty()))
                {
                    detail[0] = "give text (up to " + TEXT_MAX + " characters), then, or both";
                    return false;
                }
                // the one character the reaction may act on, resolved by gm.gm_bridge from "only" (bridge 10)
                String only = gm_bridge_lib.str(p, "only_oid");
                if (!only.isEmpty() && when.equals("defeated"))
                {
                    detail[0] = "only: for near, attacked, half or low (defeated runs no action)";
                    return false;
                }
                if (only.isEmpty() && then.equals("attack"))
                {
                    detail[0] = "then=attack needs only: the one character the reaction may attack";
                    return false;
                }
                String base = VAR + ".react." + when;
                removeObjVar(self, base);
                // a reaction set again may run again, and tells again whom it held back
                utils.removeScriptVar(self, VAR + ".ran." + when);
                utils.removeScriptVarTree(self, VAR + ".held." + when);
                if (!only.isEmpty())
                {
                    setObjVar(self, base + ".only", only);
                }
                if (!text.isEmpty())
                {
                    setObjVar(self, base + ".say", pgc_quests.useFilteredQuestText(text));
                }
                if (!then.isEmpty())
                {
                    setObjVar(self, base + ".then", then);
                }
                detail[0] = "reaction set for " + when + (only.isEmpty() ? "" : ", only for " + only);
                return true;
            }
            case "leave":
                detail[0] = "left";
                event(self, "left_scene", null, null);
                destroyObject(self);
                return true;
            default:
                detail[0] = "do: say, emote, mood, name, move, follow, stay, face, attack, calm, flee, react or leave";
                return false;
        }
    }
}
