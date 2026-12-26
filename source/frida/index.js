// ULTRADROID companion mod  --  runs inside the game via Frida Gadget (no root).
//
// Everything below was written against the Il2CppDumper output for ultrakill-v8c2 (build 4.2.1)
// but has NOT been run on a device. Each section fails soft: an error is logged to the companion
// app's "Link log" and the rest keeps going. See mod/README.md for the checklist.
//
//   1. Link      - TCP client to the companion app on 127.0.0.1:47821 (docs/PROTOCOL.md)
//   2. Telemetry - player state, read each ~100 ms from inside NewMovement.Update
//   3. Map       - level layout from static collider footprints (NavMesh API is stripped from this build)
//   4. HUD       - hides original HUD objects on request ("move" instead of "duplicate")
//   5. Keys      - Java-level key remap/disable, so holds work (rewrites KeyEvents before Unity sees them)

import "frida-il2cpp-bridge";
import Java from "frida-java-bridge";

const HOST = "127.0.0.1";
const PORT = 47821;
const BUILD = "ultrakill-4.2.1";
const TICK_MS = 33;         // telemetry period (~30 Hz; the app smooths to display refresh)
const ENEMY_MS = 250;       // enemy list period
const MAP_DELAY_MS = 4000;  // wait after a level starts before scanning colliders
const STAMINA_MAX = 300;    // NewMovement.boostCharge range -- VERIFY in game
const HP_MAX = 100;

const state = {
    scn: "", scnAt: 0,
    hideAllHud: false, hudCanvas: null, hudAllOn: false,
    hideTouch: true,          // on-screen touch controls hidden by default
    touchMgr: null, applyTouch: null,
    hide: new Set(),          // keys from cfg.hide
    hidden: new Set(),        // keys we have actually hidden (so we can restore)
    remap: new Map(),         // android keycode -> android keycode | -1 (disabled)
    levelId: 0,
    mapAt: 0,                 // timestamp when the map should be (re)built, 0 = none pending
    lastMap: null,            // last map message, re-sent on reconnect
    tracker: null,            // EnemyTracker handle, captured from its Update()
    lastTick: 0, lastEnemy: 0,
    enemies: [],
    errs: new Map(),
};

// ---------------------------------------------------------------- 1. Link

let out = null;
let chain = Promise.resolve();
let queued = 0;

function ascii(obj) {
    // JSON, forced to 7-bit so we can write bytes without a UTF-8 encoder.
    return JSON.stringify(obj).replace(/[\u0080-ï¿¿]/g, c => "\\u" + c.charCodeAt(0).toString(16).padStart(4, "0")) + "\n";
}

function bytes(s) {
    const u = new Uint8Array(s.length);
    for (let i = 0; i < s.length; i++) u[i] = s.charCodeAt(i) & 0x7f;
    return u.buffer;
}

function send(obj, droppable) {
    const o = out;
    if (o === null) return;
    if (droppable && queued > 4) return; // app is slow: drop state frames rather than pile up
    const buf = bytes(ascii(obj));
    queued++;
    chain = chain.then(() => o.writeAll(buf)).catch(() => { if (out === o) out = null; }).then(() => { queued--; });
}

// Lines logged before the app is reachable are kept (last 40) and flushed after "hello".
const earlyLog = [];
function log(m) {
    console.log("[thor] " + m);
    if (out === null) { earlyLog.push(String(m)); if (earlyLog.length > 40) earlyLog.shift(); return; }
    send({ t: "log", m: String(m) });
}

// Log each distinct error at most once per 10 s per tag.
function soft(tag, e) {
    const now = Date.now();
    if ((state.errs.get(tag) || 0) + 10000 > now) return;
    state.errs.set(tag, now);
    log(tag + ": " + (e && e.stack ? e.stack.split("\n")[0] : e));
}

const sleep = ms => new Promise(r => setTimeout(r, ms));

function onLine(line) {
    let m;
    try { m = JSON.parse(line); } catch (e) { return; }
    if (m.t !== "cfg") return;
    state.hide = new Set(m.hide || []);
    state.remap = new Map((m.remap || []).map(r => [r.from | 0, r.to | 0]));
    state.hideAllHud = !!m.hudAll;
    const ht = m.touch !== "show"; // hidden unless the app says "show"
    const changed = ht !== state.hideTouch;
    state.hideTouch = ht;
    if (changed && state.applyTouch) state.applyTouch();
    log("cfg: hide=[" + [...state.hide] + "] remap=" + state.remap.size + " touch=" + (ht ? "hidden" : "shown"));
}

async function readLoop(input) {
    let buf = "";
    for (;;) {
        const chunk = await input.read(4096);
        if (chunk.byteLength === 0) return;
        buf += String.fromCharCode.apply(null, new Uint8Array(chunk));
        let i;
        while ((i = buf.indexOf("\n")) >= 0) { onLine(buf.slice(0, i)); buf = buf.slice(i + 1); }
    }
}

async function linkLoop() {
    for (;;) {
        try {
            const c = await Socket.connect({ family: "ipv4", host: HOST, port: PORT });
            out = c.output;
            send({ t: "hello", v: 1, build: BUILD });
            for (const m of earlyLog.splice(0)) send({ t: "log", m: "(early) " + m });
            if (state.lastMap) send(state.lastMap);
            await readLoop(c.input);
        } catch (e) { /* app not listening yet */ }
        out = null;
        await sleep(2000);
    }
}

// ---------------------------------------------------------------- 5. Keys (Java)

function installKeyHook() {
    Java.perform(() => {
        const KeyEvent = Java.use("android.view.KeyEvent");
        const Activity = Java.use("android.app.Activity");
        Activity.dispatchKeyEvent.implementation = function (ev) {
            try {
                // The companion's own screens share this process: never remap what they see
                // (the remap screen has to read the real buttons).
                if (state.remap.size > 0 && !String(this.getClass().getName()).startsWith("dev.thorcompanion.")) {
                    const to = state.remap.get(ev.getKeyCode());
                    if (to !== undefined) {
                        if (to === -1) return true; // disabled: swallow both down and up
                        const ne = KeyEvent.$new(ev.getDownTime(), ev.getEventTime(), ev.getAction(), to,
                            ev.getRepeatCount(), ev.getMetaState(), ev.getDeviceId(), ev.getScanCode(),
                            ev.getFlags(), ev.getSource());
                        return this.dispatchKeyEvent(ne); // same action/downTime => holds stay holds
                    }
                }
            } catch (e) { /* fall through to the untouched event */ }
            return this.dispatchKeyEvent(ev);
        };
        log("key hook installed");

        // One-app build: the companion's listener lives in this same process, so start it from here and
        // nobody has to open the settings app first. Harmless (logged) when the companion is not bundled.
        try {
            const app = Java.use("android.app.ActivityThread").currentApplication();
            const Intent = Java.use("android.content.Intent");
            const Svc = Java.use("dev.thorcompanion.TelemetryService");
            app.startForegroundService(Intent.$new(app, Svc.class));
            log("listener service started");
        } catch (e) { log("listener autostart skipped: " + e); }
    });
}

// ---------------------------------------------------------------- IL2CPP helpers

const num = v => (typeof v === "number" ? v : Number(v));
const vec = v => ({ x: num(v.field("x").value), y: num(v.field("y").value), z: num(v.field("z").value) });
const isNull = o => o === null || o === undefined || o.handle.isNull();

function goName(go) {
    try {
        const s = go.method("get_name").invoke();
        return String(s.content).replace(/\(Clone\)/g, "").trim();
    } catch (e) { return ""; }
}

// ---------------------------------------------------------------- 4. HUD hiding

// cfg.hide key -> [owner class, field names on that owner]. Best guess from the dump; see README.
function hudTargets(key, nm, hud) {
    const f = (o, n) => { try { const v = o.field(n).value; return isNull(v) ? null : v; } catch (e) { return null; } };
    switch (key) {
        case "speed": return [f(hud, "speedometer") && f(hud, "speedometer").method("get_gameObject").invoke()];
        case "weapon": return [f(hud, "weaponIcon"), f(hud, "gunCanvas")];
        case "arm": return [f(hud, "armIcon")];
        case "style": return [f(hud, "styleMeter"), f(hud, "styleInfo")];
        case "vitals": return [f(nm, "screenHud")];
        default: return [];
    }
}

function applyHud(nm, HudController) {
    const hud = HudController.field("Instance").value;
    if (isNull(hud)) return;
    const keys = new Set([...state.hide, ...state.hidden]);
    for (const key of keys) {
        const wantHidden = state.hide.has(key);
        for (const go of hudTargets(key, nm, hud)) {
            if (!go) continue;
            const active = go.method("get_activeSelf").invoke();
            if (wantHidden && active) go.method("SetActive").invoke(false);
            if (!wantHidden && !active) go.method("SetActive").invoke(true);
        }
        if (wantHidden) state.hidden.add(key); else state.hidden.delete(key);
    }
}

// Whole-HUD switch: turn off the HUD's root Canvas component. While paused (timeScale 0) it is turned back on
// so the pause menu stays usable in case it shares that canvas.
function applyHudAll(hud, nm, ctx) {
    if (!state.hideAllHud && !state.hudAllOn) return;
    // Only ever touch the HUD while the player is really in a level and in control. Menus, loading screens and
    // cutscenes use the same overlay canvases, and hiding those leaves a black screen.
    const playing = inControl(nm, ctx) && state.scn && !/Menu|Intro|Bootstrap|Loading/i.test(state.scn);
    if (!playing && !state.hudAllOn) return;
    if (!state.hudCanvases) {
        // Collect only while unpaused, so a pause-menu canvas can never end up in the list.
        if (num(ctx.Core.class("UnityEngine.Time").method("get_timeScale").invoke()) <= 0.01) return;
        const T = ctx.UI.class("UnityEngine.Canvas");
        // The root Canvas whose hierarchy contains the HUD object.
        const arr = ctx.Core.class("UnityEngine.Object").method("FindObjectsByType", 2).invoke(T.type.object, 0);
        // HudController itself may sit outside the canvas, so test its HUD elements instead.
        const anchors = [];
        const addAnchor = g => { try { if (!isNull(g)) anchors.push(g.method("get_transform").invoke()); } catch (e) { /* skip */ } };
        for (const n of ["styleMeter", "styleInfo", "armIcon", "weaponIcon", "gunCanvas"]) { try { addAnchor(hud.field(n).value); } catch (e) { /* skip */ } }
        try { addAnchor(nm.field("screenHud").value); } catch (e) { /* skip */ }               // health / stamina group
        try { addAnchor(hud.field("speedometer").value.method("get_gameObject").invoke()); } catch (e) { /* skip */ }
        // Every root canvas holding any of those is part of the HUD.
        const found = [], names = [], all = [];
        for (let i = 0; i < arr.length; i++) {
            const c = arr.get(i);
            if (!c.method("get_isRootCanvas").invoke()) continue;
            all.push(goName(c.method("get_gameObject").invoke()) + "/m" + c.method("get_renderMode").invoke());
            const ct = c.method("get_transform").invoke();
            const nameC = goName(c.method("get_gameObject").invoke());
            const overlay = String(c.method("get_renderMode").invoke()) === "ScreenSpaceOverlay"; // ScreenSpaceOverlay: health, crosshair, flashes...
            const isTouch = state.touchMgr ? new Il2Cpp.Object(state.touchMgr).method("get_transform").invoke().method("IsChildOf").invoke(ct) : false;
            const isHud = anchors.some(a => a.method("IsChildOf").invoke(ct));
            if (isHud || (overlay && !isTouch && nameC !== "Debug Canvas")) { found.push(c.handle); names.push(nameC); }
        }
        if (found.length === 0) {
            if (!state.hudWarned) { state.hudWarned = true; log("hud canvas: none found; anchors=" + anchors.length); }
            return;
        }
        state.hudCanvases = found;
        log("hud canvases: [" + names + "]");
    }
    const ts = num(ctx.Core.class("UnityEngine.Time").method("get_timeScale").invoke());
    const hide = state.hideAllHud && ts > 0.01 && playing;
    if (hide !== state.hudAllOn) {
        for (const h of state.hudCanvases) new Il2Cpp.Object(h).method("set_enabled").invoke(!hide);
        state.hudAllOn = hide;
        log("hud " + (hide ? "hidden" : "shown"));
    }
}

// ---------------------------------------------------------------- 3. Map (collider footprints)

// Each collider becomes an ORIENTED footprint (its real rotated outline, not a world-axis box) plus its
// vertical extent, so the app can draw only what is on the player's floor. Work is spread over ticks to
// avoid a hitch: buildMap() collects the colliders, stepMap() converts a few per tick and sends at the end.
function buildMap(Physics, Core) {
    // Il2Cpp.gc.choose() only sees colliders that already have a managed wrapper (most don't), so ask Unity:
    // Object.FindObjectsByType(Type, FindObjectsSortMode.None) returns active scene objects, wrapping them on demand.
    const findByType = Core.class("UnityEngine.Object").method("FindObjectsByType", 2);
    const list = [];
    for (const cls of [Physics.class("UnityEngine.BoxCollider"), Physics.class("UnityEngine.MeshCollider")]) {
        const arr = findByType.invoke(cls.type.object, 0);
        for (let i = 0; i < arr.length; i++) list.push([arr.get(i), cls.name === "MeshCollider"]);
    }
    state.mapJob = { list, i: 0, quads: [], seen: new Set(), skipped: 0, lvl: "L" + state.levelId, V3: Core.class("UnityEngine.Vector3"), v: null };
}

function stepMap() {
    const job = state.mapJob;
    if (!job) return;
    if (!job.v) job.v = job.V3.new().unbox();
    const r1 = v => Math.round(v * 10) / 10;
    let n = 0;
    while (job.i < job.list.length && n++ < 25) {
        const [c, isMesh] = job.list[job.i++];
        try {
            if (c.method("get_isTrigger").invoke()) continue;
            const b = c.method("get_bounds").invoke();
            const ce = vec(b.field("m_Center").value), ex = vec(b.field("m_Extents").value);
            const w = ex.x * 2, d = ex.z * 2;
            // Skip tiny props and sky-sized boxes; keep floors/walls/platforms.
            if ((w < 1.5 && d < 1.5) || w > 600 || d > 600) { job.skipped++; continue; }
            const y0 = ce.y - ex.y, y1 = ce.y + ex.y;
            let q = null;
            try { // oriented outline: local box corners through the transform (only when roughly upright)
                const tr = c.method("get_transform").invoke();
                if (vec(tr.method("get_up").invoke()).y > 0.95) {
                    let lc, ls;
                    if (isMesh) {
                        const mesh = c.method("get_sharedMesh").invoke();
                        if (!isNull(mesh)) { const mb = mesh.method("get_bounds").invoke(); lc = vec(mb.field("m_Center").value); const e = vec(mb.field("m_Extents").value); ls = { x: e.x * 2, y: e.y * 2, z: e.z * 2 }; }
                    } else { lc = vec(c.method("get_center").invoke()); ls = vec(c.method("get_size").invoke()); }
                    if (lc) {
                        q = [];
                        for (const [sx, sz] of [[-1, -1], [1, -1], [1, 1], [-1, 1]]) {
                            job.v.field("x").value = lc.x + sx * ls.x / 2; job.v.field("y").value = lc.y; job.v.field("z").value = lc.z + sz * ls.z / 2;
                            const wp = vec(tr.method("TransformPoint", 1).invoke(job.v));
                            q.push(r1(wp.x), r1(wp.z));
                        }
                    }
                }
            } catch (e) { q = null; }
            if (!q) q = [r1(ce.x - ex.x), r1(ce.z - ex.z), r1(ce.x + ex.x), r1(ce.z - ex.z), r1(ce.x + ex.x), r1(ce.z + ex.z), r1(ce.x - ex.x), r1(ce.z + ex.z)];
            q.push(r1(y0), r1(y1));
            const k = q.join(",");
            if (job.seen.has(k)) continue;
            job.seen.add(k);
            job.quads.push(...q);
        } catch (e) { /* destroyed / unreadable collider */ }
    }
    if (job.i >= job.list.length) {
        state.mapJob = null;
        const msg = { t: "map", lvl: job.lvl, r: [], q: job.quads };
        state.lastMap = msg;
        send(msg);
        log("map: " + job.quads.length / 10 + " oriented footprints from " + job.list.length + " colliders (" + job.skipped + " too small/large)");
    }
}
// ---------------------------------------------------------------- 2. Telemetry

function readEnemies(tracker) {
    const list = tracker.field("enemies").value;
    if (isNull(list)) return [];
    const n = Math.min(num(list.field("_size").value), 60);
    const items = list.field("_items").value;
    const flat = [];
    for (let i = 0; i < n; i++) {
        try {
            const eid = items.get(i);
            if (isNull(eid)) continue;
            const t = eid.method("get_transform").invoke();
            const p = vec(t.method("get_position").invoke());
            flat.push(Math.round(p.x * 10) / 10, Math.round(p.z * 10) / 10);
        } catch (e) { /* enemy being destroyed */ }
    }
    return flat;
}

// Active scene name ("Main Menu", "Intro", "Level 1-1"...), re-read twice a second. The companion keeps its
// placeholder up until this names a real level.
function sceneName(ctx, now) {
    if (now - state.scnAt < 500) return state.scn;
    state.scnAt = now;
    try {
        const SM = ctx.Core.class("UnityEngine.SceneManagement.SceneManager");
        const sc = SM.method("GetActiveScene").invoke();
        state.scn = String(sc.method("get_name").invoke().content || "");
    } catch (e) { soft("scene", e); }
    return state.scn;
}

// Is the player actually in control of their movement right now? False in menus, loading, intro/cutscenes,
// while paused (timeScale 0), after dying, and on the level-complete screen.
function inControl(nm, ctx) {
    try {
        if (!nm.field("activated").value) return false;
        if (nm.field("dead").value || nm.field("levelOver").value) return false;
        const cc = nm.field("cc").value;
        if (!isNull(cc)) { try { if (!cc.field("activated").value) return false; } catch (e) { /* no such field */ } }
        return num(ctx.Core.class("UnityEngine.Time").method("get_timeScale").invoke()) > 0.01;
    } catch (e) { soft("control", e); return true; }
}

function tick(nm, ctx) {
    const now = Date.now();
    if (now - state.lastTick < TICK_MS) return;
    state.lastTick = now;
    state.nmHandle = nm.handle;

    if (state.mapAt && now >= state.mapAt) {
        state.mapAt = 0;
        try { buildMap(ctx.Physics, ctx.Core); } catch (e) { soft("map", e); }
    }

    try { stepMap(); } catch (e) { soft("map", e); state.mapJob = null; }
    try { applyHud(nm, ctx.HudController); } catch (e) { soft("hud", e); }
    try {
        const hud = ctx.HudController.field("Instance").value;
        if (!isNull(hud)) applyHudAll(hud, nm, ctx);
    } catch (e) { soft("hudAll", e); }

    if (out === null) return; // nobody to tell

    try {
        const p = vec(nm.method("get_Position").invoke());
        const cc = nm.field("cc").value;
        const yaw = isNull(cc) ? 0 : num(cc.field("rotationY").value);
        const rb = nm.field("rb").value;
        let spd = 0;
        if (!isNull(rb)) { const v = vec(rb.method("get_velocity").invoke()); spd = Math.hypot(v.x, v.z); }
        let g = nm.field("gunc").value;
        if (isNull(g)) { // not wired on the player in some levels: use the GunControl singleton
            g = state.gun ? new Il2Cpp.Object(state.gun) : null;
        }
        let slot = 0, vari = 0, wpn = "";
        if (!isNull(g) && !g.field("noWeapons").value) {
            slot = num(g.field("currentSlotIndex").value) + 1;
            vari = num(g.field("currentVariationIndex").value);
            const cw = g.field("currentWeapon").value;
            if (!isNull(cw)) wpn = goName(cw);
        }
        if (now - state.lastEnemy >= ENEMY_MS && state.tracker) {
            state.lastEnemy = now;
            try { state.enemies = readEnemies(new Il2Cpp.Object(state.tracker)); } catch (e) { soft("enemies", e); }
        }
        const r1 = v => Math.round(v * 10) / 10;
        send({
            t: "s", lvl: "L" + state.levelId,
            x: r1(p.x), y: r1(p.y), z: r1(p.z), yaw: r1(yaw), spd: r1(spd),
            hp: num(nm.field("hp").value), hpMax: HP_MAX,
            stam: r1(num(nm.field("boostCharge").value)), stamMax: STAMINA_MAX,
            slot, var: vari, wpn, en: state.enemies, scn: sceneName(ctx, now), ctl: inControl(nm, ctx) ? 1 : 0,
        }, true);
    } catch (e) { soft("state", e); }
}

function startIl2cpp() {
    Il2Cpp.perform(() => {
        const game = Il2Cpp.domain.assembly("Assembly-CSharp").image;
        const ctx = {
            HudController: game.class("HudController"),
            GunControl: game.class("GunControl"),
            Physics: Il2Cpp.domain.assembly("UnityEngine.PhysicsModule").image,
            Core: Il2Cpp.domain.assembly("UnityEngine.CoreModule").image,
            UI: Il2Cpp.domain.assembly("UnityEngine.UIModule").image,
        };
        const NewMovement = game.class("NewMovement");
        const EnemyTracker = game.class("EnemyTracker");

        // Runs on Unity's main thread every frame; tick() self-throttles.
        Interceptor.attach(NewMovement.method("Update").virtualAddress, {
            onEnter(args) { tick(new Il2Cpp.Object(args[0]), ctx); },
        });
        // NewMovement.Start fires when a level spawns the player -> new level, rescan the map later.
        Interceptor.attach(NewMovement.method("Start").virtualAddress, {
            onEnter() {
                state.levelId++; state.enemies = []; state.lastMap = null; state.mapJob = null;
                state.hudCanvases = null; state.hudAllOn = false; state.hudWarned = false; // new level, new HUD objects
                state.mapAt = Date.now() + MAP_DELAY_MS;
                send({ t: "log", m: "level " + state.levelId + " started" });
            },
        });
        // Touch buttons off: the game's own "controller mode" hides every on-screen control. TouchManager lives
        // in menus and levels alike, so apply right after its Start, and again when cfg changes (see onLine).
        try {
            const TouchManager = game.class("TouchManager");
            const apply = h => {
                try { new Il2Cpp.Object(h).method("SetControllerMode").invoke(state.hideTouch); }
                catch (e) { soft("touch", e); }
            };
            state.applyTouch = () => { if (state.touchMgr) Il2Cpp.perform(() => apply(state.touchMgr)); };
            Interceptor.attach(TouchManager.method("Start").virtualAddress, {
                onEnter(args) { this.h = args[0]; },
                onLeave() { state.touchMgr = this.h; apply(this.h); log("touch controls " + (state.hideTouch ? "hidden" : "shown")); },
            });
        } catch (e) { soft("touch hook", e); }
        // Capture the GunControl singleton (the player's gunc field is null in some levels).
        try {
            Interceptor.attach(ctx.GunControl.method("Update").virtualAddress, { onEnter(args) { state.gun = args[0]; } });
        } catch (e) { soft("gun hook", e); }
        // Capture the EnemyTracker instance (a generic MonoSingleton, awkward to look up by name).
        Interceptor.attach(EnemyTracker.method("Update").virtualAddress, {
            onEnter(args) { state.tracker = args[0]; },
        });
        log("il2cpp hooks installed");
    }, "main").catch(e => console.log("[thor] il2cpp init failed: " + e));
}

// ---------------------------------------------------------------- go

linkLoop();
try { installKeyHook(); } catch (e) { console.log("[thor] key hook failed: " + e); }
startIl2cpp();
