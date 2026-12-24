package com.pixelwidget.domain.mochi

import android.content.Context
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.device.BatteryMood
import com.pixelwidget.data.settings.Config

/** Poza Mochi w jednej klatce (jak słownik pose w mochi.py). */
class Pose {
    var dy = 0
    var headDy = 0
    var tilt = 0
    var eyes = "open"        // open, closed, sleep, happy, dizzy, wide, angry
    var look = 0             // -1 lewo, 0, 1 prawo
    var mouth = "w"          // w, open, o, flat, chew
    var arms = "side"        // side, up_l, up_r, both_up, front, pet, wave, ears, stretch, horns, umbrella
    var wag = 0
    var earsDown = false
    var headphones = false
    var blanket = false
    var scarf = false
    var shades = false
    var glasses = false
    var bow = false
    var goth = false
    var hat: String? = null  // party, santa, nightcap, witch, crown, viking, cap, bandana
    var hair: Pair<Int, String>? = null  // kolor, long/big/mohawk
    var hairSwing = 0
    var paint: String? = null  // corpse, glam, pale
    var prop: String? = null   // umbrella, mug, book, bowl, bell, guitar, fan, keys
    var shake = 0
}

/** Co Mochi robi teraz: poza bazowa, animacja, efekty i dymek. */
class MochiScene(val anim: String, val bubble: String?, val fx: String?, val intervalMs: Int, val base: (Pose) -> Unit)

object MochiBrain {
    /** Co Mochi robi teraz (bez wypowiedzi). */
    fun decide(cfg: Config, snap: Snapshot, st: MochiState.St): MochiScene = MochiMind(cfg, snap, st).decide()

    /**
     * Scena z wypowiedzią: poza i animacja z [decide], dymek i dodatki z [MochiTalk].
     * Reakcje na dotyk, sen w nocy i metal mają pierwszeństwo przed pozą tematu (ale dymek i tak mówi).
     */
    fun decideFull(ctx: Context, cfg: Config, snap: Snapshot): Pair<MochiScene, Talk?> {
        BatteryMood.ensure(ctx)
        BatteryMood.observe(ctx, snap.battery, snap.charging)
        val st = MochiState.load(ctx)
        val base = decide(cfg, snap, st)
        val now = snap.nowMs
        if (now - st.petAt in 0 until MochiState.REACT_MS || now - st.feedAt in 0 until MochiState.REACT_MS) return base to null
        val t = try { MochiTalk.current(ctx, cfg, snap) } catch (_: Throwable) { null } ?: return base to null
        // Mochi zachowuje swoje zajęcia i animację (rozglądanie się, przeciąganie, taniec…);
        // temat wypowiedzi tylko dodaje rekwizyt (parasol, książka, dzwonek), gdy akurat nic nie robi
        if (base.anim == "worry" || base.anim.startsWith("panic") || (base.anim == "tired" && BatteryMood.tier(snap.battery, snap.charging) > 0)) {
            val tier = BatteryMood.tier(snap.battery, snap.charging)
            return base to Talk(BatteryMood.talkText(snap.battery, tier), "phone", "Bateria", if (tier >= 2) 3 else 2, pose = "tired")
        }
        val calm = base.anim in setOf("idle", "look", "happy", "wave", "stretch")
        if (!calm) return MochiScene(base.anim, t.text, base.fx, base.intervalMs, base.base) to t
        val ta = MochiTalk.anim(t)
        val anim = if (ta == "idle") (if (base.anim == "idle") "look" else base.anim) else ta
        val fx = when (t.pose) { "party" -> "confetti"; "music" -> "notes"; else -> base.fx }
        return MochiScene(anim, t.text, fx, if (anim == "dance") 380 else 650) { p -> base.base(p); MochiTalk.pose(t, p) } to t
    }
}
