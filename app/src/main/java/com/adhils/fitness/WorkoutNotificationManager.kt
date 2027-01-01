package com.adhils.fitness

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.util.Calendar

object AndroidWorkoutNotificationManager {
    const val CHANNEL_ID = "adhils_workout_previews"
    const val NOTIFICATION_ID_PREVIEW = 1001
    const val ALARM_REQUEST_CODE = 2001
    const val ACTION_WORKOUT_PREVIEW = "com.adhils.fitness.ACTION_WORKOUT_PREVIEW"

    /**
     * Creates the high-importance Notification Channel for workout previews.
     */
    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "Workout Previews & Reminders"
            val descriptionText = "Daily preview notifications for your scheduled training days"
            val importance = NotificationManager.IMPORTANCE_HIGH
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
                enableLights(true)
                lightColor = AndroidColor.RED
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 250, 150, 250)
                lockscreenVisibility = NotificationCompat.VISIBILITY_PRIVATE
            }
            val notificationManager: NotificationManager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    /**
     * Checks if notification permissions are granted and notifications are enabled for the app.
     */
    fun hasNotificationPermission(context: Context): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) {
            return false
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    /**
     * Dispatches an immediate workout preview notification (e.g. confirmation or scheduled alarm trigger).
     */
    fun sendWorkoutPreviewNotification(
        context: Context,
        title: String = "Your suggestion for today is ready",
        message: String = "Open ADhils Fitness to review today's workout or rest day."
    ) {
        createNotificationChannel(context)

        if (!hasNotificationPermission(context)) {
            android.util.Log.w("WorkoutNotification", "Cannot post notification: permission not granted")
            return
        }

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("NAV_ROUTE", "today")
        }

        val contentPendingIntent = PendingIntent.getActivity(
            context,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setColor(0xFFFF2D55.toInt())
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(title)
                    .bigText(message)
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .addAction(R.drawable.ic_launcher, "Open", contentPendingIntent)

        try {
            val notificationManager = NotificationManagerCompat.from(context)
            notificationManager.notify(NOTIFICATION_ID_PREVIEW, builder.build())
        } catch (e: SecurityException) {
            android.util.Log.e("WorkoutNotification", "SecurityException posting notification", e)
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("workout_reminder", Context.MODE_PRIVATE)
    fun hasReminder(context: Context) = prefs(context).contains("days")

    /** Remembers the user's choice so it can be honoured after a restart. Days use 1 for Monday to 7 for Sunday. */
    fun saveReminder(context: Context, hour: Int, minute: Int, days: Set<Int>) {
        if (days.isEmpty()) return clearReminder(context)
        prefs(context).edit().putInt("hour", hour).putInt("minute", minute).putString("days", days.sorted().joinToString(",")).commit()
        scheduleNext(context)
    }
    fun clearReminder(context: Context) {
        prefs(context).edit().remove("hour").remove("minute").remove("days").commit()
        cancelWorkoutPreview(context)
    }

    const val ACTION_WIND_DOWN = "com.adhils.fitness.ACTION_WIND_DOWN"
    private fun windDownIntent(context: Context, flags: Int) = PendingIntent.getBroadcast(context, ALARM_REQUEST_CODE + 1,
        Intent(context, WorkoutReminderReceiver::class.java).apply { action = ACTION_WIND_DOWN }, flags or PendingIntent.FLAG_IMMUTABLE)
    fun hasWindDown(context: Context) = prefs(context).contains("wind_down")
    fun setWindDown(context: Context, minuteOfDay: Int?) {
        prefs(context).edit().apply { if (minuteOfDay == null) remove("wind_down") else putInt("wind_down", minuteOfDay) }.commit()
        scheduleWindDown(context)
    }
    fun scheduleWindDown(context: Context) {
        val alarms = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        if (!hasWindDown(context)) {
            windDownIntent(context, PendingIntent.FLAG_NO_CREATE)?.let { alarms.cancel(it); it.cancel() }
            return
        }
        val minute = prefs(context).getInt("wind_down", 0)
        val next = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, minute / 60); set(Calendar.MINUTE, minute % 60); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.timeInMillis, windDownIntent(context, PendingIntent.FLAG_UPDATE_CURRENT))
    }

    const val ACTION_FOOD_REMINDER = "com.adhils.fitness.ACTION_FOOD_REMINDER"
    private fun minutes(context: Context, name: String) = prefs(context).getString(name, null)?.split(",")?.mapNotNull { it.toIntOrNull() }?.toSet().orEmpty()
    private fun foodIntent(context: Context, water: Boolean, flags: Int) = PendingIntent.getBroadcast(context, ALARM_REQUEST_CODE + 2,
        Intent(context, WorkoutReminderReceiver::class.java).apply { action = ACTION_FOOD_REMINDER; putExtra("water", water) }, flags or PendingIntent.FLAG_IMMUTABLE)
    fun hasFoodReminders(context: Context) = minutes(context, "meal_minutes").isNotEmpty() || minutes(context, "water_minutes").isNotEmpty()
    fun setFoodReminders(context: Context, meals: Set<Int>, water: Set<Int>) {
        prefs(context).edit().putString("meal_minutes", meals.joinToString(",")).putString("water_minutes", water.joinToString(",")).commit()
        scheduleFood(context)
    }
    /** One alarm for whichever reminder is next. The one after is set when it goes off. */
    fun scheduleFood(context: Context) {
        val alarms = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val all = minutes(context, "meal_minutes").map { it to false } + minutes(context, "water_minutes").map { it to true }
        if (all.isEmpty()) { foodIntent(context, false, PendingIntent.FLAG_NO_CREATE)?.let { alarms.cancel(it); it.cancel() }; return }
        val now = System.currentTimeMillis()
        val (at, water) = all.map { (minute, water) -> Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, minute / 60); set(Calendar.MINUTE, minute % 60); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now) add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis to water }.minBy { it.first }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, foodIntent(context, water, PendingIntent.FLAG_UPDATE_CURRENT))
    }

    /** Sets one alarm for the next chosen day, or none if reminders are off. */
    fun scheduleNext(context: Context) {
        val saved = prefs(context)
        val days = saved.getString("days", null)?.split(",")?.mapNotNull { it.toIntOrNull() }?.toSet() ?: return cancelWorkoutPreview(context)
        val calendar = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, saved.getInt("hour", 9))
            set(Calendar.MINUTE, saved.getInt("minute", 0))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }
        // Calendar counts from Sunday = 1.
        repeat(7) { if ((calendar.get(Calendar.DAY_OF_WEEK) + 5) % 7 + 1 !in days) calendar.add(Calendar.DAY_OF_YEAR, 1) }

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            Intent(context, WorkoutReminderReceiver::class.java).apply { action = ACTION_WORKOUT_PREVIEW },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, calendar.timeInMillis, pendingIntent)
    }

    /**
     * Cancels any previously scheduled workout preview alarm.
     */
    fun cancelWorkoutPreview(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, WorkoutReminderReceiver::class.java).apply {
            action = ACTION_WORKOUT_PREVIEW
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pendingIntent != null) {
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
    }

    /**
     * Opens system notification settings for this application.
     */
    fun openNotificationSettings(context: Context) {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
