package com.adhils.fitness

object WorkoutNotificationManager {
    private val week = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

    /** Days use 1 for Monday to 7 for Sunday. Without chosen weekdays the reminder is daily. */
    fun reminderDays(profile: com.adhils.fitness.core.Profile): Set<Int> =
        if (profile.scheduleType == "specific_days" && profile.specificDays.isNotEmpty())
            profile.specificDays.map { week.indexOf(it) + 1 }.filter { it > 0 }.toSet()
        else (1..7).toSet()

    /** Makes the device match the saved choice, which also clears reminders that older versions left behind. */
    fun apply(profile: com.adhils.fitness.core.Profile) {
        if (profile.onboardingComplete && profile.workoutPreviewEnabled) {
            val (h, m) = parseTimeString(profile.workoutPreviewTime)
            PlatformNotification.scheduleReminder(h, m, reminderDays(profile))
        } else PlatformNotification.cancelReminder()
    }

    fun applyWindDown(value: com.adhils.fitness.core.WindDown) = PlatformNotification.setWindDown(value.minute.takeIf { value.enabled })

    fun applyFood(value: com.adhils.fitness.core.NutritionSettings) = PlatformNotification.setFoodReminders(value.mealReminders, value.waterReminders)

    fun sendTest(time: String) = PlatformNotification.sendTestNotification(
        "Reminders are on", "Set for $time. Open ADhils Fitness to review today's suggestion.")
}

fun parseTimeString(timeStr: String): Pair<Int, Int> {
    val isPm = timeStr.contains("PM", ignoreCase = true)
    val isAm = timeStr.contains("AM", ignoreCase = true)
    val clean = timeStr.replace("AM", "", ignoreCase = true).replace("PM", "", ignoreCase = true).trim()
    val parts = clean.split(":")
    var hour = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: 9
    val minute = parts.getOrNull(1)?.trim()?.take(2)?.toIntOrNull() ?: 0
    if (isPm && hour < 12) hour += 12
    if (isAm && hour == 12) hour = 0
    return Pair(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
}
