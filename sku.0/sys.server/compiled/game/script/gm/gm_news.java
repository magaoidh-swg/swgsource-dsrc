package script.gm;

import script.*;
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
        if (stamp != null && !stamp.equals(utils.getStringScriptVar(self, VAR_SHOWN)))
        {
            utils.setScriptVar(self, VAR_SHOWN, stamp);
            // swg-gamemaster#395: the terminal's call-out for a fresh headline goes here, once a stamp (not built: unproven in the client)
        }
        // the game's own script would open a second window with its war headline
        return SCRIPT_OVERRIDE;
    }
}
