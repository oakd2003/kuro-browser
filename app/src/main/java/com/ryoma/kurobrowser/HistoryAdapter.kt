package com.ryoma.kurobrowser

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.ryoma.kurobrowser.data.Visit
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

sealed class HistoryRow {
    data class Header(val label: String) : HistoryRow()
    data class Item(val visit: Visit) : HistoryRow()
}

class HistoryAdapter(
    private val onOpen: (Visit) -> Unit,
    private val onDelete: (Visit) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var rows: List<HistoryRow> = emptyList()

    fun submit(context: android.content.Context, visits: List<Visit>) {
        rows = buildRows(context, visits)
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int =
        if (rows[position] is HistoryRow.Header) TYPE_HEADER else TYPE_ITEM

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderVH(inflater.inflate(R.layout.item_history_header, parent, false))
        } else {
            ItemVH(inflater.inflate(R.layout.item_history, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is HistoryRow.Header -> (holder as HeaderVH).bind(row.label)
            is HistoryRow.Item -> (holder as ItemVH).bind(row.visit)
        }
    }

    override fun getItemCount(): Int = rows.size

    private inner class HeaderVH(view: View) : RecyclerView.ViewHolder(view) {
        private val label: TextView = view.findViewById(R.id.headerLabel)
        fun bind(text: String) {
            label.text = text
        }
    }

    private inner class ItemVH(view: View) : RecyclerView.ViewHolder(view) {
        private val title: TextView = view.findViewById(R.id.itemTitle)
        private val url: TextView = view.findViewById(R.id.itemUrl)
        private val time: TextView = view.findViewById(R.id.itemTime)

        fun bind(visit: Visit) {
            title.text = visit.title?.takeIf { it.isNotBlank() } ?: visit.url
            url.text = visit.url
            time.text = timeFmt.format(visit.visitedAt)
            itemView.setOnClickListener { onOpen(visit) }
            itemView.setOnLongClickListener {
                onDelete(visit)
                true
            }
        }
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_ITEM = 1
        private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

        fun buildRows(context: android.content.Context, visits: List<Visit>): List<HistoryRow> {
            val result = mutableListOf<HistoryRow>()
            var lastLabel: String? = null
            for (v in visits) {
                val label = dateLabel(context, v.visitedAt)
                if (label != lastLabel) {
                    result.add(HistoryRow.Header(label))
                    lastLabel = label
                }
                result.add(HistoryRow.Item(v))
            }
            return result
        }

        private fun dateLabel(context: android.content.Context, ts: Long): String {
            val d = Calendar.getInstance().apply { timeInMillis = ts }
            val now = Calendar.getInstance()
            fun clear(c: Calendar) {
                c.set(Calendar.HOUR_OF_DAY, 0)
                c.set(Calendar.MINUTE, 0)
                c.set(Calendar.SECOND, 0)
                c.set(Calendar.MILLISECOND, 0)
            }
            clear(d)
            clear(now)
            val days = ((now.timeInMillis - d.timeInMillis) / 86_400_000L).toInt()
            return when (days) {
                0 -> context.getString(R.string.history_today)
                1 -> context.getString(R.string.history_yesterday)
                else -> {
                    val pattern = context.getString(
                        if (d.get(Calendar.YEAR) == now.get(Calendar.YEAR)) R.string.date_md
                        else R.string.date_ymd
                    )
                    SimpleDateFormat(pattern, Locale.getDefault()).format(d.time)
                }
            }
        }
    }
}
