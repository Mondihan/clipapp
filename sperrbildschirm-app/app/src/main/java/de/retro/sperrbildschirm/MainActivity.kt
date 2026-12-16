package de.retro.sperrbildschirm

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var statusView: TextView
    private val fields = LinkedHashMap<String, EditText>()

    private val tick = object : Runnable {
        override fun run() {
            val s = Prefs.get(this@MainActivity, "status")
            statusView.text = if (s.isBlank()) "Noch nichts passiert." else s
            handler.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val d = resources.displayMetrics.density
        val pad = (16 * d).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        root.addView(TextView(this).apply {
            text = "Sperrbildschirm"
            textSize = 24f
        })
        root.addView(TextView(this).apply {
            text = "Jeden Tag ein neues Retro-Paint-Bild mit zufälliger Schrift und zufälligem Clipart von deinem Server."
            setPadding(0, (8 * d).toInt(), 0, (12 * d).toInt())
        })

        addField(root, "fontsUrl", "Ordner mit Schriften (WebDAV-Adresse)",
            "https://u123456.your-storagebox.de/Schriften/", false)
        addField(root, "clipUrl", "Ordner mit Clipart (WebDAV-Adresse)",
            "https://u123456.your-storagebox.de/Clipart/", false)
        addField(root, "user", "Benutzername", "NAME", false)
        addField(root, "pass", "Passwort", "xxxxx-xxxxx-xxxxx-xxxxx-xxxxx", true)

        addField(root, "zoom", "Zoom-Ausgleich (1.10 = Standard, 1.00 = aus)", "1.10", false)
        fields["zoom"]?.let { if (it.text.isBlank()) it.setText("1.10") }
        addField(root, "alsoHome", "Auch Startbildschirm setzen (1 = ja, 0 = nein)", "0", false)
        addField(root, "runTime", "Uhrzeit für das neue Bild (hh:mm)", "06:40", false)
        fields["runTime"]?.let { if (it.text.isBlank()) it.setText("06:40") }

        root.addView(Button(this).apply {
            text = "Speichern und täglich aktivieren"
            setOnClickListener { saveAndStart() }
        })
        root.addView(Button(this).apply {
            text = "Neu würfeln (jetzt anderes Bild)"
            setOnClickListener {
                fields["zoom"]?.let { z -> Prefs.put(this@MainActivity, "zoom", z.text.toString().trim()) }
                enqueueNow(force = false, reroll = true)
            }
        })

        root.addView(Button(this).apply {
            text = "Dateiliste vom Server neu einlesen"
            setOnClickListener { enqueueNow(force = true, reroll = false) }
        })
        root.addView(Button(this).apply {
            text = "Akku-Optimierung für die App ausschalten"
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (e: Exception) {
                    // Einstellungsseite nicht verfügbar
                }
            }
        })

        statusView = TextView(this).apply {
            setPadding(0, (16 * d).toInt(), 0, 0)
            textSize = 15f
        }
        root.addView(statusView)

        if (Prefs.get(this, "fontsUrl").isNotBlank() && Prefs.get(this, "pass").isNotBlank()) {
            DailyAlarm.schedule(this)
            DailyAlarm.scheduleReapply(this)
            schedulePeriodicKeep()
            scheduleReapplyCycle()
            if (Prefs.getLong(this, "lastDay") != java.time.LocalDate.now().toEpochDay()) {
                DailyAlarm.enqueueRun(this)
            } else {
                // Android hat den Sperrbildschirm vielleicht zurückgesetzt: Bild erneut anlegen
                DailyAlarm.enqueueReapply(this)
            }
        }

        setContentView(ScrollView(this).apply {
            addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
    }

    private fun addField(root: LinearLayout, key: String, label: String, hint: String, password: Boolean) {
        root.addView(TextView(this).apply {
            text = label
            setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
        })
        val edit = EditText(this).apply {
            this.hint = hint
            setSingleLine(true)
            inputType = if (password) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            }
            setText(Prefs.get(this@MainActivity, key))
        }
        fields[key] = edit
        root.addView(edit)
    }

    private fun saveAndStart() {
        fields["fontsUrl"]?.let { Prefs.put(this, "fontsUrl", WallpaperJob.normUrl(it.text.toString())) }
        fields["clipUrl"]?.let { Prefs.put(this, "clipUrl", WallpaperJob.normUrl(it.text.toString())) }
        fields["user"]?.let { Prefs.put(this, "user", it.text.toString().trim()) }
        fields["pass"]?.let { Prefs.put(this, "pass", it.text.toString().trim()) }
        fields["zoom"]?.let { Prefs.put(this, "zoom", it.text.toString().trim()) }
        fields["alsoHome"]?.let { Prefs.put(this, "alsoHome", it.text.toString().trim()) }
        fields["runTime"]?.let { Prefs.put(this, "runTime", it.text.toString().trim()) }
        Prefs.putLong(this, "lastDay", 0L)
        schedulePeriodic()
        DailyAlarm.schedule(this)
        DailyAlarm.scheduleReapply(this)
        scheduleReapplyCycle()
        enqueueNow(force = true, reroll = false)
    }

    private fun enqueueNow(force: Boolean, reroll: Boolean) {
        Prefs.put(this, "status", "Gestartet …")
        val req = OneTimeWorkRequestBuilder<DailyWorker>()
            .setInputData(Data.Builder().putBoolean("force", force).putBoolean("reroll", reroll).build())
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(this).enqueue(req)
    }

    /** Einmal täglich, erster Lauf kurz nach Mitternacht. */
    private fun schedulePeriodic() {
        val now = LocalDateTime.now()
        val (h, min) = DailyAlarm.runTime(this)
        var next = now.toLocalDate().atTime(h, min)
        if (!next.isAfter(now.plusMinutes(5))) next = next.plusDays(1)
        val delayMin = Duration.between(now, next).toMinutes()
        val req = PeriodicWorkRequestBuilder<DailyWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delayMin, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("daily", ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    /** Prüft stündlich, ob das Bild noch hängt, und setzt es sonst erneut. */
    private fun scheduleReapplyCycle() {
        val req = PeriodicWorkRequestBuilder<DailyWorker>(1, TimeUnit.HOURS)
            .setInputData(Data.Builder().putBoolean("reapply", true).build())
            .build()
        WorkManager.getInstance(this)
            .enqueueUniquePeriodicWork("reapply-cycle", ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    private fun schedulePeriodicKeep() {
        val now = LocalDateTime.now()
        val (h, min) = DailyAlarm.runTime(this)
        var next = now.toLocalDate().atTime(h, min)
        if (!next.isAfter(now.plusMinutes(5))) next = next.plusDays(1)
        val delayMin = Duration.between(now, next).toMinutes()
        val req = PeriodicWorkRequestBuilder<DailyWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delayMin, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("daily", ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    override fun onResume() {
        super.onResume()
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }
}
