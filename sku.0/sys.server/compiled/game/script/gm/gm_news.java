package script.gm;

import script.*;
import script.library.sui;
import script.library.utils;

/**
 * The server's news on a NewsNet terminal. Listed last in the terminal template's scripts: the
 * script attached last gets a trigger first (obj_id.attachScript puts it at the front), so this
 * gets "Read Headline" before systems.gcw.newsnet_terminal does. When the game master has sent
 * this planet an edition (the bridge verb "news"), it shows that and the trigger ends here. When
 * there is none, the game's own war headline is shown as before. The edition is kept in script
 * variables on the planet object: in memory, on this game server, gone with a restart. The game
 * master sends it again. Contract: swg-gamemaster docs/design/gm-bridge-protocol.md.
 */
public class gm_news extends script.base_script
{
    public gm_news()
    {
    }

    /** Script variables on the planet object: the edition's text, and the window's title. */
    public static final String VAR_TEXT = "gm_news.text";
    public static final String VAR_TITLE = "gm_news.title";

    public int OnObjectMenuSelect(obj_id self, obj_id player, int item) throws InterruptedException
    {
        obj_id planet = getPlanetByName(getCurrentSceneName());
        if (item != menu_info_types.ITEM_USE || !utils.hasScriptVar(planet, VAR_TEXT))
        {
            return SCRIPT_CONTINUE;
        }
        sui.msgbox(player, player, utils.getStringScriptVar(planet, VAR_TEXT), sui.OK_ONLY, utils.getStringScriptVar(planet, VAR_TITLE), "noHandler");
        // the game's own script would open a second window with its war headline
        return SCRIPT_OVERRIDE;
    }
}
