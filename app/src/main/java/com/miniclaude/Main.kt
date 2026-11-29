package com.miniclaude

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

// ---------------------------------------------------------------- экран настроек

class MainActivity : Activity() {
    private lateinit var box: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val sv = ScrollView(this)
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        sv.addView(box)

        label("Mini Claude", 28f)
        button("Запустить") { startPet(null) }
        button("Остановить") { stopService(Intent(this, PetService::class.java)) }
        button("Доступ к уведомлениям (чтобы реагировал)") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        label("Напоминание", 18f)
        val min = edit("Через сколько минут", true)
        val txt = edit("О чём напомнить", false)
        button("Поставить напоминание") {
            val i = Intent(this, PetService::class.java)
                .setAction("timer")
                .putExtra("min", min.text.toString().toIntOrNull() ?: 1)
                .putExtra("text", txt.text.toString().ifBlank { "Время!" })
            startPet(i)
        }

        label("Заметки (тап по талисману показывает по одной)", 18f)
        val note = edit("Новая заметка", false)
        button("Сохранить заметку") {
            val t = note.text.toString().trim()
            if (t.isNotEmpty()) {
                val p = getSharedPreferences("pet", MODE_PRIVATE)
                val old = p.getString("notes", "") ?: ""
                p.edit().putString("notes", if (old.isEmpty()) t else old + "\n" + t).apply()
                note.setText("")
                Toast.makeText(this, "Сохранено", Toast.LENGTH_SHORT).show()
            }
        }
        button("Очистить заметки") {
            getSharedPreferences("pet", MODE_PRIVATE).edit().remove("notes").apply()
        }
        setContentView(sv)
    }

    private fun label(t: String, size: Float) {
        box.addView(TextView(this).apply {
            text = t
            textSize = size
            setPadding(0, 24, 0, 8)
        })
    }

    private fun button(t: String, f: () -> Unit) {
        box.addView(Button(this).apply {
            text = t
            setOnClickListener { f() }
        })
    }

    private fun edit(hint: String, number: Boolean): EditText {
        val e = EditText(this).apply {
            this.hint = hint
            if (number) inputType = InputType.TYPE_CLASS_NUMBER
        }
        box.addView(e)
        return e
    }

    private fun startPet(extra: Intent?) {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        startForegroundService(extra ?: Intent(this, PetService::class.java))
    }
}

// ---------------------------------------------------------------- реакция на уведомления

class NotifListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName == packageName || sbn.isOngoing) return
        PetService.instance?.onNotification()
    }
}

// ---------------------------------------------------------------- талисман

class PetView(ctx: Context) : View(ctx) {
    var sitting = false
    var sleeping = false
    var dancing = false
    var alert = false
    var frame = 0
    var blink = false

    private val cell = ctx.resources.displayMetrics.density * 5f
    private val bodyPaint = Paint().apply { color = 0xFFD97757.toInt() }
    private val eyePaint = Paint().apply { color = 0xFF1F1E1D.toInt() }
    private val alertPaint = Paint().apply { color = 0xFFE5484D.toInt() }
    private val zPaint = Paint().apply { color = 0xFF9AA0A6.toInt() }
    private val PAD = 4

    private val top = arrayOf(
        "..#######..",
        "..#E###E#..",
        "###E###E###",
        "###########",
        "..#######..",
        "..#######.."
    )
    private val legsA = arrayOf("..#.#.#.#..", "..#.#.#.#..")
    private val legsB = arrayOf("..#.....#..", "..#.....#..")
    private val zShape = arrayOf("###", ".#.", "###")

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension((13 * cell).toInt(), (13 * cell).toInt())
    }

    private fun cellAt(c: Canvas, col: Int, row: Int, p: Paint) {
        val x = col * cell
        val y = row * cell
        c.drawRect(x, y, x + cell + 1f, y + cell + 1f, p)
    }

    override fun onDraw(c: Canvas) {
        val sit = sitting || sleeping
        val yOff = when {
            sit -> 3
            frame % 2 == 0 -> 1
            else -> 0
        }
        val shape = top.copyOf()
        if (dancing && frame % 2 == 1) {
            shape[1] = "#.#E###E#.#"
            shape[3] = "..#######.."
        }
        val legs = if (sit) emptyArray<String>() else if (frame % 2 == 0) legsA else legsB
        val closed = blink || sleeping
        for ((r, row) in (shape + legs).withIndex()) {
            for ((i, ch) in row.withIndex()) {
                if (ch == '.') continue
                cellAt(c, i + 1, PAD + r + yOff, if (ch == 'E' && !closed) eyePaint else bodyPaint)
            }
        }
        if (alert) {
            for (r in intArrayOf(0, 1, 3)) cellAt(c, 6, r, alertPaint)
        }
        if (sleeping && (System.currentTimeMillis() / 700) % 2 == 0L) {
            for ((r, row) in zShape.withIndex()) {
                for ((i, ch) in row.withIndex()) {
                    if (ch == '#') cellAt(c, 10 + i, r, zPaint)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- мяч из битых пикселей

class BallView(ctx: Context) : View(ctx) {
    var glitchSeed = 0
    private val cell = ctx.resources.displayMetrics.density * 4f
    private val p = Paint()
    private val shape = arrayOf(".###.", "#####", "#####", "#####", ".###.")
    private val colors = intArrayOf(
        0xFF00E5FF.toInt(), 0xFFFF2BD6.toInt(), 0xFFFFE600.toInt(), 0xFF1F1E1D.toInt()
    )

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension((7 * cell).toInt(), (5 * cell).toInt())
    }

    override fun onDraw(c: Canvas) {
        val rnd = java.util.Random(glitchSeed.toLong())
        val tearRow = if (glitchSeed % 4 == 0) 2 else -1
        for ((r, row) in shape.withIndex()) {
            for ((i, ch) in row.withIndex()) {
                if (ch == '.') continue
                val roll = rnd.nextInt(100)
                if (roll < 7) continue                       // мёртвый пиксель
                var dx = if (r == tearRow) 1 else 0          // «разрыв» строки
                p.color = 0xFFF2F2F2.toInt()
                if (roll < 14) p.color = colors[rnd.nextInt(colors.size)]
                else if (roll < 20) dx += if (rnd.nextBoolean()) 1 else -1
                val x = (i + 1 + dx) * cell
                val y = r * cell
                c.drawRect(x, y, x + cell + 1f, y + cell + 1f, p)
            }
        }
    }
}

// ---------------------------------------------------------------- сервис

class PetService : Service() {
    companion object {
        var instance: PetService? = null
    }

    private lateinit var wm: WindowManager
    private lateinit var pet: PetView
    private lateinit var lp: WindowManager.LayoutParams
    private val handler = Handler(Looper.getMainLooper())

    // состояния: 0 идёт, 1 сидит, 2 спит, 3 танцует, 4 футбол, 5 лазит по краю
    private var state = 0
    private var stateLeft = 100
    private var dir = 1
    private var vy = 0f
    private var tick = 0
    private var alertLeft = 0

    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var moved = false

    private var ball: BallView? = null
    private var blp: WindowManager.LayoutParams? = null
    private var bx = 0f
    private var by = 0f
    private var bvx = 0f
    private var bvy = 0f
    private var ballFloor = 0
    private var kickCool = 0

    private var climbPhase = 0
    private var wallLeft = true

    private var lowWarned = false
    private var wasPlugged: Boolean? = null
    private var lastHour = 0
    private var noteIdx = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "timer") {
            val min = intent.getIntExtra("min", 1)
            val text = intent.getStringExtra("text") ?: "Время!"
            say("Ок, напомню через $min мин", false)
            handler.postDelayed({ remind(text) }, min * 60_000L)
        }
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("pet", "Mini Claude", NotificationManager.IMPORTANCE_MIN)
        )
        val n = Notification.Builder(this, "pet")
            .setContentTitle("Mini Claude")
            .setContentText("Живёт на экране")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }

        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        pet = PetView(this)
        pet.measure(0, 0)
        lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 200
            y = 0
        }
        pet.setOnTouchListener { _, e -> onTouch(e) }
        wm.addView(pet, lp)
        lastHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        handler.post(loop)
    }

    // ---------- вспомогательное

    private fun say(msg: String, long: Boolean) {
        Toast.makeText(
            applicationContext, msg,
            if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
        ).show()
    }

    private fun ground(): Int {
        val dm = resources.displayMetrics
        return dm.heightPixels - pet.measuredHeight - (56 * dm.density).toInt()
    }

    private fun endState() {
        if (state == 4) removeBall()
        if (state == 5) pet.rotation = 0f
    }

    private fun setState(s: Int, left: Int) {
        endState()
        state = s
        stateLeft = left
        if (s == 4) startBall()
        if (s == 5) {
            climbPhase = 0
            wallLeft = Random.nextBoolean()
        }
    }

    private fun pickState() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val night = hour >= 23 || hour < 6
        val r = Random.nextInt(100)
        dir = if (Random.nextBoolean()) 1 else -1
        when {
            night && r < 50 -> setState(2, Random.nextInt(300, 600))
            r < 25 -> setState(0, Random.nextInt(80, 220))
            r < 35 -> setState(1, Random.nextInt(40, 120))
            r < 60 -> setState(4, 650)
            r < 72 -> setState(3, Random.nextInt(80, 150))
            r < 82 -> setState(5, 1)
            r < 92 -> setState(2, Random.nextInt(200, 500))
            else -> setState(0, Random.nextInt(80, 220))
        }
    }

    // ---------- события

    fun onNotification() {
        handler.post {
            alertLeft = 90
            vy = -14f * resources.displayMetrics.density
            if (state == 2 || state == 1) setState(0, 60)
        }
    }

    private fun remind(text: String) {
        setState(3, 300)
        alertLeft = 300
        for (k in 0..2) handler.postDelayed({ say(text, true) }, k * 3500L)
        val v = getSystemService(Vibrator::class.java)
        v?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 300, 200, 300), -1))
    }

    private fun showNote() {
        val notes = (getSharedPreferences("pet", MODE_PRIVATE).getString("notes", "") ?: "")
            .split("\n").filter { it.isNotBlank() }
        if (notes.isEmpty()) return
        say(notes[noteIdx % notes.size], true)
        noteIdx++
    }

    private fun checkSystem() {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (i != null) {
            val scale = max(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / scale
            val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            if (!plugged && level in 0..15 && !lowWarned) {
                lowWarned = true
                alertLeft = 120
                say("Батарея $level%. Покорми меня зарядкой", true)
            }
            if (level > 20) lowWarned = false
            if (plugged && wasPlugged == false) {
                say("Зарядка пошла, ура", false)
                setState(3, 100)
            }
            wasPlugged = plugged
        }
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (h != lastHour) {
            lastHour = h
            if (h == 23) {
                say("Уже 23:00, пора спать", true)
                setState(2, 600)
            } else {
                say("Уже $h:00", false)
                setState(3, 70)
            }
        }
    }

    // ---------- касания

    private fun onTouch(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX; downY = e.rawY
                startX = lp.x; startY = lp.y
                moved = false; dragging = true; vy = 0f
                setState(0, 60)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (e.rawX - downX).toInt()
                val dy = (e.rawY - downY).toInt()
                if (abs(dx) + abs(dy) > 12) moved = true
                lp.x = startX + dx
                lp.y = startY + dy
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                if (!moved) {
                    vy = -16f * resources.displayMetrics.density
                    showNote()
                }
                stateLeft = 40
            }
        }
        return true
    }

    // ---------- футбол

    private fun startBall() {
        val b = BallView(this)
        b.measure(0, 0)
        val l = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        val dm = resources.displayMetrics
        val d = dm.density
        bx = if (lp.x < dm.widthPixels / 2) lp.x + 150 * d else lp.x - 150 * d
        by = ground() - 100 * d
        bvx = 0f
        bvy = 0f
        l.x = bx.toInt()
        l.y = by.toInt()
        wm.addView(b, l)
        ball = b
        blp = l
        kickCool = 0
    }

    private fun removeBall() {
        val b = ball ?: return
        try { wm.removeView(b) } catch (_: Exception) {}
        ball = null
        blp = null
    }

    private fun ballPhysics(g: Int, d: Float) {
        val b = ball ?: return
        val l = blp ?: return
        val dm = resources.displayMetrics
        ballFloor = g + pet.measuredHeight - b.measuredHeight
        val maxBx = dm.widthPixels - b.measuredWidth
        bvy += d * 0.9f
        bx += bvx
        by += bvy
        if (by >= ballFloor) {
            by = ballFloor.toFloat()
            bvy = if (abs(bvy) < d * 2f) 0f else -bvy * 0.6f
            bvx *= 0.92f
        }
        if (bx < 0f) { bx = 0f; bvx = -bvx * 0.8f }
        if (bx > maxBx) { bx = maxBx.toFloat(); bvx = -bvx * 0.8f }
        if (abs(bvx) < 0.3f) bvx = 0f
        b.glitchSeed = tick / 3
        b.invalidate()
        l.x = bx.toInt()
        l.y = by.toInt()
        try { wm.updateViewLayout(b, l) } catch (_: Exception) {}
    }

    private fun footballAI(d: Float): Boolean {
        val b = ball ?: return false
        if (kickCool > 0) { kickCool--; return false }
        val dxc = (bx + b.measuredWidth / 2f) - (lp.x + pet.measuredWidth / 2f)
        if (abs(dxc) > 45 * d) {
            dir = if (dxc > 0) 1 else -1
            lp.x += (dir * d * 3.2f).toInt()
            return true
        }
        if (by > ballFloor - 50 * d) {
            dir = if (dxc >= 0) 1 else -1
            bvx = dir * d * (9f + Random.nextFloat() * 7f)
            bvy = -d * (7f + Random.nextFloat() * 7f)
            vy = -d * 8f
            kickCool = 30
        }
        return false
    }

    // ---------- лазание по краю экрана

    private fun climbStep(g: Int, maxX: Int, d: Float): Boolean {
        val target = if (wallLeft) 0 else maxX
        when (climbPhase) {
            0 -> {
                dir = if (lp.x < target) 1 else -1
                lp.x += (dir * d * 3f).toInt()
                if (abs(lp.x - target) <= d * 3) {
                    lp.x = target
                    climbPhase = 1
                    pet.rotation = if (wallLeft) 90f else -90f
                }
            }
            1 -> {
                lp.y -= (d * 2.5f).toInt()
                if (lp.y <= max(0, g - (280 * d).toInt())) climbPhase = 2
            }
            else -> {
                lp.y += (d * 2.5f).toInt()
                if (lp.y >= g) {
                    lp.y = g
                    pet.rotation = 0f
                    pickState()
                }
            }
        }
        return true
    }

    // ---------- главный цикл

    private val loop = object : Runnable {
        override fun run() {
            val dm = resources.displayMetrics
            val d = dm.density
            val g = ground()
            val maxX = dm.widthPixels - pet.measuredWidth
            var moving = false

            if (state == 4) ballPhysics(g, d)

            if (!dragging) {
                if (state == 5) {
                    moving = climbStep(g, maxX, d)
                } else {
                    if (lp.y > g) lp.y = g
                    if (lp.x > maxX) lp.x = maxX
                    if (lp.x < 0) lp.x = 0
                    if (lp.y < g || vy < 0f) {
                        moving = true
                        vy += d * 1.4f
                        lp.y = (lp.y + vy).toInt()
                        if (lp.y >= g) { lp.y = g; vy = 0f }
                    } else {
                        stateLeft--
                        if (stateLeft <= 0) pickState()
                        when (state) {
                            0 -> {
                                moving = true
                                lp.x += (dir * d * 2.5f).toInt()
                                if (lp.x <= 0) { lp.x = 0; dir = 1 }
                                if (lp.x >= maxX) { lp.x = maxX; dir = -1 }
                            }
                            4 -> moving = footballAI(d)
                        }
                    }
                }
            }

            tick++
            if (tick % 150 == 0) checkSystem()
            if (alertLeft > 0) alertLeft--

            val onGround = !dragging && vy == 0f && lp.y >= g && state != 5
            pet.sitting = onGround && state == 1
            pet.sleeping = onGround && state == 2
            pet.dancing = onGround && state == 3
            pet.alert = alertLeft > 0
            pet.frame = when {
                pet.dancing -> tick / 6
                moving || dragging -> tick / 4
                else -> 0
            }
            pet.blink = tick % 90 < 4
            pet.invalidate()
            try { wm.updateViewLayout(pet, lp) } catch (_: Exception) {}
            handler.postDelayed(this, 33)
        }
    }

    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        removeBall()
        try { wm.removeView(pet) } catch (_: Exception) {}
        super.onDestroy()
    }
}
