package tw.idv.christorng.liveperformer

import org.json.JSONObject

/** Device-specific input conversion; never apply it to saved MIDI events. */
data class MidiInputProfile(val deviceNameContains: String = "MPK",
    val channel: Int = 1, val invertExpression: Boolean = true) {
    init {
        require(deviceNameContains.isNotBlank() && deviceNameContains.length <= 128)
        require(channel in 1..16)
    }
    fun matches(device: String, zeroBasedChannel: Int) =
        channel == zeroBasedChannel + 1 && device.contains(deviceNameContains, ignoreCase = true)
    fun expression(device: String, zeroBasedChannel: Int, raw: Int): Int =
        if (invertExpression && matches(device, zeroBasedChannel)) 127 - raw.coerceIn(0, 127)
        else raw.coerceIn(0, 127)
    fun json(): String = JSONObject().put("format", FORMAT).put("deviceNameContains", deviceNameContains)
        .put("channel", channel).put("invertExpression", invertExpression).toString(2)
    companion object {
        const val FORMAT = "liveperformer.midi-input.v1"
        fun parse(text: String): MidiInputProfile {
            require(text.length <= 4096) { "MIDI 輸入設定過大" }
            val root = JSONObject(text)
            require(root.getString("format") == FORMAT) { "不支援的 MIDI 輸入設定" }
            return MidiInputProfile(root.getString("deviceNameContains"), root.getInt("channel"),
                root.getBoolean("invertExpression"))
        }
    }
}
