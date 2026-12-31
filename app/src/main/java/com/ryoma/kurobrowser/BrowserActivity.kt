package com.ryoma.kurobrowser

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.DownloadManager
import android.text.Editable
import android.text.TextWatcher
import android.text.format.Formatter
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.ryoma.kurobrowser.data.HistoryRepository
import com.ryoma.kurobrowser.data.AppDatabase
import com.ryoma.kurobrowser.databinding.ActivityBrowserBinding
import com.ryoma.kurobrowser.databinding.DialogDownloadBinding
import com.ryoma.kurobrowser.databinding.DialogHttpAuthBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

class BrowserActivity : AppCompatActivity() {

    private lateinit var binding: ActivityBrowserBinding
    private var downloadWatch: Job? = null
    private var chipTicker: Job? = null
    private val stalledSince = HashMap<Long, Long>()
    private lateinit var history: HistoryRepository
    private var currentUrl: String = ""
    private var editing = false
    private var engine: SearchEngine = SearchEngine.DEFAULT
    /** PC 版で開くサイト（host）。DataStore から読み、以後は此処を見る。 */
    private val desktopHosts = mutableSetOf<String>()
    private var mobileUa: String = ""
    private var appliedDesktop = false
    private var uaSettling = false
    /** 既存タスクへ移って直に畳む道では binding を作らぬゆえ、以降の筈で見る。 */
    private var uiReady = false
    /** 頁が開いた小窓（Google ログインの popup など）。 */
    private var popupDialog: AlertDialog? = null
    private var popupWebView: WebView? = null

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            filePathCallback?.onReceiveValue(
                WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
            )
            filePathCallback = null
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 外から同じリンクを踏んだ時、既にそのリンクで開いているタスクがあれば其処へ移る。
        // 頁を読み直さぬゆえ、履歴も増えぬ。設定（既定は有効）で切れる。
        if (savedInstanceState == null && jumpToExistingTaskForIntent()) return

        binding = ActivityBrowserBinding.inflate(layoutInflater)
        setContentView(binding.root)
        uiReady = true

        history = HistoryRepository(this)
        setupWebView()
        setupBar()
        applyInsets()
        askNotifications()

        val savedUrl = savedInstanceState?.getString(KEY_URL)
        val intentUrl = intent.data?.toString()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (editing) {
                    exitEdit(cancel = true)
                } else if (binding.webView.canGoBack()) {
                    binding.webView.goBack()
                } else {
                    finishAndRemoveTask()
                }
            }
        })

        if (savedInstanceState != null) {
            binding.webView.restoreState(savedInstanceState)
            currentUrl = savedUrl ?: intentUrl ?: ""
            if (savedUrl == null) load(intentUrl)
        } else {
            load(intentUrl)
        }
    }

    private fun setupWebView() {
        val webView = binding.webView
        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        // 小窓を開く頁（Firebase のログインなど）が其れを待つゆえ、許して小窓を用意する。
        settings.setSupportMultipleWindows(true)
        settings.loadsImagesAutomatically = true
        settings.useWideViewPort = true
        // viewport 指定の無い頁を 980px で描いたまま縮小せぬと、PC 版のように見える。
        // Chrome と同じく、画面幅に合わせて縮小する。
        settings.loadWithOverviewMode = true
        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        mobileUa = Ua.clean(WebSettings.getDefaultUserAgent(this))
        settings.userAgentString = mobileUa
        lifecycleScope.launch {
            val store = Settings.get(this@BrowserActivity)
            store.ua()?.takeIf { it.isNotBlank() }?.let {
                mobileUa = it
                settings.userAgentString = it
            }
            desktopHosts.clear()
            desktopHosts.addAll(store.desktopSites())
            applyUaFor(hostOf(currentUrl), reload = false)
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onJsAlert(view: WebView, url: String, message: String, result: android.webkit.JsResult): Boolean {
                AlertDialog.Builder(this@BrowserActivity)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok) { _, _ -> result.confirm() }
                    .setOnCancelListener { result.cancel() }
                    .show()
                return true
            }

            override fun onJsConfirm(view: WebView, url: String, message: String, result: android.webkit.JsResult): Boolean {
                AlertDialog.Builder(this@BrowserActivity)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok) { _, _ -> result.confirm() }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> result.cancel() }
                    .setOnCancelListener { result.cancel() }
                    .show()
                return true
            }

            override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String, result: android.webkit.JsPromptResult): Boolean {
                val input = EditText(this@BrowserActivity).apply { setText(defaultValue) }
                AlertDialog.Builder(this@BrowserActivity)
                    .setMessage(message)
                    .setView(input)
                    .setPositiveButton(android.R.string.ok) { _, _ -> result.confirm(input.text.toString()) }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> result.cancel() }
                    .setOnCancelListener { result.cancel() }
                    .show()
                return true
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                this@BrowserActivity.filePathCallback?.onReceiveValue(null)
                this@BrowserActivity.filePathCallback = filePathCallback
                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                return try {
                    fileChooserLauncher.launch(intent)
                    true
                } catch (e: Exception) {
                    this@BrowserActivity.filePathCallback = null
                    false
                }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                updateTaskLabel(title)
            }

            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: android.os.Message
            ): Boolean {
                // 窓の指定付き（window.open の width/height など＝ログインの popup）だけを小窓にする。
                // target=_blank など素の新しい窓は、今の窓へ引き取って開く。
                if (isDialog) return openPopupWindow(resultMsg)
                return openInThisWindow(resultMsg)
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                return handleUrl(url)
            }

            @SuppressLint("deprecation")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = handleUrl(url)

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                currentUrl = url
                updateBar()
                applyUaFor(hostOf(url), reload = true)
            }

            override fun onPageFinished(view: WebView, url: String) {
                currentUrl = url
                uaSettling = false
                updateBar()
                if (appliedDesktop) fitDesktopPage(view)
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    val title = view.title
                    lifecycleScope.launch { history.record(url, title) }
                }
            }

            override fun onReceivedHttpAuthRequest(
                view: WebView,
                handler: android.webkit.HttpAuthHandler,
                host: String,
                realm: String
            ) {
                showHttpAuthDialog(host, realm, handler)
            }

            override fun onReceivedSslError(
                view: WebView,
                handler: SslErrorHandler,
                error: android.net.http.SslError
            ) {
                handler.cancel()
            }
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            startDownload(url, userAgent, contentDisposition, mimeType)
        }
    }

    /** 保存先とファイル名を確かめてから落とす。 */
    private fun startDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            toast(getString(R.string.download_failed))
            return
        }
        val suggestedName = Downloader.suggestFileName(url, contentDisposition)
        val dlg = DialogDownloadBinding.inflate(layoutInflater)
        dlg.dlUrl.text = url
        dlg.dlName.setText(suggestedName)
        dlg.dlName.setSelection(suggestedName.length)

        lifecycleScope.launch {
            dlg.dlDir.setText(Downloader.suggestSubdir(this@BrowserActivity))
        }

        AlertDialog.Builder(this)
            .setView(dlg.root)
            .setPositiveButton(R.string.dl_confirm) { _, _ ->
                val name = dlg.dlName.text.toString().trim()
                val dir = dlg.dlDir.text.toString().trim()
                if (name.isBlank()) {
                    toast(getString(R.string.download_failed))
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    Settings.get(this@BrowserActivity).setSubdir(dir)
                    val saved = try {
                        DirectDownloader.start(
                            this@BrowserActivity,
                            url,
                            userAgent ?: binding.webView.settings.userAgentString,
                            name,
                            dir,
                            mimeType,
                            currentUrl
                        )
                    } catch (e: Exception) {
                        android.util.Log.w("KuroDownload", "start failed: $url", e)
                        null
                    }
                    if (saved != null) {
                        toast(getString(R.string.download_started_fmt, name))
                        watchDownloads()
                    } else {
                        toast(getString(R.string.download_failed))
                    }
                }
            }
            .setNegativeButton(R.string.dl_cancel, null)
            .show()
    }

    /** 進行の通知を出す許し（Android 13 以降）。 */
    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7301)
        }
    }

    /** 頁が window.open で求めた小窓を開き、其の WebView を transport へ渡す。 */
    private fun openPopupWindow(resultMsg: android.os.Message): Boolean {
        if (isFinishing || isDestroyed) return false
        closePopupWindow()
        val popup = WebView(this)
        with(popup.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(false)
            userAgentString = binding.webView.settings.userAgentString
        }
        popup.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                popupHandleUrl(request.url.toString())

            @SuppressLint("deprecation")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                popupHandleUrl(url)
        }
        popup.webChromeClient = object : WebChromeClient() {
            override fun onCloseWindow(window: WebView) {
                closePopupWindow()
            }
        }
        val dialog = AlertDialog.Builder(this).setView(popup).create()
        dialog.setOnDismissListener {
            if (popupWebView === popup) {
                popupWebView = null
                popupDialog = null
                popup.destroy()
            }
        }
        popupDialog = dialog
        popupWebView = popup
        dialog.show()
        val transport = resultMsg.obj as? WebView.WebViewTransport
        if (transport == null) {
            closePopupWindow()
            return false
        }
        transport.webView = popup
        resultMsg.sendToTarget()
        return true
    }

    /** 素の新しい窓（target=_blank など）は小窓にせず、この WebView へ引き取って開く。 */
    private fun openInThisWindow(resultMsg: android.os.Message): Boolean {
        if (isFinishing || isDestroyed) return false
        val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
        val scratch = WebView(this)
        with(scratch.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            setSupportMultipleWindows(false)
            userAgentString = binding.webView.settings.userAgentString
        }
        var taken = false
        fun take(url: String): Boolean {
            if (taken) return true
            val scheme = Uri.parse(url).scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return false
            taken = true
            scratch.post { scratch.destroy() }
            load(url)
            return true
        }
        scratch.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                take(request.url.toString())

            @SuppressLint("deprecation")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = take(url)

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (!taken && take(url)) view.stopLoading()
            }
        }
        transport.webView = scratch
        resultMsg.sendToTarget()
        return true
    }

    /** 小窓の道は本窓と同じ規則で扱う。 */
    private fun popupHandleUrl(url: String): Boolean {
        val scheme = Uri.parse(url).scheme?.lowercase()
        if (scheme == "http" || scheme == "https") return false
        return handleUrl(url)
    }

    private fun closePopupWindow() {
        val dialog = popupDialog
        val popup = popupWebView
        popupDialog = null
        popupWebView = null
        dialog?.dismiss()
        popup?.destroy()
    }

    private fun handleUrl(url: String): Boolean {
        val uri = Uri.parse(url)
        return when (uri.scheme?.lowercase()) {
            "http", "https" -> {
                if (Downloader.isDownloadableUrl(url)) {
                    startDownload(
                        url, binding.webView.settings.userAgentString, null, null
                    )
                    true
                } else {
                    false
                }
            }
            // `intent://…#Intent;…;end` は Intent の書式じゃ——ACTION_VIEW に丸ごと渡しても解けぬ。
            // 解いて起動し、居なければ `browser_fallback_url`（無ければ market）へ落とす。
            "intent" -> {
                openIntentUrl(url)
                true
            }
            "market" -> {
                openMarket(uri)
                true
            }
            else -> {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (e: Exception) {
                    toast(getString(R.string.cannot_open))
                }
                true
            }
        }
    }

    /** intent:// を解いて起動する。解けぬ・居らぬ時は fallback（http なら頁の中で、market なら店へ）。 */
    private fun openIntentUrl(raw: String) {
        val parsed = try {
            Intent.parseUri(raw, Intent.URI_INTENT_SCHEME)
        } catch (e: Exception) {
            null
        }
        if (parsed == null) {
            toast(getString(R.string.cannot_open))
            return
        }
        val fallback = parsed.getStringExtra("browser_fallback_url")
        // 頁が差し込んだ component / selector は捨て、browsable の相手だけを探す
        parsed.component = null
        parsed.selector = null
        parsed.addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            startActivity(parsed)
        } catch (e: Exception) {
            if (!fallback.isNullOrBlank()) {
                openFallback(fallback)
            } else {
                toast(getString(R.string.cannot_open))
            }
        }
    }

    private fun openFallback(url: String) {
        when {
            url.startsWith("http://", true) || url.startsWith("https://", true) ->
                binding.webView.loadUrl(url)
            url.startsWith("market://", true) -> openMarket(Uri.parse(url))
            else -> try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e: Exception) {
                toast(getString(R.string.cannot_open))
            }
        }
    }

    /** 店（market://）へ。居らねば Web の店頁へ回す。 */
    private fun openMarket(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (e: Exception) {
            val id = uri.getQueryParameter("id")
            if (id.isNullOrBlank()) {
                toast(getString(R.string.cannot_open))
            } else {
                binding.webView.loadUrl("https://play.google.com/store/apps/details?id=$id")
            }
        }
    }

    /** 進行中の落とし物を帯の上に出す。落とし始めた瞬間から出すゆえ、DB の流れで見張る。 */
    private fun watchDownloads() {
        binding.downloadChip.setOnClickListener {
            startActivity(Intent(this, DownloadListActivity::class.java))
        }
        if (downloadWatch?.isActive != true) {
            downloadWatch = lifecycleScope.launch {
                AppDatabase.get(this@BrowserActivity).downloadDao().observe().collect { rows ->
                    if (rows.any { it.state == 0 }) startChipTicker() else stopChipTicker()
                }
            }
        }
        // 画面へ戻った時にも、すでに進行中の物をすぐ拾う
        startChipTicker()
    }

    /** 1 秒ごとに進行を描き直す。生きた落とし物が無くなれば自分で止まる。 */
    private fun startChipTicker() {
        if (chipTicker?.isActive == true) return
        chipTicker = lifecycleScope.launch {
            while (isActive) {
                val active = withContext(Dispatchers.IO) {
                    val dao = AppDatabase.get(this@BrowserActivity).downloadDao()
                    val entities = dao.all()
                    val dmIds = entities.map { it.id }.filter { it > 0 }
                    val dmById = if (dmIds.isEmpty()) emptyMap()
                    else Downloader.statuses(this@BrowserActivity, dmIds).associateBy { it.id }
                    entities.mapNotNull { e ->
                        dmById[e.id] ?: when (e.state) {
                            1 -> Downloader.DlStatus(
                                e.id, e.title, Downloader.SUCCESSFUL, e.total, e.total, 0
                            )
                            2 -> Downloader.DlStatus(
                                e.id, e.title, Downloader.FAILED, e.soFar, e.total, 0, e.error
                            )
                            else -> DirectDownloader.statusOf(e.id)
                        }
                    }.filter { Downloader.isActive(it) }
                }
                if (active.isEmpty()) {
                    binding.downloadChip.visibility = View.GONE
                    stalledSince.clear()
                    break
                }
                active.forEach { stalledSince.putIfAbsent(it.id, System.currentTimeMillis()) }
                val newest = active.first()
                val name = newest.title ?: "download"
                val extra = if (active.size > 1) getString(R.string.dl_chip_extra, active.size - 1) else ""
                val pct = Downloader.percent(newest)
                val soFar = Formatter.formatShortFileSize(this@BrowserActivity, newest.soFar)
                val total = if (newest.total > 0)
                    Formatter.formatShortFileSize(this@BrowserActivity, newest.total)
                else getString(R.string.dl_size_unknown)
                val waited = System.currentTimeMillis() - (stalledSince[newest.id] ?: System.currentTimeMillis())
                val stuck = newest.soFar == 0L && waited > 20_000L
                binding.downloadChip.visibility = View.VISIBLE
                binding.downloadChipText.text = when {
                    newest.message != null ->
                        getString(R.string.dl_chip_msg, "$name$extra", newest.message)
                    stuck -> getString(R.string.dl_chip_stuck, "$name$extra", (waited / 1000).toInt())
                    newest.status == DownloadManager.STATUS_PAUSED ->
                        getString(R.string.dl_chip_wait, "$name$extra") + "（" + pauseWord(newest.reason) + "）"
                    pct >= 0 -> getString(R.string.dl_chip_fmt, "$name$extra", pct, soFar, total)
                    else -> getString(R.string.dl_chip_wait, "$name$extra")
                }
                binding.downloadChipBar.progress = if (pct >= 0) pct else 0
                delay(1000)
            }
            chipTicker = null
        }
    }

    private fun stopChipTicker() {
        chipTicker?.cancel()
        chipTicker = null
        binding.downloadChip.visibility = View.GONE
        stalledSince.clear()
    }

    private fun pauseWord(reason: Int): String = when (reason) {
        DownloadManager.PAUSED_WAITING_FOR_NETWORK -> getString(R.string.dl_pause_network)
        DownloadManager.PAUSED_WAITING_TO_RETRY -> getString(R.string.dl_pause_retry)
        DownloadManager.PAUSED_QUEUED_FOR_WIFI -> getString(R.string.dl_pause_wifi)
        else -> getString(R.string.dl_pause_unknown)
    }

    /** タスク一覧（最近使ったアプリ）の名を、頁の題にする。 */
    private fun updateTaskLabel(title: String?) {
        val label = (title ?: "").trim().ifBlank { getString(R.string.app_name) }
        val short = if (label.length > 60) label.take(60) + "…" else label
        try {
            setTaskDescription(android.app.ActivityManager.TaskDescription(short, R.drawable.ic_launcher))
        } catch (e: Exception) {
            android.util.Log.w("KuroTask", "setTaskDescription failed", e)
        }
    }

    private fun showHttpAuthDialog(host: String, realm: String, handler: android.webkit.HttpAuthHandler) {
        val dialogBinding = DialogHttpAuthBinding.inflate(layoutInflater)
        dialogBinding.authHost.text = "$realm\n$host"
        AlertDialog.Builder(this)
            .setTitle(R.string.auth_title)
            .setView(dialogBinding.root)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                handler.proceed(
                    dialogBinding.authUser.text.toString(),
                    dialogBinding.authPassword.text.toString()
                )
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> handler.cancel() }
            .setOnCancelListener { handler.cancel() }
            .show()
    }

    private fun setupBar() {
        binding.bar.btnClose.setOnClickListener { finishAndRemoveTask() }

        binding.bar.urlBlock.setOnClickListener { enterEdit() }
        binding.bar.urlBlock.setOnLongClickListener {
            copyUrl()
            true
        }

        binding.bar.urlEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE ||
                actionId == EditorInfo.IME_NULL
            ) {
                submitAddress(binding.bar.urlEdit.text.toString())
                true
            } else {
                false
            }
        }
        binding.bar.urlEdit.setOnKeyListener { _, keyCode, event ->
            if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) &&
                event.action == KeyEvent.ACTION_DOWN
            ) {
                submitAddress(binding.bar.urlEdit.text.toString())
                true
            } else {
                false
            }
        }

        binding.bar.urlEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = updateSuggestions()
        })

        binding.bar.btnMain.setOnClickListener { openMainBrowser() }
        binding.bar.btnMain.setOnLongClickListener {
            showBrowserChooser()
            true
        }

        binding.bar.btnMore.setOnClickListener { showMoreMenu() }
        refreshMainIcon()
    }

    /** 入力に合わせて「へ移動」「で検索」の候補行を出す。空・非編集なら畳む。 */
    private fun updateSuggestions() {
        val rows = if (!editing) emptyList()
        else AddrSuggest.build(this, binding.bar.urlEdit.text.toString(), engine)
        val go = rows.firstOrNull { it.isGo }
        val search = rows.firstOrNull { !it.isGo }
        if (go != null) {
            binding.suggestGoRow.text = go.label
            binding.suggestGoRow.visibility = View.VISIBLE
            binding.suggestGoRow.setOnClickListener {
                exitEdit(cancel = false)
                load(go.url)
            }
        } else {
            binding.suggestGoRow.visibility = View.GONE
        }
        if (search != null) {
            binding.suggestSearchRow.text = search.label
            binding.suggestSearchRow.visibility = View.VISIBLE
            binding.suggestSearchRow.setOnClickListener {
                exitEdit(cancel = false)
                load(search.url)
            }
        } else {
            binding.suggestSearchRow.visibility = View.GONE
        }
        binding.suggestionPanel.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
    }

    /**
     * 住所欄の入力を開く。URL に読めぬ語は、設定の検索先へ送る（v1 の「検索は無い」を改めた）。
     */
    private fun submitAddress(raw: String) {
        lifecycleScope.launch {
            val url = Address.resolve(raw, engine)
            if (url == null) {
                toast(getString(R.string.invalid_url))
            } else {
                exitEdit(cancel = false)
                load(url)
            }
        }
    }

    /** メインの口には、選んだブラウザの絵柄を出す（未登録なら「メイン」の字）。 */
    private fun refreshMainIcon() {
        lifecycleScope.launch {
            val pkg = Settings.get(this@BrowserActivity).mainBrowser()
            val drawable = pkg?.let {
                try {
                    packageManager.getApplicationIcon(it)
                } catch (e: Exception) {
                    null
                }
            }
            if (drawable == null) {
                binding.bar.btnMainIcon.visibility = View.GONE
                binding.bar.btnMainText.visibility = View.VISIBLE
            } else {
                binding.bar.btnMainIcon.setImageDrawable(drawable)
                binding.bar.btnMainIcon.visibility = View.VISIBLE
                binding.bar.btnMainText.visibility = View.GONE
            }
        }
    }

    private fun hostOf(url: String?): String? =
        if (url.isNullOrBlank()) null else runCatching { Uri.parse(url).host }.getOrNull()

    private fun isDesktopHost(host: String?): Boolean = host != null && host in desktopHosts

    /**
     * url の host に合わせて UA を切り替える。食い違えば一度だけ読み直す
     * （設定を変えた直後の頁へ即座に効かせる為）。
     */
    private fun applyUaFor(host: String?, reload: Boolean) {
        val want = isDesktopHost(host)
        if (want == appliedDesktop) return
        appliedDesktop = want
        val web = binding.webView
        web.settings.userAgentString = if (want) Ua.desktop(mobileUa) else mobileUa
        if (reload && !uaSettling && web.url != null) {
            uaSettling = true
            web.post { web.reload() }
        }
    }

    /**
     * PC 版の頁が画面より広い時、画面幅に収まるまで縮める（Chrome の PC 版と同じ見え方）。
     * 頁が自分で width=device-width を名乗っておる時は其れを尊重し、触らぬ。
     */
    private fun fitDesktopPage(view: WebView) {
        view.evaluateJavascript(
            "(function(){var d=document.documentElement;" +
                "var v=document.querySelector('meta[name=viewport]');" +
                "var own=v&&/width\\s*=\\s*device-width/.test(v.content||'');" +
                "return own?0:Math.max(d.scrollWidth,d.clientWidth);})()"
        ) { raw ->
            val w = raw.trim('"').toFloatOrNull() ?: 0f
            if (w <= 0f) return@evaluateJavascript
            val vw = view.width / resources.displayMetrics.density
            if (w > vw + 8f) {
                view.zoomBy((vw / w).coerceIn(0.2f, 1f))
            }
        }
    }

    /** いまの頁の host を PC 版で開く／戻す。 */
    private fun toggleDesktopSite() {
        val host = hostOf(currentUrl) ?: hostOf(binding.webView.url)
        if (host == null) {
            toast(getString(R.string.desktop_unavailable))
            return
        }
        val on = host !in desktopHosts
        if (on) desktopHosts.add(host) else desktopHosts.remove(host)
        lifecycleScope.launch {
            Settings.get(this@BrowserActivity).setDesktopSite(host, on)
        }
        appliedDesktop = !on          // 反転させて、UA の入れ替えを必ず通す
        applyUaFor(host, reload = false)
        binding.webView.reload()
    }

    private fun showMoreMenu() {
        val popup = PopupMenu(this, binding.bar.btnMore)
        popup.menu.add(0, MENU_BACK, 0, R.string.menu_back).isEnabled = binding.webView.canGoBack()
        popup.menu.add(0, MENU_FORWARD, 1, R.string.menu_forward).isEnabled = binding.webView.canGoForward()
        popup.menu.add(0, MENU_RELOAD, 2, R.string.menu_reload)
        val desktop = popup.menu.add(0, MENU_DESKTOP, 3, R.string.menu_desktop_site)
        desktop.isCheckable = true
        desktop.isChecked = isDesktopHost(hostOf(currentUrl) ?: hostOf(binding.webView.url))
        popup.menu.add(0, MENU_FIND, 4, R.string.menu_find)
        popup.menu.add(0, MENU_SHARE, 5, R.string.menu_share)
        popup.menu.add(0, MENU_HISTORY, 6, R.string.menu_history)
        popup.menu.add(0, MENU_DOWNLOADS, 7, R.string.menu_downloads)
        popup.menu.add(0, MENU_SETTINGS, 8, R.string.menu_settings)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_BACK -> if (binding.webView.canGoBack()) binding.webView.goBack()
                MENU_FORWARD -> if (binding.webView.canGoForward()) binding.webView.goForward()
                MENU_RELOAD -> binding.webView.reload()
                MENU_DESKTOP -> toggleDesktopSite()
                MENU_FIND -> showFindBar()
                MENU_SHARE -> sharePage()
                MENU_HISTORY -> startActivity(Intent(this, StartActivity::class.java))
                MENU_DOWNLOADS -> startActivity(Intent(this, DownloadListActivity::class.java))
                MENU_SETTINGS -> startActivity(Intent(this, SettingsActivity::class.java))
            }
            true
        }
        popup.show()
    }

    /** 今の頁の URL と題を、他のアプリへ渡す。 */
    private fun sharePage() {
        val url = binding.webView.url
        if (url.isNullOrBlank()) {
            toast(getString(R.string.no_url))
            return
        }
        val title = binding.webView.title
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
            if (!title.isNullOrBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
        }
        startActivity(Intent.createChooser(send, getString(R.string.menu_share)))
    }

    /** 頁の中の語を探す。入れるほどに当たりを塗り、次へで送る。 */
    private fun showFindBar() {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val input = android.widget.EditText(this).apply {
            hint = getString(R.string.find_hint)
            setSingleLine()
        }
        val wrap = android.widget.FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input, android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.find_title)
            .setView(wrap)
            .setPositiveButton(R.string.find_next, null)
            .setNegativeButton(R.string.find_close) { _, _ -> binding.webView.clearMatches() }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (input.text.isNullOrEmpty()) return@setOnClickListener
                binding.webView.findNext(true)
            }
            input.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) {
                    val q = s?.toString().orEmpty()
                    if (q.isEmpty()) binding.webView.clearMatches() else binding.webView.findAllAsync(q)
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        dialog.show()
    }

    private fun openMainBrowser() {
        lifecycleScope.launch {
            val main = Settings.get(this@BrowserActivity).mainBrowser()
            if (main == null) {
                toast(getString(R.string.no_main_browser))
                startActivity(Intent(this@BrowserActivity, SettingsActivity::class.java))
            } else {
                val ok = Browsers.openInBrowser(this@BrowserActivity, currentUrl, main)
                if (!ok) toast(getString(R.string.cannot_open))
            }
        }
    }

    private fun showBrowserChooser() {
        lifecycleScope.launch {
            val registered = Settings.get(this@BrowserActivity).mainBrowser()
            BrowserPicker.show(this@BrowserActivity, registered) { picked ->
                val ok = Browsers.openInBrowser(
                    this@BrowserActivity, currentUrl, picked.activityInfo.packageName
                )
                if (!ok) toast(getString(R.string.cannot_open))
            }
        }
    }

    private fun enterEdit() {
        editing = true
        binding.bar.titleView.visibility = View.GONE
        binding.bar.urlView.visibility = View.GONE
        binding.bar.urlEditRow.visibility = View.VISIBLE
        binding.bar.urlEdit.setText(currentUrl)
        binding.bar.urlEdit.selectAll()
        binding.bar.urlEdit.requestFocus()
        updateSuggestions()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        imm.showSoftInput(binding.bar.urlEdit, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
    }

    private fun exitEdit(cancel: Boolean) {
        editing = false
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        imm.hideSoftInputFromWindow(binding.bar.urlEdit.windowToken, 0)
        binding.bar.urlEditRow.visibility = View.GONE
        binding.suggestionPanel.visibility = View.GONE
        updateBar()
    }

    private fun copyUrl() {
        if (currentUrl.isBlank()) {
            toast(getString(R.string.no_url))
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("url", currentUrl))
        toast(getString(R.string.url_copied))
    }

    private fun updateBar() {
        val title = binding.webView.title
        if (title.isNullOrBlank()) {
            binding.bar.titleView.visibility = View.GONE
        } else {
            binding.bar.titleView.visibility = View.VISIBLE
            binding.bar.titleView.text = title
        }
        binding.bar.urlView.text = currentUrl
    }

    private fun load(url: String?) {
        if (url.isNullOrBlank()) return
        currentUrl = url
        updateBar()
        // 初回の読込・住所欄からの読込も、踏んだ時と同じくダウンロードの判定を通す
        if ((url.startsWith("http://") || url.startsWith("https://")) &&
            Downloader.isDownloadableUrl(url)
        ) {
            startDownload(url, binding.webView.settings.userAgentString, null, null)
            return
        }
        applyUaFor(hostOf(url), reload = false)
        binding.webView.loadUrl(url)
    }

    /**
     * 外（別のアプリ）から VIEW で来た時、同じ URL を土台にしたタスクが既にあれば
     * 其処を前に出し、この空のタスクは畳む。移った先が別の頁を出しておっても構わぬ。
     */
    private fun jumpToExistingTaskForIntent(): Boolean {
        val incoming = intent ?: return false
        if (incoming.action != Intent.ACTION_VIEW) return false
        if (incoming.getBooleanExtra(EXTRA_LAUNCHED_INTERNALLY, false)) return false
        val url = incoming.data?.toString()?.trim().orEmpty()
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return false

        val reuse = try {
            runBlocking { Settings.get(this@BrowserActivity).reuseTask() }
        } catch (e: Exception) {
            true
        }
        if (!reuse) return false

        val target = findTaskForUrl(url) ?: return false
        return try {
            target.moveToFront()
            finishAndRemoveTask()
            true
        } catch (e: Exception) {
            android.util.Log.w("KuroTask", "moveToFront failed: $url", e)
            false
        }
    }

    /** このアプリのタスクのうち、土台の URL が同じ物を新しい順に探す。 */
    private fun findTaskForUrl(url: String): android.app.ActivityManager.AppTask? {
        val manager = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val mine = taskId
        return try {
            manager.appTasks.firstOrNull { task ->
                val info = task.taskInfo ?: return@firstOrNull false
                info.taskId != mine && info.baseIntent?.data?.toString()?.trim() == url
            }
        } catch (e: Exception) {
            android.util.Log.w("KuroTask", "appTasks failed", e)
            null
        }
    }

    private fun applyInsets() {
        // 頁の上端がステータスバーに潜らぬよう、systemBars の分だけ根に余白を足す。
        // 端末が端まで描く設定（Android 15 以降は targetSdk 35 で強制）の時だけ
        // insets に値が入るゆえ、旧い端末では 0 のまま何も変わらぬ。
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            if (v.paddingTop != bars.top || v.paddingLeft != bars.left || v.paddingRight != bars.right) {
                v.setPadding(bars.left, bars.top, bars.right, v.paddingBottom)
            }
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.bar.root) { v, insets ->
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val system = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val bottom = maxOf(ime.bottom, system.bottom)
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, bottom)
            insets
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (uiReady) {
            binding.webView.saveState(outState)
            outState.putString(KEY_URL, currentUrl)
        }
    }

    override fun onPause() {
        if (uiReady) binding.webView.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (!uiReady) return
        watchDownloads()
        binding.webView.onResume()
        refreshMainIcon()
        lifecycleScope.launch {
            engine = SearchEngine.of(Settings.get(this@BrowserActivity).searchEngine())
            if (editing) updateSuggestions()
        }
    }

    override fun onDestroy() {
        downloadWatch?.cancel()
        chipTicker?.cancel()
        if (uiReady) binding.webView.destroy()
        super.onDestroy()
    }

    companion object {
        /** アプリ自身が開く時（履歴の行など）に添える。これがあれば既存タスクへは移らぬ。 */
        const val EXTRA_LAUNCHED_INTERNALLY = "kuro_launched_internally"

        private const val KEY_URL = "kuro_url"
        private const val MENU_BACK = 1
        private const val MENU_FORWARD = 2
        private const val MENU_RELOAD = 3
        private const val MENU_FIND = 4
        private const val MENU_SHARE = 5
        private const val MENU_HISTORY = 6
        private const val MENU_DOWNLOADS = 7
        private const val MENU_SETTINGS = 8
        private const val MENU_DESKTOP = 9
    }
}
