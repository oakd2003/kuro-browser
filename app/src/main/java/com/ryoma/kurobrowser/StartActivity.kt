package com.ryoma.kurobrowser

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.ryoma.kurobrowser.data.HistoryRepository
import com.ryoma.kurobrowser.databinding.ActivityStartBinding
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

class StartActivity : AppCompatActivity() {

    private lateinit var binding: ActivityStartBinding
    private var engine: SearchEngine = SearchEngine.DEFAULT
    private lateinit var repo: HistoryRepository
    private lateinit var adapter: HistoryAdapter
    private val query = MutableStateFlow("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityStartBinding.inflate(layoutInflater)
        setContentView(binding.root)
        Insets.pad(binding.root)

        repo = HistoryRepository(this)
        adapter = HistoryAdapter(
            onOpen = { visit -> openInNewTask(visit.url) },
            onDelete = { visit ->
                lifecycleScope.launch { repo.delete(visit.id) }
            }
        )

        binding.historyList.layoutManager = LinearLayoutManager(this)
        binding.historyList.adapter = adapter

        binding.addressInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE ||
                actionId == EditorInfo.IME_NULL
            ) {
                navigate(binding.addressInput.text.toString())
                true
            } else {
                false
            }
        }
        binding.addressInput.setOnKeyListener { _, keyCode, event ->
            if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) &&
                event.action == KeyEvent.ACTION_DOWN
            ) {
                navigate(binding.addressInput.text.toString())
                true
            } else {
                false
            }
        }

        binding.addressInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = updateSuggestions()
        })

        binding.searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                query.value = binding.searchInput.text.toString().trim()
                true
            } else {
                false
            }
        }

        binding.downloadsButton.setOnClickListener {
            startActivity(Intent(this, DownloadListActivity::class.java))
        }

        BarKit.setup(
            this,
            binding.bar,
            getString(R.string.menu_history),
            listOf(
                BAR_DOWNLOADS to R.string.menu_downloads,
                BAR_SETTINGS to R.string.menu_settings
            )
        ) { id ->
            when (id) {
                BAR_DOWNLOADS -> startActivity(Intent(this, DownloadListActivity::class.java))
                BAR_SETTINGS -> startActivity(Intent(this, SettingsActivity::class.java))
            }
        }

        binding.settingsButton.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        observeHistory()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeHistory() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                query
                    .debounce(200)
                    .distinctUntilChanged()
                    .flatMapLatest { q ->
                        if (q.isBlank()) repo.observe() else repo.search(q)
                    }
                    .collect { visits ->
                        binding.historyList.visibility =
                            if (visits.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
                        binding.emptyView.visibility =
                            if (visits.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
                        adapter.submit(this@StartActivity, visits)
                    }
            }
        }
    }

    private companion object {
        const val BAR_DOWNLOADS = 1
        const val BAR_SETTINGS = 2
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            repo.sweep()
            engine = SearchEngine.of(Settings.get(this@StartActivity).searchEngine())
            updateSuggestions()
        }
    }

    /** 入力に合わせて「へ移動」「で検索」の候補行を出す。空なら畳む。 */
    private fun updateSuggestions() {
        val rows = AddrSuggest.build(this, binding.addressInput.text.toString(), engine)
        val go = rows.firstOrNull { it.isGo }
        val search = rows.firstOrNull { !it.isGo }
        if (go != null) {
            binding.suggestGoRow.text = go.label
            binding.suggestGoRow.visibility = View.VISIBLE
            binding.suggestGoRow.setOnClickListener { openInNewTask(go.url) }
        } else {
            binding.suggestGoRow.visibility = View.GONE
        }
        if (search != null) {
            binding.suggestSearchRow.text = search.label
            binding.suggestSearchRow.visibility = View.VISIBLE
            binding.suggestSearchRow.setOnClickListener { openInNewTask(search.url) }
        } else {
            binding.suggestSearchRow.visibility = View.GONE
        }
        binding.suggestionPanel.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun navigate(input: String) {
        lifecycleScope.launch {
            val url = Address.resolve(input, engine)
            if (url == null) {
                toast(getString(R.string.invalid_url))
                return@launch
            }
            openInNewTask(url)
        }
    }

    private fun openInNewTask(url: String) {
        val intent = Intent(this, BrowserActivity::class.java)
            .setData(android.net.Uri.parse(url))
            .putExtra(BrowserActivity.EXTRA_LAUNCHED_INTERNALLY, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        startActivity(intent)
    }

    private fun toast(msg: String) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
    }
}
