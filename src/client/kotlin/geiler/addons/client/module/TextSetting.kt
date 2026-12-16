package geiler.addons.client.module

import geiler.addons.client.utility.CustomSounds

class TextSetting(
    private val settingName: String,
    private val label: String,
    defaultValue: String?,
    maxLength: Int,
    private val keybindCapture: Boolean,
) : Setting {
    private val defaultValue = defaultValue ?: ""
    private var maxLength = maxLength.coerceAtLeast(0)
    private var currentValue = this.defaultValue.take(this.maxLength)
    private var soundPicker = false

    constructor(name: String, defaultValue: String?, maxLength: Int) :
        this(name, name, defaultValue, maxLength, false)

    constructor(name: String, displayName: String, defaultValue: String?, maxLength: Int) :
        this(name, displayName, defaultValue, maxLength, false)

    override fun name(): String = settingName

    override fun displayName(): String = label

    fun value(): String = currentValue

    fun maxLength(): Int = maxLength

    fun keybindCapture(): Boolean = keybindCapture

    /** True when the value is a sound id: the Click GUI shows a picker button and a preview button instead of a text field. */
    fun soundPicker(): Boolean = soundPicker

    /** Marks this setting as a sound id (see [soundPicker]); the stored text stays the plain id, custom file names included. */
    fun asSound(): TextSetting = apply {
        soundPicker = true
        maxLength = maxOf(maxLength, CustomSounds.MAX_ID_LENGTH)
    }

    fun setValue(value: String?) {
        if (value != null) currentValue = value.take(maxLength)
    }

    fun intValue(fallback: Int): Int = currentValue.trim { it <= ' ' }.toIntOrNull() ?: fallback

    fun longValue(fallback: Long): Long = currentValue.trim { it <= ' ' }.toLongOrNull() ?: fallback

    fun doubleValue(fallback: Double): Double =
        currentValue.trim { it <= ' ' }.toDoubleOrNull()?.takeIf(Double::isFinite) ?: fallback

    fun reset() {
        currentValue = defaultValue.take(maxLength)
    }
}
