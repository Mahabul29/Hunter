package com.hunter.browser

import android.app.role.RoleManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch

/** The full settings screen. The same class draws the main list and its sub pages. */
class SettingsActivity : AppCompatActivity() {

    private val prefs by lazy { Prefs.get(this) }
    private lateinit var list: LinearLayout

    private val roleRequest =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) openDefaultApps()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
    }

    private fun render() {
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(list) }
        when (intent.getStringExtra(EXTRA_PAGE)) {
            PAGE_SITE -> {
                sitePage()
                setScreen(R.string.site_settings, scroll)
            }
            PAGE_ABOUT -> {
                aboutPage()
                setScreen(R.string.about, scroll)
            }
            else -> {
                mainPage()
                setScreen(R.string.settings, scroll)
            }
        }
    }

    // ------------------------------------------------------------------ Pages

    private fun mainPage() {
        row(R.string.search_engine, Prefs.engine(this)) { chooseEngine() }
        row(R.string.theme, getString(themeLabel())) { chooseTheme() }
        row(R.string.text_size, "${prefs.getInt(Prefs.TEXT_ZOOM, 100)}%") { chooseTextSize() }
        row(R.string.language, languageName()) { chooseLanguage() }
        row(R.string.default_browser) { makeDefault() }
        row(R.string.site_settings) { openPage(PAGE_SITE) }
        val status = getString(R.string.adblock_status, AdBlocker.ruleCount, AdBlocker.blocked.get())
        row(R.string.adblock_update, status) {
            AdBlocker.update(this, force = true)
            toast(R.string.adblock_updating)
            list.postDelayed({ if (!isDestroyed) render() }, 8000)
        }
        toggle(R.string.download_notifications, Prefs.DOWNLOAD_NOTIFY, true)
        note(R.string.notifications_note)
        row(R.string.add_widget) { addWidget() }
        row(R.string.about) { openPage(PAGE_ABOUT) }
    }

    private fun sitePage() {
        toggle(R.string.site_javascript, Prefs.JAVASCRIPT, true)
        toggle(R.string.site_cookies, Prefs.COOKIES, true)
        toggle(R.string.site_third_party, Prefs.THIRD_PARTY, true)
        toggle(R.string.site_images, Prefs.IMAGES, true)
        toggle(R.string.site_popups, Prefs.POPUPS, false)
        toggle(R.string.site_autoplay, Prefs.AUTOPLAY, true)
        note(R.string.site_ask_note)
        toggle(R.string.site_location, Prefs.LOCATION, true)
        toggle(R.string.site_camera, Prefs.CAMERA, true)
        toggle(R.string.site_microphone, Prefs.MICROPHONE, true)
    }

    private fun aboutPage() {
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        row(R.string.version, version.orEmpty()) {}
        row(R.string.check_updates) { openLink("$REPO/releases") }
        row(R.string.source_code) { openLink(REPO) }
        note(R.string.about_text)
    }

    // ---------------------------------------------------------------- Choices

    private fun choose(title: Int, labels: List<String>, selected: Int, onPick: (Int) -> Unit) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, which ->
                dialog.dismiss()
                onPick(which)
            }
            .show()
    }

    private fun chooseEngine() {
        val names = Prefs.ENGINES.keys.toList()
        choose(R.string.search_engine, names, names.indexOf(Prefs.engine(this))) {
            prefs.edit().putString(Prefs.ENGINE, names[it]).apply()
            render()
        }
    }

    private fun themeLabel() = when (prefs.getString(Prefs.THEME, "dark")) {
        "light" -> R.string.theme_light
        "system" -> R.string.theme_system
        else -> R.string.theme_dark
    }

    private fun chooseTheme() {
        val values = listOf("system", "light", "dark")
        val labels = listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark)
            .map { getString(it) }
        choose(R.string.theme, labels, values.indexOf(prefs.getString(Prefs.THEME, "dark"))) {
            prefs.edit().putString(Prefs.THEME, values[it]).apply()
            HunterApp.applyTheme(values[it])
            render()
        }
    }

    private fun chooseTextSize() {
        val sizes = listOf(85, 100, 115, 130, 150)
        choose(
            R.string.text_size, sizes.map { "$it%" },
            sizes.indexOf(prefs.getInt(Prefs.TEXT_ZOOM, 100))
        ) {
            prefs.edit().putInt(Prefs.TEXT_ZOOM, sizes[it]).apply()
            render()
        }
    }

    private val languages = listOf(
        "" to null, "en" to "English", "hi" to "हिन्दी", "bn" to "বাংলা", "as" to "অসমীয়া"
    )

    private fun currentLanguage(): Int {
        val tag = AppCompatDelegate.getApplicationLocales()[0]?.language.orEmpty()
        return languages.indexOfFirst { it.first == tag }.coerceAtLeast(0)
    }

    private fun languageName() =
        languages[currentLanguage()].second ?: getString(R.string.theme_system)

    private fun chooseLanguage() {
        val labels = languages.map { it.second ?: getString(R.string.theme_system) }
        choose(R.string.language, labels, currentLanguage()) {
            AppCompatDelegate.setApplicationLocales(
                LocaleListCompat.forLanguageTags(languages[it].first)
            )
        }
    }

    // ---------------------------------------------------------------- Actions

    private fun makeDefault() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = getSystemService(RoleManager::class.java)
            if (roles.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
                if (roles.isRoleHeld(RoleManager.ROLE_BROWSER)) {
                    toast(R.string.already_default)
                } else {
                    roleRequest.launch(roles.createRequestRoleIntent(RoleManager.ROLE_BROWSER))
                }
                return
            }
        }
        openDefaultApps()
    }

    private fun openDefaultApps() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        } catch (e: Exception) {
            toast(R.string.no_app)
        }
    }

    private fun addWidget() {
        val manager = AppWidgetManager.getInstance(this)
        if (manager.isRequestPinAppWidgetSupported) {
            manager.requestPinAppWidget(ComponentName(this, SearchWidget::class.java), null, null)
        } else {
            toast(R.string.pin_unsupported)
        }
    }

    private fun openPage(page: String) {
        startActivity(Intent(this, SettingsActivity::class.java).putExtra(EXTRA_PAGE, page))
    }

    private fun openLink(url: String) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url), this, MainActivity::class.java))
    }

    private fun toast(id: Int) = Toast.makeText(this, id, Toast.LENGTH_SHORT).show()

    // ------------------------------------------------------------------- Rows

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun selectableBackground(): Int {
        val value = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)
        return value.resourceId
    }

    private fun text(value: CharSequence, size: Float, color: Int) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(ContextCompat.getColor(context, color))
    }

    private fun row(title: Int, value: String? = null, onClick: () -> Unit) {
        list.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(56)
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(10), dp(24), dp(10))
            setBackgroundResource(selectableBackground())
            addView(text(getString(title), 16f, R.color.text))
            if (value != null) addView(text(value, 13f, R.color.hint))
            setOnClickListener { onClick() }
        })
    }

    private fun toggle(title: Int, key: String, default: Boolean) {
        list.addView(MaterialSwitch(this).apply {
            setText(title)
            textSize = 16f
            setTextColor(ContextCompat.getColor(context, R.color.text))
            minHeight = dp(56)
            setPadding(dp(24), 0, dp(24), 0)
            isChecked = prefs.getBoolean(key, default)
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(key, on).apply() }
        })
    }

    private fun note(id: Int) {
        list.addView(text(getString(id), 13f, R.color.hint).apply {
            setPadding(dp(24), dp(8), dp(24), dp(8))
        })
    }

    companion object {
        private const val EXTRA_PAGE = "page"
        private const val PAGE_SITE = "site"
        private const val PAGE_ABOUT = "about"
        private const val REPO = "https://github.com/Mahabul29/Hunter"
    }
}
