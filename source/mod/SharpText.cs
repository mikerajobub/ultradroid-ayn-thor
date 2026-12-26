// The game shrinks its picture before showing it, which makes the small print on the in-level computers and the
// end-of-level scoreboard hard to read. While one of those is up the picture is drawn at full size; afterwards
// the player's own setting comes back. The saved setting is never changed.
using System;
using Il2Cpp;
using MelonLoader;
using UnityEngine;

namespace ThorCompanion
{
    static class SharpText
    {
        // The computer stops counting as in use whenever you look or step slightly off it, so stay sharp for a
        // moment after that; otherwise the picture flickers between the two sizes.
        const float HoldSeconds = 1.5f;
        static float next, sharpValue, lastRead;
        static bool sharp, failed;

        public static void Update(MelonLogger.Instance log)
        {
            if (failed || Time.unscaledTime < next) return;
            next = Time.unscaledTime + 0.25f;
            try
            {
                var picture = PostProcessV2_Handler.Instance;
                if (picture == null) { sharp = false; return; }
                bool wanted = Reading();
                if (wanted) lastRead = Time.unscaledTime;
                // Also re-applied if the game puts its own value back while the screen is still being read.
                if (wanted && (!sharp || picture.downscaleResolution != sharpValue))
                {
                    float before = picture.downscaleResolution;
                    picture.SetPixelization(0);
                    sharpValue = picture.downscaleResolution;
                    sharp = true;
                    log.Msg($"Sharp text on: picture size {before} -> {sharpValue}");
                }
                else if (!wanted && sharp && Time.unscaledTime - lastRead >= HoldSeconds)
                {
                    picture.SetPixelization(PrefsManager.Instance.GetInt("pixelization", 0));
                    sharp = false;
                    log.Msg($"Sharp text off: picture size back to {picture.downscaleResolution}");
                }
            }
            catch (Exception e) { failed = true; log.Warning("Could not sharpen the text: " + e); }
        }

        static bool Reading()
        {
            // Only switched-on objects are found, so this is true once the scoreboard is actually up.
            if (UnityEngine.Object.FindObjectsOfType<FinalRank>().Length > 0) return true;
            foreach (var computer in UnityEngine.Object.FindObjectsOfType<ShopZone>())
                if (computer != null && computer.inUse) return true;
            return false;
        }
    }
}
