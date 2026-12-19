package script.gm;

import script.*;
import script.library.*;

/**
 * GM bridge lease: attached to everything the bridge places in the world (actors, props, the
 * creatures of spawn, the objects and keepers of world, lairs). While the service holds the bridge's
 * lease on this game server (gm_bridge_lib.leased, renewed with the "lease" verb) it only looks again
 * every LEASE_LOOK seconds. Once the lease has run out or was ended, it takes its object off the
 * planetary map and destroys it; a keeper (gm.gm_world) takes its characters with it, a lair its
 * creatures. So a stopped service leaves nothing standing. Nothing is saved. Contract: swg-gamemaster
 * docs/design/gm-bridge-protocol.md.
 */
public class gm_lease extends script.base_script
{
    public gm_lease()
    {
    }

    public int OnAttach(obj_id self) throws InterruptedException
    {
        messageTo(self, "gmLeaseLook", null, gm_bridge_lib.LEASE_LOOK, false);
        return SCRIPT_CONTINUE;
    }

    public int gmLeaseLook(obj_id self, dictionary params) throws InterruptedException
    {
        if (gm_bridge_lib.leased())
        {
            messageTo(self, "gmLeaseLook", null, gm_bridge_lib.LEASE_LOOK, false);
            return SCRIPT_CONTINUE;
        }
        removePlanetaryMapLocation(self);
        destroyObject(self);
        return SCRIPT_CONTINUE;
    }
}
