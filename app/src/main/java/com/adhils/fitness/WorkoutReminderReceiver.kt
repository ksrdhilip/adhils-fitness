package com.adhils.fitness

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class WorkoutReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            AndroidWorkoutNotificationManager.ACTION_WORKOUT_PREVIEW ->
                if (AndroidWorkoutNotificationManager.hasReminder(context)) {
                    AndroidWorkoutNotificationManager.sendWorkoutPreviewNotification(context)
                    AndroidWorkoutNotificationManager.scheduleNext(context)
                }
            AndroidWorkoutNotificationManager.ACTION_WIND_DOWN ->
                if (AndroidWorkoutNotificationManager.hasWindDown(context)) {
                    AndroidWorkoutNotificationManager.sendWorkoutPreviewNotification(context, "Time to wind down", "Your evening reminder from ADhils Fitness.")
                    AndroidWorkoutNotificationManager.scheduleWindDown(context)
                }
            AndroidWorkoutNotificationManager.ACTION_FOOD_REMINDER ->
                if (AndroidWorkoutNotificationManager.hasFoodReminders(context)) {
                    if (intent.getBooleanExtra("water", false)) AndroidWorkoutNotificationManager.sendWorkoutPreviewNotification(context, "Water reminder", "Log a glass if you've had one.")
                    else AndroidWorkoutNotificationManager.sendWorkoutPreviewNotification(context, "Meal reminder", "Log your meal while you remember it.")
                    AndroidWorkoutNotificationManager.scheduleFood(context)
                }
            // Alarms don't survive a restart. Only reminders the user still wants are set again.
            Intent.ACTION_BOOT_COMPLETED -> {
                AndroidWorkoutNotificationManager.scheduleNext(context)
                AndroidWorkoutNotificationManager.scheduleWindDown(context)
                AndroidWorkoutNotificationManager.scheduleFood(context)
            }
        }
    }
}
