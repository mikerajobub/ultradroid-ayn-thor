// A double press of the top button holds the weapon wheel open with no button down: push a stick toward a weapon
// and let go to take it. The game's own wheel closes as soon as the button is released, so it is stood in for
// while held open. Walking is paused while the wheel is up, since the left stick is choosing.
using System;
using HarmonyLib;
using Il2Cpp;
using MelonLoader;
using UnityEngine;
using UnityEngine.InputSystem;

namespace ThorCompanion
{
    static class WheelControl
    {
        const float DoublePress = 0.35f;  // seconds between presses that count as a double press
        const float Pushed = 0.6f;        // a stick this far out points at a weapon
        const float Rested = 0.25f;       // and this near the middle has been let go

        static bool wasDown, latched, armed, walkingPaused, failed;
        static float lastPress = -1f;
        static int chosen = -1;

        public static void Update(MelonLogger.Instance log)
        {
            if (failed) return;
            try
            {
                var pad = Gamepad.current;
                bool down = pad != null && pad.buttonNorth.isPressed;
                bool pressed = down && !wasDown;
                wasDown = down;
                if (!pressed && !down && !latched && !walkingPaused) return;

                var wheel = WeaponWheel.Instance;
                bool open = wheel != null && wheel.gameObject.activeSelf;
                if (latched && !open) latched = false; // the game closed it
                if (pressed)
                {
                    float now = Time.unscaledTime;
                    if (latched)
                    {
                        Close(wheel); // a third press backs out
                        open = false;
                        lastPress = -1f;
                    }
                    else if (lastPress >= 0f && now - lastPress < DoublePress && CanUse(wheel))
                    {
                        wheel.gameObject.SetActive(true);
                        wheel.Show();
                        Highlight(wheel, -1);
                        latched = true;
                        armed = false; // a stick already pushed, from walking, chooses nothing
                        chosen = -1;
                        open = true;
                        lastPress = -1f;
                        log.Msg("Weapon wheel held open");
                    }
                    else lastPress = now;
                }
                PauseWalking(open);
            }
            catch (Exception e)
            {
                failed = true;
                latched = false;
                PauseWalking(false);
                log.Warning("Weapon wheel additions stopped: " + e);
            }
        }

        // Runs in place of the game's wheel update while held open; true when it has.
        public static bool Run(WeaponWheel wheel)
        {
            if (!latched) return false;
            try
            {
                var pad = Gamepad.current;
                if (pad == null || !CanUse(wheel)) { Close(wheel); return true; }
                var stick = pad.leftStick.ReadValue();
                var other = pad.rightStick.ReadValue();
                if (other.sqrMagnitude > stick.sqrMagnitude) stick = other;
                float push = stick.magnitude;

                if (!armed) armed = push < Rested;
                else if (push > Pushed)
                {
                    int towards = Towards(wheel, stick);
                    if (towards != chosen)
                    {
                        chosen = towards;
                        Highlight(wheel, chosen);
                        if (wheel.clickSound != null) UnityEngine.Object.Instantiate(wheel.clickSound);
                    }
                }
                else if (push < Rested && chosen >= 0)
                {
                    int slot = wheel.segments[chosen].slotIndex + 1;
                    Close(wheel);
                    GunControl.Instance.SwitchWeapon(slot, new Il2CppSystem.Nullable<int>(), false, false, false);
                }
            }
            catch (Exception e)
            {
                MelonLogger.Warning("Could not choose from the held wheel: " + e);
                latched = false;
                return false;
            }
            return true;
        }

        static bool CanUse(WeaponWheel wheel)
        {
            var gun = GunControl.Instance;
            var options = OptionsManager.Instance;
            var player = NewMovement.Instance;
            return wheel != null && gun != null && gun.activated && !gun.noWeapons && wheel.segmentCount > 1 &&
                   (options == null || !options.paused) && (player == null || !player.dead);
        }

        // The segment whose icon lies most nearly the way the stick points, whatever order the game draws them in.
        static int Towards(WeaponWheel wheel, Vector2 stick)
        {
            var segments = wheel.segments;
            var middle = Vector3.zero;
            for (int i = 0; i < segments.Count; i++) middle += segments[i].icon.rectTransform.position;
            middle /= segments.Count;
            int best = 0;
            float bestMatch = float.MinValue;
            for (int i = 0; i < segments.Count; i++)
            {
                Vector2 way = segments[i].icon.rectTransform.position - middle;
                float match = Vector2.Dot(way.normalized, stick.normalized);
                if (match > bestMatch) { bestMatch = match; best = i; }
            }
            return best;
        }

        static void Highlight(WeaponWheel wheel, int which)
        {
            var segments = wheel.segments;
            for (int i = 0; segments != null && i < segments.Count; i++) segments[i].SetActive(i == which);
        }

        static void Close(WeaponWheel wheel)
        {
            latched = false;
            chosen = -1;
            if (wheel != null) wheel.gameObject.SetActive(false);
        }

        static void PauseWalking(bool pause)
        {
            if (pause == walkingPaused) return;
            var manager = Il2Cpp.InputManager.Instance;
            var input = manager != null ? manager.InputSource : null;
            if (input == null || input.Move == null) return;
            if (pause) input.Move.Action.Disable();
            else input.Move.Action.Enable();
            walkingPaused = pause;
        }
    }

    [HarmonyPatch(typeof(WeaponWheel), "Update")]
    static class WeaponWheelUpdatePatch
    {
        static bool Prefix(WeaponWheel __instance) => !WheelControl.Run(__instance);
    }
}
