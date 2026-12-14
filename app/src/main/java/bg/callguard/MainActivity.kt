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
 * Главният екран с три раздела и долна лента: "Начало" ([HomeTab] и [ListsSection]), "Последни
 * обаждания" ([RecentTab]) и "Настройки" ([SettingsTab]). Тук са общото за тях: разделите, ролята,
 * езикът и промените, които засягат повече от един раздел.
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

    /** Разделите: страницата и бутонът ѝ в долната лента. */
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
        // Избраният раздел остава при завъртане и при смяна на езика (recreate).
        selectTab(savedInstanceState?.getString(STATE_TAB)?.let { name -> Tab.entries.firstOrNull { it.name == name } } ?: Tab.HOME)

        findViewById<TextView>(R.id.languageButton).apply {
            val lang = Lang.current(this@MainActivity)
            text = lang.uppercase(Locale.ROOT)
            // TalkBack чете описанието вместо "EN"/"BG", затова в него трябва да е и самият език.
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
        // Само отлага опресняването: store.lists() чисти изтеклите временни записи и слушателят се вика
        // още докато listsChanged() чете, а повторно влизане в нея би построило редовете два пъти.
        listsListener = store.onListsChanged { scheduleListsRefresh(0) }
        // Ролята може да е дадена или отнета от настройките на телефона: плочката и уиджетът я показват.
        Protection.changed(this)
        // Алармата се губи при принудително спиране на приложението: насрочваме я наново при всяко отваряне.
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

    /** "Назад" от друг раздел връща на "Начало", а оттам затваря приложението. */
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
            // Потребителят е натиснал "Включи защитата": стара пауза отпреди загубата на ролята не
            // бива да я държи изключена. resume() опреснява и плочката, и уиджета.
            if (hasRole() && store.pausedUntil != 0L) Protection.resume(this) else Protection.changed(this)
            homeTab.refreshStatus()
            // След два отказа системата не показва диалога и връща отказ веднага. Само тогава
            // пращаме потребителя в настройките; ако е натиснал "Отказ" сам, оставаме тук.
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

    // --- Раздели ---------------------------------------------------------------------------

    private fun selectTab(t: Tab) {
        if (t != tab) hideKeyboard()
        tab = t
        for (x in Tab.entries) {
            findViewById<View>(x.page).visibility = if (x == t) View.VISIBLE else View.GONE
            // Избраният бутон се оцветява от селекторите (color/tab_*), а TalkBack казва "избрано".
            findViewById<View>(x.button).isSelected = x == t
        }
    }

    /** Полетата за номер са в "Начало" и "Настройки": клавиатурата не бива да остане отворена над друг раздел. */
    private fun hideKeyboard() {
        val focus = currentFocus ?: return
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(focus.windowToken, 0)
        focus.clearFocus()
    }

    /**
     * Плочката, уиджетът и известието за държавата отварят "Начало"; известието за блокираните
     * обаждания отваря списъка им в "Последни". От Recents системата пак подава първоначалния intent
     * с extra-тата, затова тогава оставяме раздела, който е бил избран.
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

    /** Броят в картата на "Начало" и известието: раздел "Последни", превъртян до блокираните обаждания. */
    fun showBlockedCalls() {
        selectTab(Tab.RECENT)
        recentTab.scrollToLogWhenShown()
    }

    // --- Промени, които засягат повече от един раздел -------------------------------------

    /**
     * Списъците решават и кои номера се виждат в "Последни обаждания", а бележката до блокираното
     * обаждане идва от записа в списъка. [ListsSection.refresh] насрочва следващото опресняване
     * ([scheduleListsRefresh]) за края на временен запис.
     */
    fun listsChanged() {
        listsSection.refresh()
        recentTab.listsChanged()
    }

    private val handler = Handler(Looper.getMainLooper())
    private val listsRefresh = Runnable { listsChanged() }

    /**
     * Опреснява списъците след [delayMs] вместо вече насроченото; null само отменя насроченото.
     * Така искането на слушателя по време на опресняването отпада, щом опресняването насрочи своето.
     */
    fun scheduleListsRefresh(delayMs: Long?) {
        handler.removeCallbacks(listsRefresh)
        if (delayMs != null) handler.postDelayed(listsRefresh, delayMs.coerceAtLeast(0))
    }

    /** От държавата зависят текстовете на причините, списъците и последните обаждания. */
    fun homeCountryChanged() {
        settingsTab.refreshCountry()
        settingsTab.hideCheckResult()
        listsChanged()
        recentTab.refreshLog()
    }

    /** Пауза или включване отвън (плочката, уиджетът) или краят на паузата: от нея зависи и "Провери номер". */
    fun pauseChanged() {
        homeTab.refreshStatus()
        settingsTab.hideCheckResult()
    }

    /** Добавен, променен или премахнат график: картата в "Начало" казва дали и до кога важи. */
    fun schedulesChanged() {
        homeTab.refreshStatus()
    }

    /** Всяка минута, докато има графици, и при смяна на часа: картата и "Активен сега" в "Настройки". */
    fun scheduleTick() {
        homeTab.refreshStatus()
        settingsTab.showSchedules()
    }

    /**
     * Екранът се опреснява от слушателя на списъците (onResume), а не оттук, за да не се рисува два пъти.
     * [until] = 0: постоянен запис. Бутоните извън "Твоите списъци" казват "Винаги…", затова там
     * записът е постоянен, дори ако преди е бил временен. [note] = null оставя досегашната бележка.
     * Търсенето в списъците се изчиства, иначе новият запис може да не се види.
     */
    fun addToList(white: Boolean, pattern: String, until: Long = 0, note: String? = null) {
        store.addToList(white, pattern, until, note)
        listsSection.clearSearch()
        toast(Texts.addedToList(this, white, pattern, until))
    }

    /** След внасяне от файл ([ListsTransfer]): търсенето не бива да скрие внесените записи. */
    fun clearListSearch() = listsSection.clearSearch()

    /** Сменена бележка в списъците: отговорът на "Провери номер" я показва, затова вече не важи. */
    fun hideCheckResult() = settingsTab.hideCheckResult()

    /** Номер от блокираните обаждания или от статистиката: в белия списък след потвърждение. */
    fun confirmAllow(pattern: String) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.log_allow_title, pattern))
            .setMessage(R.string.log_allow_text)
            .setPositiveButton(R.string.allow) { _, _ -> addToList(white = true, pattern) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- Роля ------------------------------------------------------------------------------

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

    // --- Общи помощни ----------------------------------------------------------------------

    /** Чете файловете във фонова нишка и показва резултата, ако екранът още е жив. */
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

    /** "🇧🇬 България · +359" */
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

    // --- Език, екран -----------------------------------------------------------------------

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
     * Горе съдържанието спира под лентата на часовника, а долната лента стои над навигацията.
     * Докато клавиатурата е отворена, долната лента се скрива, а страницата се свива над клавиатурата.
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
                // До Android 11 клавиатурата се вижда само като по-голям долен отстъп.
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
        /** С този extra известията отварят "Последни" на списъка с блокирани обаждания. */
        const val EXTRA_SHOW_LOG = "show_log"
        /** С този extra плочката, уиджетът и известието за държавата отварят "Начало". */
        private const val EXTRA_HOME = "show_home"
        /** 5 и 6 са в [ListsTransfer]. */
        private const val REQ_ROLE = 1
        private const val ROLE_DIALOG_SKIPPED_MS = 500L
        private const val STATE_TAB = "tab"

        /**
         * Отваря приложението на "Начало", дори да е било оставено на друг раздел. Идентификаторът
         * го отделя от intent-а на известието за блокираните обаждания: PendingIntent-ите не
         * сравняват extra-тата, затова иначе единият би подменил extra-тата на другия.
         */
        fun openHome(context: Context): Intent = Intent(context, MainActivity::class.java)
            .setIdentifier("home")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_HOME, true)
    }
}
