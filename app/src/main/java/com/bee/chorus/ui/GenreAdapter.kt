package com.bee.chorus.ui

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bee.chorus.R

/**
 * RecyclerView adapter for the genre browser's root level: the library's genres as
 * (genre name, tracks-in-genre) pairs.
 *
 * Rows come from `R.layout.item_genre` (note badge, name, muted count, chevron) —
 * the genre twin of [FolderAdapter]. Tapping fires [onClick] with the genre's name;
 * the panel resolves it against the injected tracks.
 */
class GenreAdapter(
    var onClick: ((String) -> Unit)? = null
) : RecyclerView.Adapter<GenreAdapter.VH>() {

    private val items = ArrayList<Pair<String, Int>>()

    /** Replace the contents and rebind. */
    @SuppressLint("NotifyDataSetChanged")
    fun submit(list: List<Pair<String, Int>>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_genre, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])

    inner class VH(view: View) : RecyclerView.ViewHolder(view) {
        private val title: TextView = view.findViewById(R.id.title)
        private val count: TextView = view.findViewById(R.id.count)

        init {
            // Set once: resolves its own position at click time, so no re-binding and
            // no allocation per bind. getOrNull rather than items[p] — a stale index is
            // a no-op instead of an exception.
            itemView.setOnClickListener {
                val p = bindingAdapterPosition
                if (p != RecyclerView.NO_POSITION) {
                    items.getOrNull(p)?.let { onClick?.invoke(it.first) }
                }
            }
        }

        fun bind(item: Pair<String, Int>) {
            title.text = item.first
            count.text = itemView.context.resources.getQuantityString(
                R.plurals.panel_track_count, item.second, item.second
            )
        }
    }
}
