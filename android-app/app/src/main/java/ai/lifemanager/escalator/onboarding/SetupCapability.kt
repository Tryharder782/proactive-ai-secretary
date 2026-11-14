package ai.lifemanager.escalator.onboarding

import ai.lifemanager.escalator.R

enum class SetupCapability(val titleRes: Int, val descriptionRes: Int, val actionRes: Int) {
    MICROPHONE(R.string.setup_microphone, R.string.setup_microphone_description, R.string.setup_microphone_action),
    NOTIFICATIONS(R.string.setup_notifications, R.string.setup_notifications_description, R.string.setup_notifications_action),
    LOCAL_NETWORK(R.string.setup_local_network, R.string.setup_local_network_description, R.string.setup_local_network_action),
    EXACT_ALARMS(R.string.setup_exact_alarms, R.string.setup_exact_alarms_description, R.string.setup_exact_alarms_action),
    FULL_SCREEN(R.string.setup_full_screen, R.string.setup_full_screen_description, R.string.setup_full_screen_action),
    OVERLAY(R.string.setup_overlay, R.string.setup_overlay_description, R.string.setup_overlay_action),
    ASSISTANT(R.string.setup_assistant, R.string.setup_assistant_description, R.string.setup_assistant_action),
    BATTERY(R.string.setup_battery, R.string.setup_battery_description, R.string.setup_battery_action)
}
