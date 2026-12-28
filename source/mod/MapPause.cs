// Unfolding the minimap or opening the settings pauses the game as the pause button does; putting them away, or
// resuming from the pause menu, puts everything back.
using System;
using Il2Cpp;
using MelonLoader;
using UnityEngine;

namespace ThorCompanion
{
    static class MapPause
    {
        public static bool Active { get; private set; } // paused, and the bottom screen is why
        static bool wasPaused;
        static float next;
        static bool failed;
        static bool armed = true; // both have been seen closed since the last pause

        public static void LateUpdate(MelonLogger.Instance log)
        {
            if (failed || Time.unscaledTime < next) return;
            next = Time.unscaledTime + 0.05f;
            try
            {
                var options = OptionsManager.Instance;
                var player = NewMovement.Instance;
                bool open = Settings.MapOpen();
                bool alive = options != null && !options.mainMenu && player != null && !player.dead;
                // resumed from the game's side: the map and the settings go away with the pause menu
                bool paused = options != null && options.paused;
                if (wasPaused && !paused && open) { Settings.MapFold(); armed = false; }
                else if (!open) armed = true;
                wasPaused = paused;
                if (Active)
                {
                    if (!alive || !options.paused) // resumed from the game's side, or the level is gone
                    {
                        Active = false;
                        if (!alive) Settings.MapFold();
                    }
                    else if (!open)
                    {
                        Active = false;
                        options.UnPause();
                    }
                }
                else if (open && armed && alive && !options.paused && Time.timeScale > 0.01f)
                {
                    armed = false;
                    options.Pause();
                    Active = options.paused;
                    log.Msg("Bottom screen open: game paused");
                }
            }
            catch (Exception e)
            {
                failed = true;
                Active = false;
                log.Warning("No pause for the map: " + e);
            }
        }

        public static void Cancel() => Active = false;
    }
}
