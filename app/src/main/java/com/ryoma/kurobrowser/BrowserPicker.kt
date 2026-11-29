package com.ryoma.kurobrowser

import android.app.AlertDialog
import android.content.Context
import android.content.pm.ResolveInfo
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.TextView
import com.ryoma.kurobrowser.databinding.ItemAppBinding

object BrowserPicker {

    fun show(
        context: Context,
        registered: String?,
        onPicked: (ResolveInfo) -> Unit
    ) {
        val browsers = Browsers.queryBrowsers(context)
        if (browsers.isEmpty()) {
            AlertDialog.Builder(context)
                .setMessage(R.string.no_browsers)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        val adapter = AppAdapter(context, browsers, registered)
        AlertDialog.Builder(context)
            .setTitle(R.string.choose_browser)
            .setAdapter(adapter) { _, which -> onPicked(browsers[which]) }
            .show()
    }

    private class AppAdapter(
        context: Context,
        private val items: List<ResolveInfo>,
        private val registered: String?
    ) : ArrayAdapter<ResolveInfo>(context, 0, items) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val binding = convertView?.let { ItemAppBinding.bind(it) }
                ?: ItemAppBinding.inflate(LayoutInflater.from(context), parent, false)
            val info = items[position]
            val pm = context.packageManager
            binding.appIcon.setImageDrawable(info.loadIcon(pm))
            val label = info.loadLabel(pm).toString()
            binding.appName.text =
                if (info.activityInfo.packageName == registered) "✓ $label" else label
            return binding.root
        }
    }
}
