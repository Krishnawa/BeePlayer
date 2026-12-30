package com.beeplayer.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import com.beeplayer.app.engine.*
import org.json.JSONArray
import org.json.JSONObject

/** The sound controls and presets, saved as they change. */
object Sound {
    /** BeePure: the song reaches the output untouched. Otherwise BeeRich applies [settings]. */
    var pure by mutableStateOf(true); private set
    var settings by mutableStateOf(SoundSettings()); private set
    var presetName by mutableStateOf("Bare"); private set
    var custom by mutableStateOf(listOf<Pair<String, SoundSettings>>()); private set
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.getSharedPreferences("sound", Context.MODE_PRIVATE)
        pure = prefs.getBoolean("pure", true)
        presetName = prefs.getString("name", "Bare")!!
        runCatching { prefs.getString("now", null)?.let { settings = soundFrom(JSONObject(it)) } }
        runCatching {
            val all = JSONArray(prefs.getString("custom", "[]"))
            custom = (0 until all.length()).map { all.getJSONObject(it) }.map { it.getString("name") to soundFrom(it) }
        }
    }

    fun choosePure(value: Boolean) { pure = value; prefs.edit().putBoolean("pure", value).apply() }

    fun change(next: SoundSettings) { settings = next; save() }

    fun load(name: String, preset: SoundSettings) { presetName = name; settings = preset; save() }

    /** The built-in presets, with the listener's own version where there is one, then the listener's presets. */
    val presets: List<Pair<String, SoundSettings>> get() {
        val mine = custom.toMap()
        return factoryPresets.map { (n, p) -> n to (mine[n] ?: p) } + custom.filter { (n, _) -> !builtIn(n) }
    }
    fun builtIn(name: String) = factoryPresets.any { it.first == name }
    fun changedBuiltIn(name: String) = builtIn(name) && custom.any { it.first == name }

    /** A name that is still free, such as "Bedroom 2". */
    fun freeName(name: String): String {
        val base = name.replace(Regex(" \\d+$"), "")
        return generateSequence(2) { it + 1 }.map { "$base $it" }.first { n -> presets.none { it.first.equals(n, true) } }
    }

    fun rename(old: String, new: String) {
        val clean = new.trim()
        if (clean.isEmpty() || builtIn(old) || presets.any { it.first == clean }) return
        custom = custom.map { if (it.first == old) clean to it.second else it }
        if (presetName == old) presetName = clean
        save()
    }

    fun savePreset(name: String) {
        val clean = name.trim().ifEmpty { return }
        custom = if (custom.any { it.first == clean }) custom.map { if (it.first == clean) clean to settings else it } else custom + (clean to settings)
        presetName = clean
        save()
    }

    /** Removes the listener's preset. A changed built-in preset goes back to the original. */
    fun deletePreset(name: String) {
        custom = custom.filter { it.first != name }
        factoryPresets.firstOrNull { it.first == name }?.let { settings = it.second }
        save()
    }

    /** True when the controls differ from the preset they started from. */
    val edited get() = presets.none { it.first == presetName && it.second == settings }

    private fun save() {
        val all = JSONArray()
        custom.forEach { (n, s) -> all.put(s.toJson().put("name", n)) }
        prefs.edit().putString("now", settings.toJson().toString()).putString("name", presetName)
            .putString("custom", all.toString()).apply()
    }
}

fun SoundSettings.toJson(): JSONObject = JSONObject()
    .put("preamp", preamp.toDouble()).put("auto", autoHeadroom)
    .put("bass", bass.toDouble()).put("bassFreq", bassFreq.toDouble())
    .put("treble", treble.toDouble()).put("trebleFreq", trebleFreq.toDouble())
    .put("warmth", warmth.toDouble()).put("width", width.toDouble()).put("crossfeed", crossfeed.toDouble())
    .put("balance", balance.toDouble()).put("limiter", limiter).put("space", space.toDouble()).put("detail", detail.toDouble()).put("autoLevel", autoLevel)
    .put("tube", tube.toDouble()).put("tubeKind", tubeKind.name)
    .put("nature", JSONObject().also { j -> nature.forEach { (n, v) -> j.put(n.name, v.toDouble()) } }).put("replayGain", replayGain)
    .put("bands", JSONArray().also { a ->
        bands.forEach {
            a.put(JSONObject().put("f", it.freq.toDouble()).put("g", it.gain.toDouble()).put("q", it.q.toDouble())
                .put("t", it.type.name).put("on", it.on))
        }
    })
    .also { j ->
        lofi?.let {
            j.put("lofi", JSONObject().put("speed", it.speed.toDouble()).put("soften", it.soften.toDouble())
                .put("wobble", it.wobble.toDouble()).put("dust", it.dust.toDouble()).put("room", it.room.toDouble()).put("beats", it.beats.toDouble())
                .put("groove", it.groove.name).put("kit", it.kit.name).put("swing", it.swing.toDouble()).put("fills", it.fills))
        }
    }

fun soundFrom(j: JSONObject): SoundSettings {
    fun JSONObject.f(name: String) = getDouble(name).toFloat()
    val b = j.getJSONArray("bands")
    return SoundSettings(j.f("preamp"), j.getBoolean("auto"),
        (0 until b.length()).map { b.getJSONObject(it) }
            .map { Band(it.f("f"), it.f("g"), it.f("q"), BandType.valueOf(it.getString("t")), it.getBoolean("on")) },
        j.f("bass"), j.f("bassFreq"), j.f("treble"), j.f("trebleFreq"), j.f("warmth"), j.f("width"),
        j.f("crossfeed"), j.f("balance"), j.getBoolean("limiter"), j.getBoolean("replayGain"),
        j.optJSONObject("lofi")?.let { LoFi(it.f("speed"), it.f("soften"), it.f("wobble"), it.f("dust"), it.f("room"), it.f("beats"),
            Groove.entries.firstOrNull { g -> g.name == it.optString("groove") } ?: Groove.Boombap,
            Kit.entries.firstOrNull { k -> k.name == it.optString("kit") } ?: Kit.Dusty,
            it.optDouble("swing", .55).toFloat(), it.optBoolean("fills", true)) },
        j.optDouble("space", 0.0).toFloat(), j.optDouble("detail", 0.0).toFloat(), j.optBoolean("autoLevel", false),
        j.optDouble("tube", 0.0).toFloat(), TubeKind.entries.firstOrNull { k -> k.name == j.optString("tubeKind") } ?: TubeKind.Sweet,
        j.optJSONObject("nature")?.let { n -> Nature.entries.filter { n.has(it.name) }.associateWith { n.getDouble(it.name).toFloat() } } ?: emptyMap())
}
