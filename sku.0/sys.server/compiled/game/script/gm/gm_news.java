package script.gm;

import script.*;
import script.library.gm_bridge_lib;
import script.library.sui;
import script.library.utils;

/**
 * The server's news on a NewsNet terminal. Listed last in the terminal template's scripts: the
 * script attached last gets a trigger first (obj_id.attachScript puts it at the front), so this
 * gets "Read Headline" before systems.gcw.newsnet_terminal does. When the game master has sent
 * this planet an edition (the bridge verb "news"), it shows that and the trigger ends here. When
 * there is none, or its time is over, the game's own war headline is shown as before. The edition
 * is kept in script variables on the planet object: in memory, on this game server, gone with a
 * restart. The game master sends it again, each time with a new time limit (ttl), so a game master
 * that stops sending leaves the game's own headline behind. The bridge keeps the title and the text
 * already passed through the game's text filter. When this game server has no planet object for the
 * scene, there is no edition and the game's own headline is shown. Contract: swg-gamemaster
 * docs/design/gm-bridge-protocol.md.
 */
public class gm_news extends script.base_script
{
    public gm_news()
    {
    }

    /** Script variables on the planet object: the edition's text, and the window's title. */
    public static final String VAR_TEXT = "gm_news.text";
    public static final String VAR_TITLE = "gm_news.title";
    /** Script variable on the planet object: the calendar time (seconds) the edition ends at. */
    public static final String VAR_UNTIL = "gm_news.until";
    /** Script variable on the planet object: the newest headline's mark, as the game master sent it. */
    public static final String VAR_STAMP = "gm_news.stamp";
    /** Script variable on a terminal: the mark of the newest headline this terminal has shown. */
    public static final String VAR_SHOWN = "gm_news.shown";
    /**
     * Script variable on a player (bridge 10): the stamps a terminal has called out to them or whose headline they read,
     * oldest first, separated by commas (a stamp has none), at most HEARD_MAX: one heard on another planet is not
     * called out again while it is still current. Memory only, gone with the session.
     */
    public static final String VAR_HEARD = "gm_news.heard";
    public static final int HEARD_MAX = 8;
    /** The terminal's call-out reaches players this near (a trigger volume of the terminal's own). */
    public static final String VOLUME = "gmNewsNear";
    public static final float NEAR_RANGE = 20.0f;

    public int OnInitialize(obj_id self) throws InterruptedException
    {
        createTriggerVolume(VOLUME, NEAR_RANGE, true);
        return SCRIPT_CONTINUE;
    }

    public int OnAttach(obj_id self) throws InterruptedException
    {
        createTriggerVolume(VOLUME, NEAR_RANGE, true);
        return SCRIPT_CONTINUE;
    }

    /**
     * The terminal's call-out for a fresh headline (bridge 10, swg-gamemaster#395): a player who comes near
     * a NewsNet terminal while the planet's edition is not over and carries a stamp this player has not
     * heard yet reads, in the chat box, "NewsNet: <title>" (the title the bridge passed through the game's
     * text filter). Once a player for each stamp, whichever terminal: the same text sent again keeps its
     * stamp. Nothing without the service's lease. The game's own bark (chat from the terminal) cannot be
     * used: a terminal has no command queue, so its spatial chat is dropped.
     */
    public int OnTriggerVolumeEntered(obj_id self, String volumeName, obj_id breacher) throws InterruptedException
    {
        if (!VOLUME.equals(volumeName) || !gm_bridge_lib.leased() || !gm_bridge_lib.present(breacher, false))
        {
            return SCRIPT_CONTINUE;
        }
        obj_id planet = getPlanetByName(getCurrentSceneName());
        if (!showing(planet, getCalendarTime()))
        {
            return SCRIPT_CONTINUE;
        }
        String stamp = utils.getStringScriptVar(planet, VAR_STAMP);
        if (stamp == null || stamp.isEmpty() || heard(breacher, stamp))
        {
            return SCRIPT_CONTINUE;
        }
        hear(breacher, stamp);
        String title = utils.getStringScriptVar(planet, VAR_TITLE);
        sendSystemMessage(breacher, title == null || title.isEmpty() ? "NewsNet has a new headline." : "NewsNet: " + title, "");
        return SCRIPT_CONTINUE;
    }

    /** Whether the player has heard this stamp (VAR_HEARD). */
    private static boolean heard(obj_id player, String stamp) throws InterruptedException
    {
        String kept = utils.getStringScriptVar(player, VAR_HEARD);
        return kept != null && ("," + kept + ",").contains("," + stamp + ",");
    }

    /** Keep a stamp as heard: last in the list, the oldest dropped past HEARD_MAX. */
    private static void hear(obj_id player, String stamp) throws InterruptedException
    {
        String kept = utils.getStringScriptVar(player, VAR_HEARD);
        java.util.List<String> stamps = new java.util.ArrayList<>();
        for (String one : kept == null || kept.isEmpty() ? new String[0] : kept.split(","))
        {
            if (!one.equals(stamp))
            {
                stamps.add(one);
            }
        }
        stamps.add(stamp);
        while (stamps.size() > HEARD_MAX)
        {
            stamps.remove(0);
        }
        utils.setScriptVar(player, VAR_HEARD, String.join(",", stamps));
    }

    /** Whether the planet (a valid object) has an edition whose time is not over at now (calendar seconds). */
    public static boolean showing(obj_id planet, int now) throws InterruptedException
    {
        return isIdValid(planet) && utils.hasScriptVar(planet, VAR_TEXT) && utils.getIntScriptVar(planet, VAR_UNTIL) > now;
    }

    public int OnObjectMenuSelect(obj_id self, obj_id player, int item) throws InterruptedException
    {
        obj_id planet = getPlanetByName(getCurrentSceneName());
        if (item != menu_info_types.ITEM_USE || !showing(planet, getCalendarTime()))
        {
            return SCRIPT_CONTINUE;
        }
        sui.msgbox(player, player, utils.getStringScriptVar(planet, VAR_TEXT), sui.OK_ONLY, utils.getStringScriptVar(planet, VAR_TITLE), "noHandler");
        String stamp = utils.getStringScriptVar(planet, VAR_STAMP);
        // bridge 10: without the service's lease nothing is written (the edition still shows until its time is over)
        boolean leased = gm_bridge_lib.leased();
        if (leased && stamp != null && !stamp.equals(utils.getStringScriptVar(self, VAR_SHOWN)))
        {
            utils.setScriptVar(self, VAR_SHOWN, stamp);
        }
        // a player who read the headline needs no call-out for it
        if (leased && stamp != null && !stamp.isEmpty() && !heard(player, stamp))
        {
            hear(player, stamp);
        }
        // the game's own script would open a second window with its war headline
        return SCRIPT_OVERRIDE;
    }
}
