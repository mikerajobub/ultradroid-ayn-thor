// The controller's top button (X on the Thor, Y on an Xbox pad) swaps to the last weapon on a tap and opens the
// weapon wheel when held or double pressed (WheelControl). The left stick can choose from the wheel too. The game ships it as "next variation", so that binding is switched off.
using System;
using Il2Cpp;
using MelonLoader;
using UnityEngine;
using UnityEngine.InputSystem;

namespace ThorCompanion
{
    static class WeaponButton
    {
        const string Path = "<Gamepad>/buttonNorth";
        static IntPtr done;            // the action already bound, so a rebuilt set of actions is bound again
        static float nextTry;
        static string lastError;

        public static void Update(MelonLogger.Instance log)
        {
            if (Time.unscaledTime < nextTry) return;
            nextTry = Time.unscaledTime + 1f;
            try
            {
                var manager = Il2Cpp.InputManager.Instance;
                var input = manager != null ? manager.InputSource : null;
                if (input == null || input.LastWeapon == null) return;
                var action = input.LastWeapon.Action;
                if (action.Pointer == done) return;

                var map = action.actionMap;
                bool enabled = map.enabled;
                if (enabled) map.Disable(); // bindings cannot change while a map is listening
                InputActionSetupExtensions.AddBinding(action, Path, null, null, "Gamepad");
                InputActionRebindingExtensions.ApplyBindingOverride(input.NextVariation.Action, "", null, Path);
                InputActionSetupExtensions.AddBinding(input.WheelLook.Action, "<Gamepad>/leftStick", null, null, "Gamepad");
                if (enabled) map.Enable();
                done = action.Pointer;
                log.Msg("Top button now swaps weapons (hold or double press for the wheel, either stick selects)");
            }
            catch (Exception e)
            {
                if (e.Message != lastError) log.Warning("Could not rebind the top button: " + e);
                lastError = e.Message;
            }
        }
    }
}