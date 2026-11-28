package com.jimjim.setlog

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** 촬영 알림. 서버 없이 휴대폰이 다음 시각을 예약한다. 값은 시간 간격이고 0이면 끔 */
object Reminder {
    const val ACTION_CAPTURE = "com.jimjim.setlog.CAPTURE"
    private const val CHANNEL = "capture"

    private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun interval(context: Context) = prefs(context).getInt("interval", 1)

    fun setInterval(context: Context, hours: Int) {
        prefs(context).edit().putInt("interval", hours).apply()
        schedule(context)
    }

    private fun alarm(context: Context) = PendingIntent.getBroadcast(
        context, 0, Intent(context, ReminderReceiver::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    fun schedule(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java)
        manager.cancel(alarm(context))
        val step = interval(context)
        if (step == 0 || Api.token == null) return
        var next = ZonedDateTime.now(ZoneId.of("Asia/Seoul")).truncatedTo(ChronoUnit.HOURS).plusHours(1)
        // 3시간 간격은 하루의 시작(4시)에 맞춘다
        while (Math.floorMod(next.hour - 4, step) != 0) next = next.plusHours(1)
        // 정확한 알람 권한 없이 동작. 절전 상태에서는 몇 분 늦을 수 있다
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toInstant().toEpochMilli(), alarm(context))
    }

    fun show(context: Context) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED && android.os.Build.VERSION.SDK_INT >= 33
        ) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "촬영 알림", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 1,
            Intent(context, MainActivity::class.java).setAction(ACTION_CAPTURE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            1,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("지금 뭐 해?")
                .setContentText("이번 시간을 10초 안에 남겨 보세요")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Api.init(context.applicationContext)
        if (Api.token == null) return
        Reminder.show(context)
        Reminder.schedule(context)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Api.init(context.applicationContext)
        Reminder.schedule(context)
    }
}
