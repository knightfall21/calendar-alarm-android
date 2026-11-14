package com.example.calendaralarm.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.calendaralarm.R
import com.example.calendaralarm.databinding.ActivityAlarmBinding
import java.util.Date

/** The full-screen alarm shown over the lock screen, with Snooze and Dismiss. */
class AlarmActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAlarmBinding

    private val stoppedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()

        binding = ActivityAlarmBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.alarmTime.text = DateFormat.getTimeFormat(this).format(Date())
        showLabel(intent)

        binding.snooze.setOnClickListener {
            startService(AlarmService.snoozeIntent(this))
            finish()
        }
        binding.dismiss.setOnClickListener {
            startService(AlarmService.dismissIntent(this))
            finish()
        }

        ContextCompat.registerReceiver(
            this,
            stoppedReceiver,
            IntentFilter(AlarmService.ACTION_STOPPED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        // Opened from a stale notification or after the alarm already ended.
        if (!AlarmService.isRinging) finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        showLabel(intent)
    }

    override fun onDestroy() {
        unregisterReceiver(stoppedReceiver)
        super.onDestroy()
    }

    private fun showLabel(intent: Intent?) {
        val label = intent?.getStringExtra(EXTRA_LABEL).orEmpty()
        binding.alarmLabel.text = label.ifBlank { getString(R.string.alarm_default_label) }
    }

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    companion object {
        private const val EXTRA_LABEL = "label"

        fun createIntent(context: Context, label: String): Intent =
            Intent(context, AlarmActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
                .putExtra(EXTRA_LABEL, label)
    }
}
