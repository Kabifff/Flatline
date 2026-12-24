package app.flatline

/** Published specs, used only for display and for spotting the phone; they never change a score. */
data class Device(val modelPrefix: String, val name: String, val batteryMah: Int)

object Devices {
    const val TARGET_PREFIX = "SM-S948"
    const val TARGET_STORAGE_GB = 512
    private val all = listOf(
        Device("SM-S948", "Galaxy S26 Ultra", 5000), Device("SM-S947", "Galaxy S26+", 4900), Device("SM-S942", "Galaxy S26", 4300),
        Device("SM-S938", "Galaxy S25 Ultra", 5000), Device("SM-S937", "Galaxy S25 Edge", 3900), Device("SM-S936", "Galaxy S25+", 4900), Device("SM-S931", "Galaxy S25", 4000),
        Device("SM-S928", "Galaxy S24 Ultra", 5000), Device("SM-S926", "Galaxy S24+", 4900), Device("SM-S921", "Galaxy S24", 4000),
        Device("SM-S918", "Galaxy S23 Ultra", 5000), Device("SM-S916", "Galaxy S23+", 4700), Device("SM-S911", "Galaxy S23", 3900),
        Device("SM-S908", "Galaxy S22 Ultra", 5000), Device("SM-S906", "Galaxy S22+", 4500), Device("SM-S901", "Galaxy S22", 3700),
    )
    fun find(model: String) = all.find { model.uppercase().startsWith(it.modelPrefix) }
    fun isTarget(model: String, storageGb: Int) = model.uppercase().startsWith(TARGET_PREFIX) && storageGb == TARGET_STORAGE_GB
}
