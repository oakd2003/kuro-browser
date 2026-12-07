package com.ryoma.kurobrowser

import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.Intent
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.ryoma.kurobrowser.data.HistoryRepository
import com.ryoma.kurobrowser.databinding.ActivitySettingsBinding
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var settings: Settings
    private lateinit var history: HistoryRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        Insets.pad(binding.root)
        binding.backButton.setOnClickListener { finish() }

        settings = Settings.get(this)
        history = HistoryRepository(this)

        setupAppearance()
        setupSubdir()
        setupRetention()
        setupReuseTask()
        setupNotifyOpen()
        setupSearchEngine()
        setupClearHistory()
        setupMainBrowser()
        setupDefaultBrowser()
        setupVersion()
    }

    private fun setupAppearance() {
        val show = { binding.appearanceValue.text = Theme.label(this, Theme.mode(this)) }
        show()
        binding.appearanceRow.setOnClickListener {
            val modes = intArrayOf(Theme.SYSTEM, Theme.LIGHT, Theme.DARK)
            val labels = modes.map { Theme.label(this, it) }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle(R.string.appearance_title)
                .setSingleChoiceItems(labels, modes.indexOf(Theme.mode(this))) { dialog, which ->
                    Theme.set(this, modes[which])
                    Theme.apply(modes[which])
                    dialog.dismiss()
                }
                .show()
        }
    }

    private fun setupSubdir() {
        lifecycleScope.launch {
            settings.subdirFlow.collect { value ->
                if (binding.subdirInput.text.toString() != value) {
                    binding.subdirInput.setText(value)
                }
            }
        }
        binding.subdirInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveSubdir()
                true
            } else {
                false
            }
        }
        binding.saveSubdir.setOnClickListener { saveSubdir() }
    }

    private fun saveSubdir() {
        val value = binding.subdirInput.text.toString().trim()
        lifecycleScope.launch { settings.setSubdir(value) }
    }

    private fun setupRetention() {
        lifecycleScope.launch {
            settings.retentionFlow.collect { days ->
                binding.retentionValue.text = retentionLabel(days)
            }
        }
        binding.retentionRow.setOnClickListener {
            val options = RETENTION_OPTIONS
            val labels = options.map { it.first }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle(R.string.retention_title)
                .setItems(labels) { _, which ->
                    lifecycleScope.launch {
                        settings.setRetention(options[which].second)
                        history.sweep()
                    }
                }
                .show()
        }
    }

    private fun setupClearHistory() {
        binding.clearHistory.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.clear_history_title)
                .setMessage(R.string.clear_history_message)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    lifecycleScope.launch { history.clear() }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    /** 住所欄の語を送る検索先を選ぶ。 */
    /** 完了通知をタップした時、一覧を開くかファイルを開くか。 */
    private fun setupNotifyOpen() {
        lifecycleScope.launch {
            settings.notifyOpenFileFlow.collect { on ->
                binding.notifyOpenValue.text =
                    getString(if (on) R.string.notify_open_file else R.string.notify_open_list)
            }
        }
        binding.notifyOpenRow.setOnClickListener {
            lifecycleScope.launch {
                val on = settings.notifyOpenFile()
                val labels = arrayOf(
                    getString(R.string.notify_open_list),
                    getString(R.string.notify_open_file)
                )
                AlertDialog.Builder(this@SettingsActivity)
                    .setTitle(R.string.notify_open_title)
                    .setSingleChoiceItems(labels, if (on) 1 else 0) { dialog, which ->
                        lifecycleScope.launch { settings.setNotifyOpenFile(which == 1) }
                        dialog.dismiss()
                    }
                    .show()
            }
        }
    }

    private fun setupSearchEngine() {
        val engines = SearchEngine.values()
        lifecycleScope.launch {
            settings.searchEngineFlow.collect { id ->
                binding.searchEngineValue.text = SearchEngine.of(id).label
            }
        }
        binding.searchEngineRow.setOnClickListener {
            lifecycleScope.launch {
                val current = SearchEngine.of(settings.searchEngine())
                val labels = engines.map { it.label }.toTypedArray()
                AlertDialog.Builder(this@SettingsActivity)
                    .setTitle(R.string.search_engine_title)
                    .setSingleChoiceItems(labels, engines.indexOf(current)) { dialog, which ->
                        lifecycleScope.launch { settings.setSearchEngine(engines[which].id) }
                        dialog.dismiss()
                    }
                    .show()
            }
        }
    }

    /** 外から同じリンクを踏んだ時、既存のタスクへ移るか、毎回新しく開くか。 */
    private fun setupReuseTask() {
        lifecycleScope.launch {
            settings.reuseTaskFlow.collect { on ->
                binding.reuseTaskValue.text =
                    getString(if (on) R.string.reuse_task_on else R.string.reuse_task_off)
            }
        }
        binding.reuseTaskRow.setOnClickListener {
            lifecycleScope.launch {
                val on = settings.reuseTask()
                val labels = arrayOf(
                    getString(R.string.reuse_task_on),
                    getString(R.string.reuse_task_off)
                )
                AlertDialog.Builder(this@SettingsActivity)
                    .setTitle(R.string.reuse_task_title)
                    .setSingleChoiceItems(labels, if (on) 0 else 1) { dialog, which ->
                        lifecycleScope.launch { settings.setReuseTask(which == 0) }
                        dialog.dismiss()
                    }
                    .show()
            }
        }
    }

    private fun setupMainBrowser() {
        lifecycleScope.launch {
            settings.mainBrowserFlow.collect { pkg ->
                binding.mainBrowserValue.text =
                    if (pkg == null) getString(R.string.not_set) else resolveLabel(pkg)
                val icon = pkg?.let {
                    try {
                        packageManager.getApplicationIcon(it)
                    } catch (e: Exception) {
                        null
                    }
                }
                binding.mainBrowserIcon.setImageDrawable(icon)
                binding.mainBrowserIcon.visibility =
                    if (icon == null) android.view.View.GONE else android.view.View.VISIBLE
                binding.clearMainBrowser.visibility =
                    if (pkg == null) android.view.View.GONE else android.view.View.VISIBLE
            }
        }
        binding.mainBrowserRow.setOnClickListener {
            lifecycleScope.launch {
                val registered = settings.mainBrowser()
                BrowserPicker.show(this@SettingsActivity, registered) { picked ->
                    lifecycleScope.launch {
                        settings.setMainBrowser(picked.activityInfo.packageName)
                    }
                }
            }
        }
        binding.clearMainBrowser.setOnClickListener {
            lifecycleScope.launch { settings.setMainBrowser(null) }
        }
    }

    private fun setupDefaultBrowser() {
        refreshDefaultBrowserLabel()
        binding.defaultBrowser.setOnClickListener {
            val roleManager = getSystemService(RoleManager::class.java)
            val intent = roleManager.createRequestRoleIntent(RoleManager.ROLE_BROWSER)
            intent.putExtra(Intent.EXTRA_PACKAGE_NAME, packageName)
            try {
                // 呼び元の名は startActivityForResult でしか伝わらぬ機種がある
                // （API 30 の一加で実測：plain の startActivity では package=null で即断られた）。
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQ_ROLE)
            } catch (e: Exception) {
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                } catch (e2: Exception) {
                    // ignore
                }
            }
        }
    }

    private fun setupVersion() {
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (e: Exception) {
            "?"
        }
        binding.versionText.text = getString(R.string.version_fmt, version)
        binding.versionText.setOnLongClickListener {
            AlertDialog.Builder(this)
                .setTitle("ブラウザの検出結果")
                .setMessage(Browsers.diagnostics(this))
                .setPositiveButton(android.R.string.ok, null)
                .show()
            true
        }
    }

    private fun resolveLabel(pkg: String): String = try {
        val info = packageManager.getApplicationInfo(pkg, 0)
        packageManager.getApplicationLabel(info).toString()
    } catch (e: Exception) {
        pkg
    }

    private fun retentionLabel(days: Int): String =
        RETENTION_OPTIONS.firstOrNull { it.second == days }?.first ?: "$days"

    @Deprecated("呼び元の名を伝えるためだけに使う（API 30 の一加対策）")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_ROLE) refreshDefaultBrowserLabel()
    }

    private fun refreshDefaultBrowserLabel() {
        val roleManager = getSystemService(RoleManager::class.java)
        val held = roleManager.isRoleAvailable(RoleManager.ROLE_BROWSER) &&
            roleManager.isRoleHeld(RoleManager.ROLE_BROWSER)
        binding.defaultBrowser.text = if (held) getString(R.string.default_browser_held)
            else getString(R.string.default_browser_set)
    }

    companion object {
        private const val REQ_ROLE = 7302
        private val RETENTION_OPTIONS = listOf(
            "残さない" to 0,
            "1日" to 1,
            "7日" to 7,
            "30日" to 30,
            "90日" to 90,
            "無期限" to -1
        )
    }
}
