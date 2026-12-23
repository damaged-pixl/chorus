package com.bee.chorus.ui

import android.content.Context
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bee.chorus.R
import com.bee.chorus.data.Favourites
import com.bee.chorus.data.Track

/**
 * Genre browse: the library's genres, and one genre's tracks underneath.
 *
 * Two levels in one panel, walked like the artist browse: the crumb strip reads
 * "Genres" at the root, and the host's back step ([goUp]) returns there. Tapping a
 * genre swaps the list to its tracks as ordinary track rows ([TrackAdapter], the same
 * rows the track list uses — star, now-playing cue and options all work).
 *
 * The host injects the tracks through [setLibrary]; genres are grouped from
 * [Track.genre] (filled by the library scan; files without one are not listed).
 * Nothing is cached to disk and no listener is held — the panel is a pure view over
 * injected state, like the other browse panels.
 */
class GenrePanel @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null
) : LinearLayout(ctx, attrs) {

    private val crumbBar: LinearLayout
    private val emptyView: TextView
    private val listView: RecyclerView

    /** One adapter per level, swapped on the shared RecyclerView. */
    private val genreAdapter = GenreAdapter(onClick = { name -> openGenre(name) })
    private val trackAdapter = TrackAdapter(
        onClick = { position, tracks ->
            tracks.getOrNull(position)?.let { onTrackClick?.invoke(it, tracks) }
        },
        onLongClick = { track -> onTrackLongClick?.invoke(track) }
    )

    /** The whole library's tracks, injected once; genres are grouped from it. */
    private var allTracks: List<Track> = emptyList()

    /** Root rows (label, track count) in display order, built by [setLibrary]. */
    private var genreRows: List<Pair<String, Int>> = emptyList()

    /** Grouped tracks, keyed on the lowercase genre the grouping used. */
    private var tracksByGenre: Map<String, List<Track>> = emptyMap()

    /** Null at the root; the genre whose tracks are on screen once one is open. */
    private var currentGenre: String? = null

    /** Tapping a track plays it; the host wires this to the shared player. */
    var onTrackClick: ((Track, List<Track>) -> Unit)? = null

    /** Long-press on a track row — the add-to-playlist chooser everywhere else. */
    var onTrackLongClick: ((Track) -> Unit)? = null

    init {
        orientation = LinearLayout.VERTICAL
        LayoutInflater.from(context).inflate(R.layout.view_genres, this, true)

        crumbBar = findViewById(R.id.genre_crumbs)
        emptyView = findViewById(R.id.genre_empty)
        listView = findViewById<RecyclerView>(R.id.genre_list).also { Ui.fastItemAnimator(it) }

        listView.layoutManager = LinearLayoutManager(context)
        listView.adapter = genreAdapter
        showRoot()
    }

    // ---------------------------------------------------------------- public

    /**
     * Supply the current library's tracks. The panel groups them into genres on each
     * call and re-binds whatever is on screen, so a rescan is picked up on the next
     * visit without the panel holding a stale copy.
     */
    fun setLibrary(tracks: List<Track>) {
        allTracks = tracks
        // Group case-insensitively so "Rock"/"rock" land together, but keep the first
        // spelling seen as the label. Each genre's tracks keep the injected (current
        // sort) order.
        val byGenre = LinkedHashMap<String, MutableList<Track>>()
        for (t in tracks) {
            val genre = t.genre.trim()
            if (genre.isEmpty()) continue
            byGenre.getOrPut(genre.lowercase()) { mutableListOf() }.add(t)
        }
        // Sort genre names A–Z for the root list.
        tracksByGenre = byGenre
        genreRows = byGenre.keys.sorted().map { key ->
            byGenre.getValue(key).first().genre.trim() to byGenre.getValue(key).size
        }
        render()
    }

    /**
     * Step back one level — the host's back step's companion to the crumb. Returns false
     * at the root, so the host knows there was no level to give and takes its own next
     * step instead.
     */
    fun goUp(): Boolean {
        if (currentGenre == null) return false
        currentGenre = null
        render()
        listView.scrollToPosition(0)
        return true
    }

    /** MediaStore id of the track the shared player holds, or null. Pushed by the host. */
    fun setCurrentTrackId(id: Long?, playing: Boolean) {
        // Playing first: the id's rebind then already sees the final state.
        trackAdapter.isPlaying = playing
        trackAdapter.currentTrackId = id
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Paired with the window below: RecyclerView's own detach hooks never fire on
        // Activity destroy, so they cannot be the pairing here.
        trackAdapter.observeFavourites()
        Favourites.addListener(favouritesListener)
    }

    override fun onDetachedFromWindow() {
        // Paired add/remove with the window: a destroyed Activity leaks no listener.
        trackAdapter.stopObservingFavourites()
        Favourites.removeListener(favouritesListener)
        super.onDetachedFromWindow()
    }

    /** Re-bind the stars when [Favourites] changes while this panel is attached. */
    private val favouritesListener: (Long, Boolean) -> Unit = { _, _ ->
        if (currentGenre != null) trackAdapter.notifyDataSetChanged()
    }

    // ---------------------------------------------------------------- internals

    /** Re-bind the list and crumbs for whichever level is current. */
    private fun render() {
        val genre = currentGenre
        if (genre == null) showRoot() else showGenre(genre)
    }

    private fun showRoot() {
        currentGenre = null
        // One row per genre, in A–Z order; the label is the first spelling seen.
        listView.adapter = genreAdapter
        genreAdapter.submit(genreRows)
        crumbs(context.getString(R.string.panel_genres))
        updateEmpty(genreRows.isEmpty(), context.getString(R.string.panel_no_genres))
    }

    private fun showGenre(name: String) {
        currentGenre = name
        trackAdapter.submit(tracksByGenre[name.lowercase()].orEmpty())
        listView.adapter = trackAdapter
        crumbs(context.getString(R.string.panel_genres), name)
        updateEmpty(false, "")
    }

    /** Open one genre's tracks (root row tap). */
    private fun openGenre(name: String) {
        showGenre(name)
        listView.scrollToPosition(0)
    }

    /** Rebuild the crumb strip: a tappable "Genres" root, then the open genre. */
    private fun crumbs(vararg levels: String) {
        crumbBar.removeAllViews()
        for ((i, level) in levels.withIndex()) {
            val last = i == levels.lastIndex
            val tv = TextView(context).apply {
                text = level
                textSize = if (last) 14f else 13f
                setTextColor(
                    Theming.color(
                        context,
                        if (last) R.attr.chorusTextPrimary else R.attr.chorusTextSecondary
                    )
                )
                gravity = Gravity.CENTER_VERTICAL
                // Crumb-sized touch target (48dp tall) with press feedback, matching
                // ArtistPanel's crumbs.
                minimumHeight = Ui.dp(context, 48f).toInt()
                setPadding(0, 12, 0, 12)
                // The last level is where you already are; only earlier ones are tappable.
                if (!last) {
                    val press = TypedValue()
                    if (context.theme.resolveAttribute(
                            android.R.attr.selectableItemBackground, press, true
                        ) && press.resourceId != 0
                    ) {
                        setBackgroundResource(press.resourceId)
                    }
                    isClickable = true
                    isFocusable = true
                    contentDescription = context.getString(R.string.panel_go_to, level)
                    setOnClickListener { goUp() }
                }
            }
            crumbBar.addView(tv)
            if (!last) {
                val sep = TextView(context).apply {
                    text = "  ›  "
                    textSize = 13f
                    setTextColor(Theming.color(context, R.attr.chorusTextSecondary))
                    // Pure decoration: keep it out of the screen reader's walk.
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                crumbBar.addView(sep)
            }
        }
    }

    /** Show or hide the centred empty-state line. */
    private fun updateEmpty(empty: Boolean, message: String) {
        emptyView.visibility = if (empty) View.VISIBLE else View.GONE
        if (empty) emptyView.text = message
    }
}
