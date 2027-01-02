package com.tapprentice.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Path
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.provider.AlarmClock
import android.text.format.Formatter
import android.provider.CalendarContract
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat
import com.tapprentice.app
import com.tapprentice.agent.ActionResult
import com.tapprentice.agent.AgentAction
import com.tapprentice.agent.Bounds
import com.tapprentice.agent.CommandRouter
import com.tapprentice.agent.DeviceFact
import com.tapprentice.agent.InstalledApp
import com.tapprentice.agent.PhoneKey
import com.tapprentice.agent.ScreenPort
import com.tapprentice.agent.ScreenSerializer
import com.tapprentice.agent.ScreenSnapshot
import com.tapprentice.agent.ScrollDirection
import com.tapprentice.agent.SettingsPanel
import com.tapprentice.agent.UiElement
import com.tapprentice.agent.UiNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap
import java.time.ZoneId
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/**
 * Reads and operates the screen for the agent. It does nothing until the user starts a session.
 */
class ScreenAgentService : AccessibilityService(), ScreenPort {

    private val session by lazy { app.session }
    private lateinit var overlay: AgentOverlay
    private lateinit var button: FloatingButton
    private val scope = MainScope()
    /** Locked, or with the screen off. */
    private val locked = MutableStateFlow(false)
    private val lockWatch = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            locked.value = when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> true
                Intent.ACTION_USER_PRESENT -> false
                else -> getSystemService(KeyguardManager::class.java).isKeyguardLocked
            }
        }
    }

    @Volatile private var lastEventAt = 0L
    private var liveNodes: List<AccessibilityNodeInfo> = emptyList()
    private var captureId = 0L

    override fun onServiceConnected() {
        overlay = AgentOverlay(this, session)
        button = FloatingButton(this, app.settings.buttonPlace, onPlaced = { app.settings.buttonPlace = it }) { session.startTalking(fromButton = true) }
        _connected.value = this
        locked.value = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val changes = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT) }
        // These come from the system's interface, which counts as another app, and nobody else may send them.
        ContextCompat.registerReceiver(this, lockWatch, changes, ContextCompat.RECEIVER_EXPORTED)
        scope.launch {
            // Not where the panel, the recorder or Tapprentice itself is, and not for whoever picks up a locked phone.
            combine(app.settings.button, session.ui, app.recording.active, app.inFront, locked) { on, ui, recording, inFront, locked ->
                on && !ui.active && ui.comingUp == null && !recording && !inFront && !locked
            }.distinctUntilChanged().collect { if (it) button.show() else button.hide() }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName != packageName) lastEventAt = SystemClock.uptimeMillis()
        app.recording.onEvent(event)
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED && ::button.isInitialized) button.settle()
    }

    override fun onInterrupt() = session.stopTask()

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun disconnect() {
        if (_connected.value !== this) return
        _connected.value = null
        session.endSession()
        app.recording.stop()
        overlay.hide()
        scope.cancel()
        button.hide()
        runCatching { unregisterReceiver(lockWatch) }
        liveNodes = emptyList()
    }

    /** Android can drop its side of the connection, for example during an app update, without telling us. */
    val isAlive: Boolean get() = serviceInfo != null

    fun showOverlay() = overlay.show()
    fun hideOverlay() = overlay.hide()

    // ── Seeing ────────────────────────────────────────────────────────────────

    override suspend fun observe(): ScreenSnapshot? = withContext(Dispatchers.Default) {
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) return@withContext unreadable("the phone is locked")
        val front = appRoot()?.packageName?.toString()
        readHidden(front != null && front in hiding)
        val seen = read()
        if (seen == null || front == null || front in hiding || !looksHidden(seen)) return@withContext seen
        // Some apps, like Zomato, hide parts from assistants, even the search box. Look once more with those included.
        readHidden(true)
        val all = read()
        if (all != null && usable(all) > usable(seen)) {
            hiding += front
            Log.i(TAG, "Reading hidden parts of $front: ${usable(seen)} -> ${usable(all)} controls")
            return@withContext all
        }
        readHidden(false)
        read()
    }

    /** Apps where the normal view leaves out what is needed. */
    private val hiding: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private fun usable(s: ScreenSnapshot) = s.elements.count { it.id > 0 && !it.scrollable && it.hasReadableLabel } + if (s.elements.any { it.editable }) 1 else 0

    /** Hardly anything to use, many controls without a name, or a keyboard without a field. */
    private fun looksHidden(s: ScreenSnapshot) = usable(s) < FEW_CONTROLS || s.elements.count { it.id > 0 && !it.hasReadableLabel } >= FEW_CONTROLS ||
        (keyboard() != null && s.elements.none { it.editable })

    private fun readHidden(on: Boolean) {
        val info = serviceInfo ?: return
        val flag = AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        val flags = if (on) info.flags or flag else info.flags and flag.inv()
        if (flags != info.flags) serviceInfo = info.apply { this.flags = flags }
    }

    private fun read(): ScreenSnapshot? {
        // Android caches views per service. Never plan from a stale copy.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) clearCache()
        val root = appRoot() ?: return unreadable("the front app did not share its content")
        val nodes = ArrayList<AccessibilityNodeInfo>(256)
        val front = copy(root, nodes, 0) ?: return null
        val panes = otherPanes(root).mapNotNull { copy(it, nodes, 0) }
        val tree = if (panes.isEmpty()) front else UiNode(handle = -1, bounds = front.bounds, children = (panes + front).sortedBy { it.bounds.left })
        val pkg = root.packageName?.toString().orEmpty()
        val size = screenSize()
        val id = ++captureId
        liveNodes = nodes
        return ScreenSerializer.snapshot(tree, pkg, labelOf(pkg), size.first, size.second, id, maxElements = 150, maxChars = 10_000)
    }

    private fun unreadable(why: String): ScreenSnapshot? {
        Log.w(TAG, "Can't read the screen: $why, connected=$isAlive")
        return null
    }

    /** The front app window. Our own overlay and the keyboard are separate windows and are skipped. */
    private fun appRoot(): AccessibilityNodeInfo? {
        val candidates = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val front = candidates.firstOrNull { it.isFocused } ?: candidates.firstOrNull { it.isActive } ?: candidates.maxByOrNull { it.layer }
        return front?.root ?: rootInActiveWindow?.takeIf { it.packageName != packageName }
    }

    /**
     * On tablets and foldables an app can show two pages side by side, each in its own window. Only windows
     * beside the front one count. What lies behind a dialog can't be used and must not be offered.
     */
    private fun otherPanes(front: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val area = android.graphics.Rect().also(front::getBoundsInScreen)
        return windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.id != front.windowId }
            .filter { w -> android.graphics.Rect().also(w::getBoundsInScreen).let { !it.isEmpty && !android.graphics.Rect.intersects(it, area) } }
            .mapNotNull { it.root }.filter { it.packageName == front.packageName }
    }

    private fun copy(node: AccessibilityNodeInfo, into: MutableList<AccessibilityNodeInfo>, depth: Int): UiNode? {
        if (into.size >= MAX_NODES || depth > MAX_DEPTH) return null
        val handle = into.size
        into += node
        val r = android.graphics.Rect().also(node::getBoundsInScreen)
        val children = (0 until node.childCount).mapNotNull { i -> node.getChild(i)?.let { copy(it, into, depth + 1) } }
        return UiNode(
            handle = handle,
            className = node.className?.toString().orEmpty(),
            text = if (node.isShowingHintText) null else node.text?.toString(),
            description = node.contentDescription?.toString(),
            hint = node.hintText?.toString(),
            viewId = node.viewIdResourceName,
            bounds = Bounds(r.left, r.top, r.right, r.bottom),
            clickable = node.isClickable,
            sliderPercent = sliderPercent(node),
            longClickable = node.isLongClickable,
            editable = node.isEditable,
            scrollable = node.isScrollable,
            checkable = node.isCheckable,
            checked = node.isChecked,
            enabled = node.isEnabled,
            password = node.isPassword,
            focused = node.isFocused,
            visible = node.isVisibleToUser,
            children = children,
        )
    }

    /** Sliders are not marked clickable, so only this shows that they can be used. */
    private fun sliderPercent(node: AccessibilityNodeInfo): Int? {
        val range = node.rangeInfo ?: return null
        if (range.max <= range.min || AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS !in node.actionList) return null
        return ((range.current - range.min) * 100 / (range.max - range.min)).roundToInt().coerceIn(0, 100)
    }

    override suspend fun screenshot(): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return overlay.whileHidden {
            val bitmap = suspendCancellableCoroutine<Bitmap?> { cont ->
                takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val copy = result.hardwareBuffer.use { buffer ->
                            Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                        }
                        if (cont.isActive) cont.resume(copy)
                    }

                    override fun onFailure(errorCode: Int) {
                        Log.w(TAG, "Screenshot failed: $errorCode")
                        if (cont.isActive) cont.resume(null)
                    }
                })
            }
            bitmap?.let { withContext(Dispatchers.Default) { encode(it) } }
        }
    }

    private fun encode(full: Bitmap): ByteArray {
        val scale = MAX_IMAGE_EDGE.toFloat() / maxOf(full.width, full.height)
        val small = if (scale < 1f) {
            Bitmap.createScaledBitmap(full, (full.width * scale).toInt(), (full.height * scale).toInt(), true)
        } else full
        return ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    override suspend fun settle() {
        val start = SystemClock.uptimeMillis()
        delay(MIN_SETTLE)
        while (SystemClock.uptimeMillis() - start < MAX_SETTLE && SystemClock.uptimeMillis() - lastEventAt < QUIET) delay(50)
    }

    override fun deviceFact(fact: DeviceFact): String = when (fact) {
        DeviceFact.ANDROID_VERSION -> "This phone runs Android ${Build.VERSION.RELEASE}."
        DeviceFact.PHONE_MODEL -> "This is a ${Build.MANUFACTURER.replaceFirstChar(Char::uppercase)} ${Build.MODEL.removePrefix(Build.MANUFACTURER).trim()}."
        DeviceFact.BATTERY_LEVEL ->
            "The battery is at ${getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)}%."
        DeviceFact.STORAGE -> StatFs(Environment.getDataDirectory().path).let {
            "${Formatter.formatFileSize(this, it.availableBytes)} is free of ${Formatter.formatFileSize(this, it.totalBytes)} available to apps and files."
        }
    }

    /** Covers phone calls and calls in apps such as WhatsApp or Meet, without needing phone permissions. */
    override fun isUserBusy(): Boolean = getSystemService(AudioManager::class.java).mode in CALL_MODES

    override fun highlight(element: UiElement?) = overlay.highlight(element?.bounds)

    /** Reading a label opens that app's resources, which takes seconds for a full phone. */
    private val labels = ConcurrentHashMap<String, String>()

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        labels.clear() // the language may have changed
        app.recording.onTurned()
        if (::button.isInitialized) button.settle()
    }

    override fun apps(): List<InstalledApp> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(launcher, 0)
            // Drive, Docs and Sheets share one class name, and so do Chrome and Brave, so the package is part of the key.
            .map { app -> InstalledApp(labels.getOrPut("${app.activityInfo.packageName}/${app.activityInfo.name}") { app.loadLabel(packageManager).toString() }, app.activityInfo.packageName) }
            .distinctBy { it.packageName }
    }

    // ── Acting ────────────────────────────────────────────────────────────────

    override suspend fun perform(action: AgentAction, screen: ScreenSnapshot): ActionResult = try {
        when (action) {
            is AgentAction.OpenApp -> openApp(action.name)
            // Without CLEAR_TASK Android may show whatever Settings page was open last instead.
            is AgentAction.OpenSettings -> launch(Intent(settingsAction(action.panel)).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK))
            is AgentAction.Tap -> withNode(action.id, screen) { node, e -> click(node, e) }
            is AgentAction.LongPress -> withNode(action.id, screen) { node, e ->
                done(node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) || press(e.bounds.centerX, e.bounds.centerY, 700))
            }
            is AgentAction.TapPoint -> done(press(action.x * screen.width / 1000, action.y * screen.height / 1000, 60))
            is AgentAction.Type -> withNode(action.id, screen) { node, _ -> type(node, action) }
            is AgentAction.Scroll -> scroll(action, screen)
            is AgentAction.Phone -> press(action.key)
            is AgentAction.Swipe -> swipe(action.direction)
            is AgentAction.ScrollToEnd -> scrollToEnd(action.direction)
            is AgentAction.DoubleTap -> doubleTap(action.id?.let(screen::element)?.bounds)
            is AgentAction.Zoom -> zoom(action.closer)
            AgentAction.Refresh -> openArea().let { (w, h) -> done(gesture(w / 2, h * 35 / 100, w / 2, h * 85 / 100, 450)) }
            AgentAction.PressEnter -> pressEnter()
            is AgentAction.ClearText -> withNode(action.id, screen) { node, _ ->
                val empty = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "") }
                done(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, empty))
            }
            is AgentAction.SetSlider -> withNode(action.id, screen) { node, e -> slide(node, e, action.percent) }
            AgentAction.Back -> done(performGlobalAction(GLOBAL_ACTION_BACK))
            AgentAction.Home -> done(performGlobalAction(GLOBAL_ACTION_HOME))
            AgentAction.Wait -> { delay(1500); ActionResult(true) }
            is AgentAction.SetTimer -> launch(
                Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, action.seconds)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            )
            is AgentAction.AddEvent -> launch(eventIntent(action))
            is AgentAction.Ask, is AgentAction.Done, is AgentAction.GiveUp -> ActionResult(true)
        }
    } catch (e: android.content.ActivityNotFoundException) {
        ActionResult(false, "no app on this phone can do that")
    } catch (e: SecurityException) {
        Log.w(TAG, "Action refused", e)
        ActionResult(false, "Android did not allow it")
    }

    private suspend fun withNode(
        id: Int,
        screen: ScreenSnapshot,
        block: suspend (AccessibilityNodeInfo, UiElement) -> ActionResult,
    ): ActionResult {
        val element = screen.element(id) ?: return ActionResult(false, "it is not on the screen")
        val node = if (screen.captureId == captureId) liveNodes.getOrNull(element.handle) else null
        if (node == null || !node.refresh() || !node.isVisibleToUser) return ActionResult(false, "it is no longer on the screen")
        if (!node.isEnabled) return ActionResult(false, "it is disabled")
        return block(node, element)
    }

    private suspend fun click(node: AccessibilityNodeInfo, e: UiElement): ActionResult {
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return ActionResult(true)
        return done(press(e.bounds.centerX, e.bounds.centerY, 60))
    }

    private suspend fun type(node: AccessibilityNodeInfo, action: AgentAction.Type): ActionResult {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, action.text) }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return ActionResult(false, "the field refused the text, tap it first")
        if (!action.submit) return ActionResult(true)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ActionResult(false, "typed it, but this Android version can't press Enter")
        delay(200)
        val sent = node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        return if (sent) ActionResult(true) else ActionResult(false, "typed it, but the field has no Enter key action")
    }

    private suspend fun scroll(action: AgentAction.Scroll, screen: ScreenSnapshot): ActionResult {
        val target = action.id?.let(screen::element)?.takeIf { it.scrollable }
            ?: screen.elements.filter { it.scrollable }.maxByOrNull { it.bounds.area }
        val node = target?.let { liveNodes.getOrNull(it.handle) }?.takeIf { screen.captureId == captureId && it.refresh() }
        val vertical = action.direction == ScrollDirection.DOWN || action.direction == ScrollDirection.UP
        if (node != null && vertical) {
            val a = if (action.direction == ScrollDirection.DOWN) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (node.performAction(a)) return ActionResult(true)
        }
        val (w, h) = openArea()
        val whole = target?.bounds ?: Bounds(0, h / 5, w, h * 4 / 5)
        // Only the part above the keyboard. A scroll across the keys would be taken for swipe typing.
        val b = whole.copy(bottom = minOf(whole.bottom, h))
        if (b.height < h / 10) return ActionResult(false, "the keyboard covers it")
        val dx = b.width * 3 / 10
        val dy = b.height * 3 / 10
        val (fx, fy) = when (action.direction) {
            ScrollDirection.DOWN -> 0 to dy
            ScrollDirection.UP -> 0 to -dy
            ScrollDirection.LEFT -> -dx to 0
            ScrollDirection.RIGHT -> dx to 0
        }
        return done(gesture(b.centerX + fx, b.centerY + fy, b.centerX - fx, b.centerY - fy, 300))
    }

    /** Works on the phone itself, so it is the same in every app. */
    private suspend fun press(key: PhoneKey): ActionResult {
        val audio = getSystemService(AudioManager::class.java)
        fun media(code: Int): ActionResult {
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            return ActionResult(true)
        }
        fun volume(direction: Int, times: Int = 1): ActionResult {
            repeat(times) { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI) }
            return ActionResult(true)
        }
        return when (key) {
            PhoneKey.RECENTS -> done(performGlobalAction(GLOBAL_ACTION_RECENTS))
            PhoneKey.PREVIOUS_APP -> {
                val first = performGlobalAction(GLOBAL_ACTION_RECENTS)
                delay(600)
                done(first && performGlobalAction(GLOBAL_ACTION_RECENTS))
            }
            PhoneKey.NOTIFICATIONS -> done(performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS))
            PhoneKey.QUICK_SETTINGS -> done(performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS))
            PhoneKey.LOCK -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) done(performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)) else UNSUPPORTED
            PhoneKey.SCREENSHOT -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) done(performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)) else UNSUPPORTED
            PhoneKey.VOLUME_UP -> volume(AudioManager.ADJUST_RAISE, times = 2)
            PhoneKey.VOLUME_DOWN -> volume(AudioManager.ADJUST_LOWER, times = 2)
            PhoneKey.MUTE -> volume(AudioManager.ADJUST_MUTE)
            PhoneKey.UNMUTE -> volume(AudioManager.ADJUST_UNMUTE)
            PhoneKey.PLAY -> media(KeyEvent.KEYCODE_MEDIA_PLAY)
            PhoneKey.PAUSE -> media(KeyEvent.KEYCODE_MEDIA_PAUSE)
            PhoneKey.NEXT_TRACK -> media(KeyEvent.KEYCODE_MEDIA_NEXT)
            PhoneKey.PREVIOUS_TRACK -> media(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            PhoneKey.TORCH_ON -> torch(true)
            PhoneKey.TORCH_OFF -> torch(false)
        }
    }

    private fun torch(on: Boolean): ActionResult {
        val cameras = getSystemService(CameraManager::class.java)
        val withFlash = cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: return ActionResult(false, "this phone has no torch")
        return try {
            cameras.setTorchMode(withFlash, on)
            ActionResult(true)
        } catch (e: CameraAccessException) {
            Log.w(TAG, "Torch refused", e)
            ActionResult(false, "the camera is in use")
        }
    }

    private suspend fun swipe(direction: ScrollDirection): ActionResult {
        val (w, h) = openArea()
        // Starts away from the edges, where Android reads a swipe as its own back or home gesture.
        val left = w * 20 / 100
        val right = w * 80 / 100
        val top = h * 30 / 100
        val bottom = h * 75 / 100
        return done(
            when (direction) {
                ScrollDirection.LEFT -> gesture(right, h / 2, left, h / 2, 180)
                ScrollDirection.RIGHT -> gesture(left, h / 2, right, h / 2, 180)
                ScrollDirection.UP -> gesture(w / 2, bottom, w / 2, top, 180)
                ScrollDirection.DOWN -> gesture(w / 2, top, w / 2, bottom, 180)
            }
        )
    }

    private suspend fun scrollToEnd(direction: ScrollDirection): ActionResult {
        var before = observe() ?: return ActionResult(false, "the screen can't be read")
        // Feeds never end, so this gives up after a while.
        repeat(MAX_END_SCROLLS) {
            val result = scroll(AgentAction.Scroll(null, direction), before)
            if (!result.ok) return result
            settle()
            val after = observe() ?: return ActionResult(true)
            if (after.sameStateAs(before)) return ActionResult(true)
            before = after
        }
        return ActionResult(true)
    }

    private suspend fun doubleTap(at: Bounds?): ActionResult {
        val (w, h) = openArea()
        val x = (at?.centerX ?: (w / 2)).toFloat()
        val y = (at?.centerY ?: (h / 2)).toFloat()
        fun tap(start: Long) = GestureDescription.StrokeDescription(Path().apply { moveTo(x, y); lineTo(x, y) }, start, 50)
        return done(play(listOf(tap(0), tap(150))))
    }

    private suspend fun zoom(closer: Boolean): ActionResult {
        val (w, h) = openArea()
        val near = w * 8 / 100
        val far = w * 32 / 100
        fun finger(side: Int): GestureDescription.StrokeDescription {
            val path = Path().apply {
                moveTo((w / 2 + side * (if (closer) near else far)).toFloat(), h / 2f)
                lineTo((w / 2 + side * (if (closer) far else near)).toFloat(), h / 2f)
            }
            return GestureDescription.StrokeDescription(path, 0, 400)
        }
        return done(play(listOf(finger(-1), finger(1))))
    }

    private fun pressEnter(): ActionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return UNSUPPORTED
        val field = appRoot()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
            ?: return ActionResult(false, "no text field is being edited")
        return done(field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id))
    }

    private suspend fun slide(node: AccessibilityNodeInfo, e: UiElement, percent: Int): ActionResult {
        val range = node.rangeInfo
        if (range != null) {
            val value = range.min + (range.max - range.min) * percent / 100f
            val args = Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value) }
            if (node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, args)) return ActionResult(true)
        }
        return done(press(e.bounds.left + e.bounds.width * percent / 100, e.bounds.centerY, 60))
    }

    private suspend fun openApp(name: String): ActionResult {
        val app = CommandRouter(apps()).findApp(name) ?: return ActionResult(false, "there is no single installed app called $name")
        val intent = packageManager.getLaunchIntentForPackage(app.packageName) ?: return ActionResult(false, "$name can't be opened")
        return launch(intent)
    }

    private fun launch(intent: Intent): ActionResult {
        val target = intent.`package` ?: intent.component?.packageName
            ?: intent.resolveActivity(packageManager)?.packageName?.takeIf { it != "android" }
        // A timer or an event opens the app for it, whatever that is.
        if (target != null && target in app.settings.restricted) return ActionResult(false, "You told me to stay out of ${labelOf(target)}. You can change that in Settings.", closed = true)
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return ActionResult(true, expectPackage = target)
    }

    private fun eventIntent(a: AgentAction.AddEvent): Intent {
        fun millis(s: String?) = s?.let { runCatching { LocalDateTime.parse(it).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull() }
        return Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
            putExtra(CalendarContract.Events.TITLE, a.title)
            a.location?.let { putExtra(CalendarContract.Events.EVENT_LOCATION, it) }
            millis(a.start)?.let { putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, it) }
            millis(a.end)?.let { putExtra(CalendarContract.EXTRA_EVENT_END_TIME, it) }
        }
    }

    private suspend fun press(x: Int, y: Int, millis: Long) = gesture(x, y, x, y, millis)

    /** The overlay ignores touches while a gesture runs, so the agent can never press its own Allow button. */
    private suspend fun gesture(x1: Int, y1: Int, x2: Int, y2: Int, millis: Long): Boolean {
        // Whatever it was meant for is behind the keyboard, and this would press a key instead.
        keyboard()?.let { k -> if (k.contains(x1, y1) || k.contains(x2, y2)) return false }
        val path = Path().apply {
            moveTo(x1.coerceAtLeast(0).toFloat(), y1.coerceAtLeast(0).toFloat())
            lineTo(x2.coerceAtLeast(0).toFloat(), y2.coerceAtLeast(0).toFloat())
        }
        return play(listOf(GestureDescription.StrokeDescription(path, 0, millis)))
    }

    private suspend fun play(strokes: List<GestureDescription.StrokeDescription>): Boolean = overlay.whileUntouchable {
        val description = GestureDescription.Builder().apply { strokes.forEach(::addStroke) }.build()
        suspendCancellableCoroutine { cont ->
            val queued = dispatchGesture(description, object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { if (cont.isActive) cont.resume(true) }
                override fun onCancelled(g: GestureDescription?) { if (cont.isActive) cont.resume(false) }
            }, null)
            if (!queued && cont.isActive) cont.resume(false)
        }
    }

    private fun done(ok: Boolean) = if (ok) ActionResult(true) else ActionResult(false, "the app did not accept it")

    private fun settingsAction(p: SettingsPanel) = when (p) {
        SettingsPanel.MAIN -> Settings.ACTION_SETTINGS
        SettingsPanel.WIFI -> Settings.ACTION_WIFI_SETTINGS
        SettingsPanel.BLUETOOTH -> Settings.ACTION_BLUETOOTH_SETTINGS
        SettingsPanel.DISPLAY -> Settings.ACTION_DISPLAY_SETTINGS
        SettingsPanel.SOUND -> Settings.ACTION_SOUND_SETTINGS
        SettingsPanel.BATTERY -> Intent.ACTION_POWER_USAGE_SUMMARY
        SettingsPanel.APPS -> Settings.ACTION_APPLICATION_SETTINGS
        SettingsPanel.LOCATION -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
        SettingsPanel.STORAGE -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
        SettingsPanel.NOTIFICATIONS -> "android.settings.NOTIFICATION_SETTINGS"
        SettingsPanel.DATE -> Settings.ACTION_DATE_SETTINGS
        SettingsPanel.DEVELOPER -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
        SettingsPanel.ABOUT -> Settings.ACTION_DEVICE_INFO_SETTINGS
    }

    private fun labelOf(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    private fun keyboard(): android.graphics.Rect? =
        windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.let { android.graphics.Rect().also(it::getBoundsInScreen) }?.takeIf { !it.isEmpty }

    /** The screen without the keyboard. */
    private fun openArea(): Pair<Int, Int> {
        val (w, h) = screenSize()
        val top = keyboard()?.top ?: return w to h
        // A small floating keyboard near the top does not cut the screen in two.
        return w to if (top > h / 4) top else h
    }

    private fun screenSize(): Pair<Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return wm.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        val p = android.graphics.Point()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(p)
        return p.x to p.y
    }

    companion object {
        private const val TAG = "ScreenAgentService"
        private val CALL_MODES = setOf(AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION)
        private val UNSUPPORTED = ActionResult(false, "this Android version can't do that")
        private const val MAX_END_SCROLLS = 15
        private const val MAX_NODES = 1500
        private const val FEW_CONTROLS = 3
        private const val MAX_DEPTH = 60
        private const val MAX_IMAGE_EDGE = 1024
        private const val MIN_SETTLE = 350L
        private const val QUIET = 300L
        private const val MAX_SETTLE = 2500L

        private val _connected = MutableStateFlow<ScreenAgentService?>(null)
        /** Non-null while the user has the accessibility service switched on. */
        val connected: StateFlow<ScreenAgentService?> = _connected.asStateFlow()
    }
}
