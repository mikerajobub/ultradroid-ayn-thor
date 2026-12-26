// Aim help that turns the camera rather than locking the guns on: the view swings smoothly toward an enemy and
// lets go as it arrives, so the last bit of aiming stays the player's. Pressing punch with something in range
// still swings all the way, as before.
using System;
using HarmonyLib;
using Il2Cpp;
using UnityEngine;

namespace ThorCompanion
{
    static class PunchAssist
    {
        const float Range = 5.5f;         // metres from the eye to the target's surface: about how far the fist reaches
        const float Reach = 45f;          // enemies this close are turned toward
        const float ViewCone = 35f;       // only if they are roughly where the player is already looking
        const float TurnSpeed = 200f;     // degrees per second of turn at full strength
        const int Walls = (1 << 8) | (1 << 24); // level geometry: never pull toward something behind it
        const float Cone = 135f;          // on a punch: anything further behind is left alone
        const float Window = 0.22f;       // seconds the punch turn lasts
        const float Sharpness = 20f;      // share of the remaining gap closed per second (eased, never a jump)
        const float MaxSpeed = 600f;      // degrees per second

        const float SwitchTime = 0.45f;   // seconds for the turn to build to full strength on a new target
        const float ManualBoost = 2.5f;   // how much faster it goes while you turn toward the target yourself
        const float Stick = 0.8f;         // metres of preference for the current target, so it does not flit about

        // Below this slider setting the help gets looser: the first lock lands off the mark and drifts in, the view
        // trails a moving target, and the game's own auto-aim narrows further. At or above it, none of that.
        const float Exact = 0.8f;
        const float MissDegrees = 7f;     // how far off a first lock can land at the very bottom of the slider

        const float MeleePull = 0.5f;     // share of the normal camera turn during a weapon's melee attack
        const float HoldCone = 45f;      // the current target is kept a little past where a new one would be picked up
        const float SwitchDelay = 0.25f;  // seconds before the turn moves to another target, unless this one died

        static EnemyIdentifier locked;    // the enemy behind lockedId, to tell "killed" from "out of sight"
        static float waited;              // how long another target has been the better one
        static float blockedUntil;        // no new target before this, after losing a living one
        static bool melee;

        // The target's true position while the pull is on it, for the marker.
        public static bool HasTarget;
        public static Vector3 TargetPoint;
        public static float TargetDistance;

        static readonly System.Random random = new System.Random();
        static float missYaw, missPitch, lockedAt;
        static Vector3 trail;             // where the turn believes the target is
        static float punchUntil, lastYaw, lastPitch, engaged;
        static int lockedId;              // the target the turn is building on
        static int droppedId;             // one the player turned away from, left alone for a moment
        static float droppedUntil;
        static bool checkedOnce;
        static float gameLock = -1f, ourLock = -1f; // how wide the game's own auto-aim is: theirs, and as narrowed
        static Vector3 punchAim;          // where the punched target was, updated while the turn lasts
        static float punchTop;            // and how high it reaches, so that aiming at the head is left alone

        public static void OnPunch()
        {
            if (Settings.Aim <= 0f) return;
            if (!Find(Cone, Range, true, out var point, out float top, out _, out _)) return; // nothing in punch range
            punchAim = point;
            punchTop = top;
            punchUntil = Time.time + Window;
        }

        // The best target within "range" metres and "cone" degrees of the crosshair.
        static bool Find(float cone, float range, bool shots, out Vector3 point, out float top, out float distance,
                         out int id)
        {
            id = 0;
            point = default;
            top = 0f;
            distance = 0f;
            var cc = CameraController.Instance;
            if (cc == null || cc.cam == null || !cc.activated) return false;
            var eye = cc.cam.transform.position;
            var forward = cc.cam.transform.forward;

            if (!shots) kept = false;
            float best = float.MaxValue;
            Vector3 chosen = default;
            float chosenDistance = 0f, chosenTop = 0f;
            int chosenId = 0;
            void Consider(int who, Vector3 centre, float far, float high)
            {
                if (far > range) return;
                float angle = Vector3.Angle(forward, centre - eye);
                bool held = !shots && who == lockedId;
                if (angle > (held ? HoldCone : cone)) return;
                if (!shots)
                {
                    if (who == droppedId && Time.time < droppedUntil) return;
                    if (Blocked(eye, centre)) return; // never through walls
                    if (held) { kept = true; keptPoint = centre; keptTop = high; keptDistance = far; }
                    if (angle > cone) return;
                }
                float score = far + angle * (shots ? 1f / 30f : 0.5f); // turning help follows the eye, punches the reach // nearest first, preferring what is already in view
                if (!shots && who == lockedId) score -= Stick; // the pull only; a punch takes what is nearest
                if (score < best) { best = score; chosen = centre; chosenDistance = far; chosenTop = high; chosenId = who; }
            }

            var tracker = EnemyTracker.Instance;
            var enemies = tracker != null ? tracker.GetCurrentEnemies() : null;
            for (int i = 0; enemies != null && i < enemies.Count; i++)
            {
                var e = enemies[i];
                if (e == null || e.dead) continue;
                if ((e.transform.position - eye).sqrMagnitude > 1600f) continue; // nowhere near
                var col = e.GetComponentInChildren<Collider>();
                var centre = e.overrideCenter != null ? e.overrideCenter.position
                           : col != null ? col.bounds.center : e.transform.position;
                // Big enemies are in reach well before their centre is.
                Consider(e.GetInstanceID(), centre, col != null ? Vector3.Distance(eye, col.bounds.ClosestPoint(eye))
                                             : Vector3.Distance(eye, centre),
                              col != null ? Mathf.Max(col.bounds.max.y, centre.y) + 0.2f : centre.y);
            }
            if (shots)
                foreach (var shot in UnityEngine.Object.FindObjectsOfType<Projectile>())
                    if (shot != null && !shot.friendly)
                        Consider(shot.GetInstanceID(), shot.transform.position, Vector3.Distance(eye, shot.transform.position),
                                 shot.transform.position.y);

            point = chosen;
            top = chosenTop;
            distance = chosenDistance;
            id = chosenId;
            return best != float.MaxValue;
        }

        // "point" swung by the given angles as seen from the eye; "top" moves up or down with it.
        static Vector3 Offset(Vector3 eye, Vector3 point, float yaw, float pitch, ref float top)
        {
            var line = point - eye;
            float length = line.magnitude;
            float heading = (Heading(line.normalized) + yaw) * MathF.PI / 180f;
            float height = (Elevation(line.normalized) + pitch) * MathF.PI / 180f;
            var moved = eye + new Vector3(MathF.Sin(heading) * MathF.Cos(height), MathF.Sin(height),
                                          MathF.Cos(heading) * MathF.Cos(height)) * length;
            top += moved.y - point.y;
            return moved;
        }

        static bool kept;                 // the current target is still alive, in view and in the open
        static Vector3 keptPoint;
        static float keptTop, keptDistance;

        static bool Blocked(Vector3 eye, Vector3 centre)
        {
            var sight = centre - eye;
            return Physics.Raycast(eye, sight.normalized, sight.magnitude - 0.5f,
                                   Walls | (int)LayerMaskDefaults.Get(LMD.Environment));
        }

        // Whether a weapon's melee attack is being used: the sawed-on shotgun's chainsaw held out on alt fire, or
        // the jackhammer's swing. The camera turns more gently then; the same weapons' other shots are helped as usual.
        static bool Swinging()
        {
            var gun = GunControl.Instance;
            var weapon = gun != null && !gun.noWeapons ? gun.currentWeapon : null;
            var input = InputManager.Instance;
            var buttons = input != null ? input.InputSource : null;
            if (weapon == null || buttons == null) return false;
            var hammer = weapon.GetComponentInChildren<ShotgunHammer>();
            if (hammer != null) return buttons.Fire1.IsPressed || hammer.chargingSwing;
            var shotgun = weapon.GetComponentInChildren<Shotgun>();
            return shotgun != null && shotgun.variation == 2 && buttons.Fire2.IsPressed;
        }

        static void Release()
        {
            lockedId = 0;
            locked = null;
            waited = 0f;
        }

        // Which target the pull is on this frame. It stays with one until another has been the better choice for a
        // moment; a kill frees it at once, losing a living one (wall, out of view) makes it wait.
        static bool Choose(float dt, out Vector3 point, out float top, out float distance, out int id)
        {
            if (lockedId != 0 && (locked == null || locked.dead)) Release();
            bool found = Find(ViewCone, Reach, false, out point, out top, out distance, out id);
            if (lockedId != 0)
            {
                if (!kept)
                {
                    Release();
                    blockedUntil = Time.time + SwitchDelay;
                    return false;
                }
                waited = found && id != lockedId ? waited + dt : 0f;
                if (waited >= SwitchDelay) return true;
                point = keptPoint; top = keptTop; distance = keptDistance; id = lockedId;
                return true;
            }
            return found && Time.time >= blockedUntil;
        }

        static EnemyIdentifier Enemy(int id)
        {
            var tracker = EnemyTracker.Instance;
            var enemies = tracker != null ? tracker.GetCurrentEnemies() : null;
            for (int i = 0; enemies != null && i < enemies.Count; i++)
                if (enemies[i] != null && enemies[i].GetInstanceID() == id) return enemies[i];
            return null;
        }

        static float Heading(Vector3 v) => MathF.Atan2(v.x, v.z) * 180f / MathF.PI;
        static float Elevation(Vector3 v) => MathF.Asin(Mathf.Clamp(v.y, -1f, 1f)) * 180f / MathF.PI;

        // The game's own controller auto-aim bends shots onto a locked target. That is narrowed, not saved, so the
        // camera turning above does the work instead.
        static void NarrowGameLock(float strength)
        {
            var targeter = CameraFrustumTargeter.Instance;
            if (targeter == null) return;
            if (targeter.maxHorAim != ourLock) gameLock = targeter.maxHorAim; // the game (re)set it
            float loose = Looseness(strength);
            // Shots are not helped at all while a loose first lock is still finding its mark.
            bool settling = lockedId != 0 && Time.time - lockedAt < loose * 0.8f;
            ourLock = settling ? 0f : gameLock * Mathf.Clamp01(strength * 0.6f) * (1f - loose);
            targeter.maxHorAim = ourLock;
            var cam = CameraController.Instance;
            if (checkedOnce || cam == null || cam.cam == null) return;
            checkedOnce = true;
            var eye = cam.cam.transform;
            MelonLoader.MelonLogger.Msg($"Aim: game lock width {gameLock} narrowed to {ourLock}; wall ahead: " +
                                        Physics.Raycast(eye.position, eye.forward, 100f, Walls));
        }

        // 0 from "Exact" upward, rising to 1 as the slider goes to nothing.
        static float Looseness(float strength) => Mathf.Clamp01((Exact - strength) / Exact);

        public static void Update()
        {
            HasTarget = false;
            melee = Swinging();
            NarrowGameLock(Settings.Aim);
            var cc = CameraController.Instance;
            float dt = Time.deltaTime;
            float strength = Settings.Aim;   // 1 is the full pull; the slider starts well below it
            if (cc == null || cc.cam == null || !cc.activated || dt <= 0f || strength <= 0f) { punchUntil = 0f; Release(); return; }

            // rotationY is yaw; rotationX is pitch, positive looking up. What changed since our last
            // write is the player's own aiming.
            float turnedYaw = Mathf.DeltaAngle(lastYaw, cc.rotationY), turnedPitch = cc.rotationX - lastPitch;
            lastYaw = cc.rotationY;
            lastPitch = cc.rotationX;

            var eye = cc.cam.transform.position;
            bool punching = Time.time < punchUntil;
            Vector3 point = punchAim;
            float top = punchTop;
            float limit = MaxSpeed * strength * dt, share = 1f - MathF.Exp(-Sharpness * strength * dt);
            if (!punching)
            {
                if (!Choose(dt, out point, out top, out float distance, out int id)) return;
                HasTarget = true;
                TargetPoint = point;
                TargetDistance = distance;
                float loose = Looseness(strength);
                if (id != lockedId) // a new target: start again from a standstill, a little off the mark
                {
                    lockedId = id;
                    locked = Enemy(id);
                    waited = 0f;
                    engaged = 0f;
                    lockedAt = Time.time;
                    trail = point;
                    float around = (float)random.NextDouble() * 2f * MathF.PI;
                    float far = MissDegrees * loose * (0.5f + 0.5f * (float)random.NextDouble());
                    missYaw = MathF.Cos(around) * far;
                    missPitch = MathF.Sin(around) * far;
                }
                // The lower the setting, the lazier the follow and the longer the miss takes to close.
                trail = loose <= 0f ? point : Vector3.Lerp(trail, point, 1f - MathF.Exp(-Mathf.Lerp(12f, 2.5f, loose) * dt));
                float fade = MathF.Exp(-Mathf.Lerp(4f, 0.8f, loose) * dt);
                missYaw *= fade;
                missPitch *= fade;
                top += trail.y - point.y;
                point = loose <= 0f ? point : Offset(eye, trail, missYaw, missPitch, ref top);
                // How fast the player is turning toward the target (negative: away), in degrees per second.
                var to = (point - eye).normalized;
                var now = cc.cam.transform.forward;
                float offYaw = Mathf.DeltaAngle(Heading(now), Heading(to)), offPitch = Elevation(to) - Elevation(now);
                float off = MathF.Sqrt(offYaw * offYaw + offPitch * offPitch);
                float toward = off > 1f ? (turnedYaw * offYaw + turnedPitch * offPitch) / off / dt : 0f;
                if (toward < -90f)
                {
                    droppedId = id; droppedUntil = Time.time + 0.6f; blockedUntil = Time.time + SwitchDelay;
                    Release(); HasTarget = false; return;
                }
                float boost = 1f + ManualBoost * Mathf.Clamp01((toward - 15f) / 105f);
                float free = 1f - Mathf.Clamp01((-toward - 30f) / 60f); // turning away is never fought
                engaged += dt * boost;
                float build = Mathf.Clamp01(engaged / SwitchTime);
                build = build * build * (3f - 2f * build);
                float inner = MathF.Atan(0.7f / MathF.Max(distance, 2f)) * 180f / MathF.PI;
                float near = Mathf.Clamp01((off - inner * 0.5f) / (inner * 2f)); // eases off on arrival
                float pull = melee ? MeleePull : 1f;
                limit = TurnSpeed * strength * near * free * build * boost * pull * dt;
                share = 1f - MathF.Exp(-7f * build * boost * pull * dt);
            }
            var aim = (point - eye).normalized;
            var forward = cc.cam.transform.forward;
            float yaw = Mathf.Clamp(Mathf.DeltaAngle(Heading(forward), Heading(aim)) * share, -limit, limit);
            // Height is only corrected from outside the body: anywhere from its middle up to its head is the
            // player's choice, so a headshot stays a headshot.
            var head = (new Vector3(point.x, top, point.z) - eye).normalized;
            float looking = Elevation(forward);
            float wanted = Mathf.Clamp(looking, Elevation(aim), MathF.Max(Elevation(aim), Elevation(head)));
            float pitch = Mathf.Clamp((wanted - looking) * share, -limit, limit);
            cc.rotationY += yaw;
            cc.rotationX = Mathf.Clamp(cc.rotationX + pitch, cc.minimumX, cc.maximumX);
            lastYaw = cc.rotationY;
            lastPitch = cc.rotationX;
        }
    }

    [HarmonyPatch(typeof(Punch), "PunchStart")]
    static class PunchStartPatch
    {
        static void Prefix(Punch __instance)
        {
            if (__instance.ready && __instance.type == FistType.Standard) PunchAssist.OnPunch();
        }
    }
}
