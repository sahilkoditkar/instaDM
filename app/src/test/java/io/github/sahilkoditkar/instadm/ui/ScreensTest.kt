package io.github.sahilkoditkar.instadm.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.core.view.WindowCompat
import io.github.sahilkoditkar.instadm.FocusLog
import io.github.sahilkoditkar.instadm.Health
import io.github.sahilkoditkar.instadm.MainActivity
import io.github.sahilkoditkar.instadm.Sample
import io.github.sahilkoditkar.instadm.UrlPolicy
import io.github.sahilkoditkar.instadm.insights.InsightsPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.time.LocalDate

/** Runs the real activity and draws its real native screens (the web page itself stays empty). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-notnight-420dpi")
class ScreensTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences("instadm", 0)

    private fun all(v: View): Sequence<View> = sequence {
        yield(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(all(v.getChildAt(i)))
    }
    private fun shown(v: View): Sequence<View> = sequence {
        if (v.visibility != View.VISIBLE) return@sequence
        yield(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(shown(v.getChildAt(i)))
    }
    private val MainActivity.top: ViewGroup get() = findViewById(android.R.id.content)
    private inline fun <reified T : View> MainActivity.find() = all(top).filterIsInstance<T>().first()
    private fun MainActivity.texts() = shown(top).filterIsInstance<TextView>().map { it.text.toString() }.toList()
    private fun MainActivity.tap(text: String) {
        val v = shown(top).first { (it is TextView && it.text.toString() == text) || it.contentDescription == text }
        generateSequence(v) { it.parent as? View }.first { it.hasOnClickListeners() }.performClick()
        settle()
    }
    private fun settle() = ShadowLooper.idleMainLooper(400, java.util.concurrent.TimeUnit.MILLISECONDS)

    private fun open(sample: Boolean = true, intent: Intent = Intent()): ActivityController<MainActivity> {
        if (sample) {
            Sample.write(app.filesDir, System.currentTimeMillis())
            val today = LocalDate.now().toEpochDay()
            val f = FocusLog()
            listOf(3, 5, 2, 0, 4, 6, 3).forEachIndexed { i, n ->
                repeat(n) { f.add(today - 6 + i, if (it % 3 == 2) UrlPolicy.Detour.EXPLORE else UrlPolicy.Detour.REELS) }
            }
            prefs.edit().putString("username", Sample.ME).putString("focus", f.toJson())
                .putString("health", sampleHealth()).commit()
        }
        return Robolectric.buildActivity(MainActivity::class.java, intent).setup().also { settle() }
    }

    private fun sampleHealth(): String = Health().apply {
        val now = System.currentTimeMillis()
        Health.Feature.entries.forEachIndexed { i, f -> if (i % 5 != 4) worked(f, now - (i + 1) * 1_900_000L) }
        repeat(Health.MISS_LIMIT) { missed(Health.Feature.POST_READER, now) }
    }.toJson()

    private fun shot(a: MainActivity, name: String) {
        val dir = System.getProperty("shots").orEmpty().ifEmpty { return }
        val b = Bitmap.createBitmap(a.top.width, a.top.height, Bitmap.Config.ARGB_8888)
        a.top.draw(Canvas(b))
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(mode: String) {
        val a = open().get()
        shot(a, "$mode-loading")
        a.find<PageState>().show(PageState.Show.OFFLINE); settle(); shot(a, "$mode-offline")
        a.find<PageState>().show(PageState.Show.NOTHING)
        a.find<TabBar>().unread(3)
        val on = Intent("io.github.sahilkoditkar.instadm.INSIGHTS")
        MainActivity::class.java.getDeclaredMethod("onNewIntent", Intent::class.java).apply { isAccessible = true }.invoke(a, on)
        settle()
        shot(a, "$mode-overview")
        a.find<android.widget.ScrollView>().let { it.scrollTo(0, it.height * 9 / 10); shot(a, "$mode-overview-2") }
        a.tap("Followers"); shot(a, "$mode-followers")
        a.find<android.widget.ScrollView>().let { it.scrollTo(0, it.height * 9 / 10); shot(a, "$mode-followers-2"); it.scrollTo(0, 0) }
        a.tap("Don't follow you back"); shot(a, "$mode-people")
        a.find<EditText>().setText("maya"); settle(); shot(a, "$mode-people-search")
        a.tap("Back")
        a.tap("Posts"); shot(a, "$mode-posts")
        a.tap("Stories"); shot(a, "$mode-stories")
        a.tap("Settings"); shot(a, "$mode-settings")
        shown(a.top).filterIsInstance<RowsPage>().first().let { p -> all(p).filterIsInstance<android.widget.ScrollView>().first().fullScroll(View.FOCUS_DOWN) }
        settle(); shot(a, "$mode-settings-2")
        a.tap("App health"); shot(a, "$mode-health")
    }

    @Test fun tourLight() = tour("light")
    @Test @Config(sdk = [34], qualifiers = "w411dp-h891dp-night-420dpi") fun tourDark() = tour("dark")
    @Test @Config(sdk = [34], qualifiers = "w320dp-h568dp-notnight-xhdpi") fun smallPhone() { RuntimeEnvironment.setFontScale(1.5f); tour("small") }

    @Test fun lightAndDarkCanChangeWhileOpen() {
        val c = open(intent = Intent("io.github.sahilkoditkar.instadm.INSIGHTS"))
        val a = c.get()
        val web = a.find<WebView>()
        a.tap("Posts")
        RuntimeEnvironment.setQualifiers("+night")
        c.configurationChange(app.resources.configuration)
        settle()
        assertEquals("now dark", 0xFF000000.toInt(), Look(a).bg)
        val heading = shown(a.top).filterIsInstance<TextView>().first { it.text == "Insights" }
        assertEquals("text follows", Look(a).ink, heading.currentTextColor)
        assertTrue("same page, not reloaded", web === a.find<WebView>())
        assertEquals("still on Posts", InsightsPanel.Part.POSTS, a.find<InsightsPanel>().part)
        assertFalse("status bar icons are light on black",
            WindowCompat.getInsetsController(a.window, a.top).isAppearanceLightStatusBars)
        shot(a, "switched")
    }

    @Test fun statusBarIconsShowInLightMode() {
        val a = open().get()
        assertTrue(WindowCompat.getInsetsController(a.window, a.top).isAppearanceLightStatusBars)
    }

    @Test fun appLockCoversTheAppUntilUnlocked() {
        prefs.edit().putBoolean("appLock", true).commit()
        org.robolectric.Shadows.shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceSecure(true)
        val a = open(intent = Intent("io.github.sahilkoditkar.instadm.INSIGHTS")).get()
        assertTrue(a.texts().toString(), "InstaDM is locked" in a.texts())
        shot(a, "locked")
        val main = a.find<WebView>().parent.parent as View
        assertEquals("hidden from TalkBack too", View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, main.importantForAccessibility)
    }

    @Test fun peopleListIsRecycledAndSearches() {
        val a = open(intent = Intent("io.github.sahilkoditkar.instadm.INSIGHTS")).get()
        a.tap("Followers"); a.tap("Mutuals")
        val list = a.find<ListView>()
        assertTrue(list.adapter.count > 150)
        assertTrue("only the rows on screen exist", list.childCount < 20)
        a.find<EditText>().setText("@MAYA"); settle()
        assertTrue(list.adapter.count in 1..10)
        a.onBackPressedDispatcher.onBackPressed(); settle()
        assertTrue("back to Insights", "Mutuals" in a.texts())
    }

    @Test fun everythingYouCanTapIsBigEnoughAndNamed() {
        val a = open(intent = Intent("io.github.sahilkoditkar.instadm.INSIGHTS")).get()
        val min = Look(a).dp(48) - 1
        fun check(where: String) = shown(a.top).filter { it.hasOnClickListeners() && it.height > 0 && it !is WebView }.forEach { v ->
            val said = shown(v).mapNotNull { it.contentDescription ?: (it as? TextView)?.text }.joinToString(" ")
            assertTrue("$where: '$said' is ${v.width}x${v.height}", v.height >= min && v.width >= min)
            assertTrue("$where: unnamed ${v.javaClass}", said.isNotBlank())
        }
        InsightsPanel.Part.entries.forEach { a.tap(a.getString(it.title)); check(it.name) }
        a.tap("Settings"); check("settings")
    }

    @Test fun firstRunHasNoNumbersToShow() {
        val a = open(sample = false, intent = Intent("io.github.sahilkoditkar.instadm.INSIGHTS")).get()
        shot(a, "empty-overview")
        a.tap("Followers"); shot(a, "empty-followers")
        assertTrue("Check now" in a.texts())
        a.tap("Posts"); a.tap("Stories")
        assertTrue("says how to start", a.texts().any { it.startsWith("Open the viewer list") })
    }
}
