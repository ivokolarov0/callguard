package bg.callguard

import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import android.service.quicksettings.TileService
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The main screen with three tabs and a bottom bar: "Home" ([HomeTab] and [ListsSection]), "Recent
 * calls" ([RecentTab]) and "Settings" ([SettingsTab]). What they share lives here: the tabs, the role,
 * the language and the changes that affect more than one tab.
 */
class MainActivity : Activity() {

    lateinit var store: Store
        private set
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var homeTab: HomeTab
    private lateinit var listsSection: ListsSection
    private lateinit var recentTab: RecentTab
    private lateinit var settingsTab: SettingsTab
    private lateinit var listsTransfer: ListsTransfer
    private var tab = Tab.HOME
    private var listsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var roleRequestedAt = 0L

    /** The tabs: the page and its button in the bottom bar. */
    private enum class Tab(val page: Int, val button: Int) {
        HOME(R.id.pageHome, R.id.tabHome),
        RECENT(R.id.pageRecent, R.id.tabRecent),
        SETTINGS(R.id.pageSettings, R.id.tabSettings),
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(Lang.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        setContentView(R.layout.activity_main)
        drawEdgeToEdge()

        homeTab = HomeTab(this)
        listsSection = ListsSection(this, savedInstanceState)
        recentTab = RecentTab(this, savedInstanceState)
        settingsTab = SettingsTab(this, savedInstanceState)
        listsTransfer = ListsTransfer(this)

        for (t in Tab.entries) findViewById<View>(t.button).setOnClickListener { selectTab(t) }
        // The selected tab is kept on rotation and on a language change (recreate).
        selectTab(savedInstanceState?.getString(STATE_TAB)?.let { name -> Tab.entries.firstOrNull { it.name == name } } ?: Tab.HOME)

        findViewById<TextView>(R.id.languageButton).apply {
            val lang = Lang.current(this@MainActivity)
            text = lang.uppercase(Locale.ROOT)
            // TalkBack reads the description instead of "EN"/"BG", so it must include the language itself.
            contentDescription = getString(
                R.string.language_current,
                getString(if (lang == Lang.BG) R.string.language_bg else R.string.language_en),
            )
            setOnClickListener { chooseLanguage() }
        }
        if (savedInstanceState == null) openAsked(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openAsked(intent)
    }

    override fun onResume() {
        super.onResume()
        homeTab.onResume()
        recentTab.onResume()
        settingsTab.onResume()
        listsSection.refresh()
        // Only defers the refresh: store.lists() purges expired temporary entries and the listener is called
        // while listsChanged() is still reading, and re-entering it would build the rows twice.
        listsListener = store.onListsChanged { scheduleListsRefresh(0) }
        // The role may have been granted or revoked in the phone's settings: the tile and the widget show it.
        Protection.changed(this)
        // The alarm is lost when the app is force-stopped: reschedule it on every launch.
        Notifier.schedule(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_TAB, tab.name)
        listsSection.onSaveInstanceState(outState)
        recentTab.onSaveInstanceState(outState)
        settingsTab.onSaveInstanceState(outState)
    }

    override fun onPause() {
        super.onPause()
        listsListener?.let { store.removeListener(it) }
        listsListener = null
        handler.removeCallbacks(listsRefresh)
        homeTab.onPause()
        recentTab.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdown()
    }

    /** "Back" from another tab returns to "Home", and from there closes the app. */
    @Deprecated("Activity API")
    override fun onBackPressed() {
        if (tab != Tab.HOME) {
            selectTab(Tab.HOME)
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (listsTransfer.onActivityResult(requestCode, data?.data.takeIf { resultCode == RESULT_OK })) return
        if (requestCode == REQ_ROLE) {
            // The user tapped "Turn on protection": an old pause from before the role was lost must not
            // keep it off. resume() refreshes both the tile and the widget.
            if (hasRole() && store.pausedUntil != 0L) Protection.resume(this) else Protection.changed(this)
            homeTab.refreshStatus()
            // After two refusals the system stops showing the dialog and refuses right away. Only then
            // do we send the user to settings; if they tapped "Cancel" themselves, we stay here.
            val dialogSkipped = SystemClock.elapsedRealtime() - roleRequestedAt < ROLE_DIALOG_SKIPPED_MS
            if (!hasRole() && dialogSkipped) {
                toast(getString(R.string.role_manual))
                tryStart(Intent(AndroidSettings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        settingsTab.onPermissionsResult(requestCode, permissions, grantResults)
    }

    // --- Tabs ------------------------------------------------------------------------------

    private fun selectTab(t: Tab) {
        if (t != tab) hideKeyboard()
        tab = t
        for (x in Tab.entries) {
            findViewById<View>(x.page).visibility = if (x == t) View.VISIBLE else View.GONE
            // The selectors (color/tab_*) color the selected button, and TalkBack says "selected".
            findViewById<View>(x.button).isSelected = x == t
        }
    }

    /** The number fields are in "Home" and "Settings": the keyboard must not stay open over another tab. */
    private fun hideKeyboard() {
        val focus = currentFocus ?: return
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(focus.windowToken, 0)
        focus.clearFocus()
    }

    /**
     * The tile, the widget and the country notification open "Home"; the blocked calls notification
     * opens their list in "Recent". From Recents the system passes the original intent with its extras
     * again, so in that case we keep the tab that was selected.
     */
    private fun openAsked(intent: Intent?) {
        if (intent == null) return
        val showLog = intent.getBooleanExtra(EXTRA_SHOW_LOG, false)
        val home = intent.getBooleanExtra(EXTRA_HOME, false) || intent.action == TileService.ACTION_QS_TILE_PREFERENCES
        intent.removeExtra(EXTRA_SHOW_LOG)
        intent.removeExtra(EXTRA_HOME)
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when {
            showLog -> showBlockedCalls()
            home -> selectTab(Tab.HOME)
        }
    }

    /** The count on the "Home" card and the notification: the "Recent" tab, scrolled to the blocked calls. */
    fun showBlockedCalls() {
        selectTab(Tab.RECENT)
        recentTab.scrollToLogWhenShown()
    }

    // --- Changes that affect more than one tab --------------------------------------------

    /**
     * The lists also decide which numbers show in "Recent calls", and the note next to a blocked call
     * comes from the list entry. [ListsSection.refresh] schedules the next refresh
     * ([scheduleListsRefresh]) for the end of a temporary entry.
     */
    fun listsChanged() {
        listsSection.refresh()
        recentTab.listsChanged()
    }

    private val handler = Handler(Looper.getMainLooper())
    private val listsRefresh = Runnable { listsChanged() }

    /**
     * Refreshes the lists after [delayMs] instead of what was already scheduled; null only cancels it.
     * This way the listener's request during a refresh is dropped once the refresh schedules its own.
     */
    fun scheduleListsRefresh(delayMs: Long?) {
        handler.removeCallbacks(listsRefresh)
        if (delayMs != null) handler.postDelayed(listsRefresh, delayMs.coerceAtLeast(0))
    }

    /** The reason texts, the lists and the recent calls depend on the country. */
    fun homeCountryChanged() {
        settingsTab.refreshCountry()
        settingsTab.hideCheckResult()
        listsChanged()
        recentTab.refreshLog()
    }

    /** A pause or resume from outside (the tile, the widget) or the end of a pause: "Check a number" depends on it too. */
    fun pauseChanged() {
        homeTab.refreshStatus()
        settingsTab.hideCheckResult()
    }

    /** A schedule added, changed or removed: the card in "Home" says whether and until when it applies. */
    fun schedulesChanged() {
        homeTab.refreshStatus()
    }

    /** Every minute while there are schedules, and on a time change: the card and "Active now" in "Settings". */
    fun scheduleTick() {
        homeTab.refreshStatus()
        settingsTab.showSchedules()
    }

    /**
     * The screen is refreshed by the lists listener (onResume), not from here, so it is not drawn twice.
     * [until] = 0: a permanent entry. The buttons outside "Your lists" say "Always…", so there the
     * entry is permanent even if it was temporary before. [note] = null keeps the existing note.
     * The list search is cleared, otherwise the new entry might not be visible.
     */
    fun addToList(white: Boolean, pattern: String, until: Long = 0, note: String? = null) {
        store.addToList(white, pattern, until, note)
        listsSection.clearSearch()
        toast(Texts.addedToList(this, white, pattern, until))
    }

    /** After importing from a file ([ListsTransfer]): the search must not hide the imported entries. */
    fun clearListSearch() = listsSection.clearSearch()

    /** A note changed in the lists: the "Check a number" answer shows it, so that answer is now stale. */
    fun hideCheckResult() = settingsTab.hideCheckResult()

    /** A number from the blocked calls or the statistics: into the whitelist after confirmation. */
    fun confirmAllow(pattern: String) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.log_allow_title, pattern))
            .setMessage(R.string.log_allow_text)
            .setPositiveButton(R.string.allow) { _, _ -> addToList(white = true, pattern) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- Role ------------------------------------------------------------------------------

    fun hasRole(): Boolean = Protection.hasRole(this)

    fun requestRole() {
        val rm = getSystemService(RoleManager::class.java)
        if (rm == null || !rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
            toast(getString(R.string.role_unavailable))
            return
        }
        roleRequestedAt = SystemClock.elapsedRealtime()
        @Suppress("DEPRECATION")
        startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), REQ_ROLE)
    }

    // --- Shared helpers --------------------------------------------------------------------

    /** Reads the files on a background thread and shows the result if the screen is still alive. */
    fun <T> load(work: () -> T, show: (T) -> Unit) {
        io.execute {
            val result = work()
            runOnUiThread { if (!isDestroyed) show(result) }
        }
    }

    fun background(work: () -> Unit) = io.execute(work)

    fun home(): Country = store.settings.home

    fun appLocale(): Locale = resources.configuration.locales[0]

    fun countryName(c: Country, locale: Locale = appLocale()): String = Countries.name(c, locale)

    /** "🇧🇬 Bulgaria · +359" */
    fun countryLabel(c: Country): String = "${Countries.flag(c.iso)} ${countryName(c)} · +${c.code}"

    fun tryStart(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    fun px(dp: Int) = (dp * resources.displayMetrics.density).toInt()

    fun versionName(): String =
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

    // --- Language, screen ------------------------------------------------------------------

    private fun chooseLanguage() {
        val labels = arrayOf(getString(R.string.language_en), getString(R.string.language_bg))
        AlertDialog.Builder(this)
            .setTitle(R.string.language_title)
            .setSingleChoiceItems(labels, Lang.ALL.indexOf(Lang.current(this))) { dialog, which ->
                dialog.dismiss()
                Lang.set(this, Lang.ALL[which])
            }
            .show()
    }

    /**
     * At the top the content stops below the status bar, and the bottom bar sits above the navigation.
     * While the keyboard is open, the bottom bar hides and the page shrinks above the keyboard.
     */
    private fun drawEdgeToEdge() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        val bar = findViewById<View>(R.id.tabBar)
        val barTop = bar.paddingTop
        val pages = Tab.entries.map { findViewById<View>(it.page) }
        findViewById<View>(R.id.root).setOnApplyWindowInsetsListener { v, insets ->
            val left: Int
            val top: Int
            val right: Int
            val navBottom: Int
            val imeBottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val sys = insets.getInsets(WindowInsets.Type.systemBars())
                left = sys.left
                top = sys.top
                right = sys.right
                navBottom = sys.bottom
                imeBottom = if (insets.isVisible(WindowInsets.Type.ime())) insets.getInsets(WindowInsets.Type.ime()).bottom else 0
            } else {
                @Suppress("DEPRECATION")
                left = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                right = insets.systemWindowInsetRight
                @Suppress("DEPRECATION")
                navBottom = insets.stableInsetBottom
                // Before Android 11 the keyboard only shows up as a larger bottom inset.
                @Suppress("DEPRECATION")
                imeBottom = insets.systemWindowInsetBottom.takeIf { it > insets.stableInsetBottom } ?: 0
            }
            v.setPadding(left, top, right, 0)
            bar.visibility = if (imeBottom > 0) View.GONE else View.VISIBLE
            bar.setPadding(0, barTop, 0, navBottom)
            for (page in pages) page.setPadding(0, 0, 0, imeBottom)
            insets
        }
    }

    companion object {
        /** With this extra, notifications open "Recent" at the list of blocked calls. */
        const val EXTRA_SHOW_LOG = "show_log"
        /** With this extra, the tile, the widget and the country notification open "Home". */
        private const val EXTRA_HOME = "show_home"
        /** 5 and 6 are in [ListsTransfer]. */
        private const val REQ_ROLE = 1
        private const val ROLE_DIALOG_SKIPPED_MS = 500L
        private const val STATE_TAB = "tab"

        /**
         * Opens the app on "Home", even if it was left on another tab. The identifier separates it from
         * the blocked calls notification's intent: PendingIntents do not compare extras, so otherwise
         * one would replace the other's extras.
         */
        fun openHome(context: Context): Intent = Intent(context, MainActivity::class.java)
            .setIdentifier("home")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_HOME, true)
    }
}
