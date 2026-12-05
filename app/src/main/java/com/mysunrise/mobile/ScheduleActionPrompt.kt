package com.mysunrise.mobile

internal enum class ScheduleActionPromptMode(val label: String, val prompt: String?) {
    NORMAL("일반", "할 수 있는 작은 행동 하나부터 시작해 보세요."),
    DIRECT("직설", "첫 행동 하나를 정하고 바로 시작하세요."),
    OFF("끄기", null);

    companion object {
        // Old installations had no extra action text.
        fun decode(value: String?): ScheduleActionPromptMode =
            entries.firstOrNull { it.name == value } ?: OFF
    }
}

// No schedule text, identity or inference is needed to choose a fixed prompt.
// Show it only on the initial delivery of an unstarted occurrence.
internal fun scheduleActionPrompt(
    mode: ScheduleActionPromptMode,
    quietNow: Boolean,
    restDay: Boolean,
    statusUpdate: Boolean,
    hasProgress: Boolean,
    snoozed: Boolean,
): String? {
    if (quietNow || restDay || statusUpdate || hasProgress || snoozed) return null
    return mode.prompt
}
