package ai.lifemanager.escalator.config

object DeviceTokenPolicy {
    fun resolveToken(savedToken: String?, bakedToken: String?): String {
        val cleanBaked = bakedToken?.trim().orEmpty()
        if (cleanBaked.isNotEmpty()) return cleanBaked
        return savedToken?.trim().orEmpty()
    }

    fun didTokenChange(savedToken: String?, resolvedToken: String): Boolean {
        val cleanSaved = savedToken?.trim().orEmpty()
        val cleanResolved = resolvedToken.trim()
        return cleanSaved.isNotEmpty() && cleanResolved.isNotEmpty() && cleanSaved != cleanResolved
    }
}
