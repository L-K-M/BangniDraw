package ch.lkmc.bangnidraw.engine.core

/** Whether a state value must cross the Compose-to-engine boundary. */
enum class EngineUpdate { APPLY, KEEP }

/** Whether the engine still owes the document the result of a layer edit. */
enum class LayerEditPhase { IDLE, IN_FLIGHT }

object EngineUpdatePolicy {
    fun <T : Any> decide(previous: T?, next: T): EngineUpdate {
        if (previous == next) return EngineUpdate.KEEP

        return EngineUpdate.APPLY
    }

    /**
     * The engine releases every layer the stack it receives does not name. A
     * frame composed before a layer edit finished still holds the old stack,
     * and sending it would drop the copy or the flattened result just made.
     */
    fun decideStack(previous: LayerStack?, next: LayerStack, edit: LayerEditPhase): EngineUpdate =
        when (edit) {
            LayerEditPhase.IN_FLIGHT -> EngineUpdate.KEEP
            LayerEditPhase.IDLE -> decide(previous, next)
        }
}
