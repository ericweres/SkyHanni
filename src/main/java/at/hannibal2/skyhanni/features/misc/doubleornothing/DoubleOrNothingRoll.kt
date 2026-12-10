package at.hannibal2.skyhanni.features.misc.doubleornothing

import at.hannibal2.skyhanni.utils.NeuInternalName
import at.hannibal2.skyhanni.utils.SimpleTimeMark

class DoubleOrNothingRoll(val doubled: Boolean, val internalName: NeuInternalName?, val amount: Int, val name: String) {
    val time = SimpleTimeMark.now()
}
