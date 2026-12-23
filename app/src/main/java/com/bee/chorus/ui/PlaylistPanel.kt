package com.bee.chorus.ui

import android.content.Context
import android.os.SystemClock
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bee.chorus.R
import com.bee.chorus.data.Favourites
import com.bee.chorus.data.PlaylistStore
import com.bee.chorus.data.Track
import com.bee.chorus.playback.PlayerHolder

/**
 * Playlist detail: header, Play all / Shuffle all, and the playlist's tracks.
 *
 * The panel is a pure renderer over injected state — it does not scan the library and does not
 * own the database. The host injects both:
 *  - [setStore] with a [PlaylistStore] (the host keeps ownership; the panel never closes it),
 *  - [setLibrary] with the current library so playlist track ids can be resolved to [Track]s.
 * Then [open] selects a playlist. Either injection order works: setting either one while a
 * playlist is already open refreshes the contents.
 *
 * A long press on a row removes that track from the playlist (the short press still plays), so
 * no per-row button is needed.
 */
class PlaylistPanel @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null
) : LinearLayout(ctx, attrs) {

    private val nameView: TextView
    private val countView: TextView
    private val playAllButton: Button
    private val shuffleAllButton: Button
    private val exportButton: Button
    private val listView: RecyclerView

    private val adapter = TrackAdapter()

    private var store: PlaylistStore? = null
    private var library: Map<Long, Track> = emptyMap()

    private var playlistId: Long = NO_PLAYLIST

    /** Album mode's rows, supplied by the host — no DB row backs them, so they cannot
     *  be re-read from the store; [refresh] re-submits this list as-is. */
    private var albumTracks: List<Track> = emptyList()

    /**
     * Album mode's long-press: the panel has nothing to reorder or delete there (the
     * album lives in MediaStore, not our DB), so the host decides what the gesture means —
     * MainActivity points it at the same add-to-playlist chooser every other screen uses.
     */
    var onAlbumRowLongPress: ((Track) -> Unit)? = null
    private var playlistName: String = ""
    private var tracks: List<Track> = emptyList()

    /** DB position per row of [tracks] — a playlist's ordering is positional, not by id. */
    private var positions: List<Int> = emptyList()

    /**
     * A long press removes a row; the click that follows must not also start playback, so row
     * clicks are ignored for a moment after a removal.
     */
    private var ignoreClicksUntil = 0L

    /**
     * Host hook for the Export button (the panel shows it for Favourites and any saved
     * playlist — a view we don't own, like the album mode, has nothing to export). The
     * SAF picker belongs to the Activity, not to a view, so the panel hands over the
     * playlist's id and name.
     */
    var onExport: ((Long, String) -> Unit)? = null

    init {
        orientation = LinearLayout.VERTICAL
        LayoutInflater.from(context).inflate(R.layout.view_playlist, this, true)

        nameView = findViewById(R.id.playlist_name)
        countView = findViewById(R.id.playlist_count)
        playAllButton = findViewById(R.id.playlist_play_all)
        shuffleAllButton = findViewById(R.id.playlist_shuffle_all)
        exportButton = findViewById(R.id.playlist_export)
        listView = findViewById<RecyclerView>(R.id.playlist_list).also { Ui.fastItemAnimator(it) }

        listView.layoutManager = LinearLayoutManager(context)
        listView.adapter = adapter

        adapter.onClick = { index, list ->
            if (SystemClock.elapsedRealtime() >= ignoreClicksUntil && index in list.indices) {
                PlayerHolder.play(list, index)
            }
        }

        // Rows are recycled and TrackAdapter owns the click listener, so the long-press
        // listener is attached as each row is attached rather than baked into the adapter.
        listView.addOnChildAttachStateChangeListener(object :
            RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(child: View) {
                child.setOnLongClickListener {
                    val position = listView.getChildViewHolder(child).bindingAdapterPosition
                    if (position != RecyclerView.NO_POSITION) {
                        showRowOptions(position)
                        true
                    } else {
                        false
                    }
                }
            }

            override fun onChildViewDetachedFromWindow(child: View) {
                child.setOnLongClickListener(null)
            }
        })

        playAllButton.setOnClickListener {
            if (tracks.isNotEmpty()) PlayerHolder.play(tracks, 0)
        }

        shuffleAllButton.setOnClickListener {
            if (tracks.isNotEmpty()) {
                // Enable shuffle before the queue is replaced so it applies from the first track.
                PlayerHolder.whenReady { it.shuffleModeEnabled = true }
                PlayerHolder.play(tracks, 0)
            }
        }

        exportButton.setOnClickListener { onExport?.invoke(playlistId, playlistName) }

        refresh()
    }

    // ---------------------------------------------------------------- public

    /**
     * Supply the playlist database. The host keeps ownership of the store (and must close it);
     * the panel only reads and writes through it. Call once, before [open].
     */
    fun setStore(store: PlaylistStore) {
        this.store = store
        refresh()
    }

    /**
     * Supply the current library so playlist track ids can be turned into [Track]s. Tracks that
     * are no longer on the device are skipped rather than shown as blanks.
     */
    fun setLibrary(all: List<Track>) {
        val map = LinkedHashMap<Long, Track>(all.size)
        for (t in all) map[t.id] = t
        library = map
        refresh()
    }

    /** Show the playlist [playlistId] called [name], resolving and listing its tracks. */
    fun open(playlistId: Long, name: String) {
        this.playlistId = playlistId
        this.playlistName = name
        refresh()
    }

    /**
     * Show the Favourites pseudo-playlist: the shared [Favourites] set resolved against
     * the library, kept live while the panel is on screen (a star toggled anywhere —
     * including from the full-screen player — refreshes this list).
     */
    fun openFavourites() {
        playlistId = FAVOURITES
        playlistName = FAVOURITES_NAME
        refresh()
    }

    /**
     * Show an *album*'s tracks in this panel: a virtual mode after Favourites —
     * a view over a list the host already resolved (album detail, from the Albums tab's
     * long-press). Play/Shuffle/tap all work because they only ever read [tracks]; there
     * is no playlist row, so moving/removing is offered nowhere and Export stays hidden.
     */
    fun openAlbum(name: String, tracks: List<Track>) {
        playlistId = ALBUM
        playlistName = name
        albumTracks = tracks
        refresh()
    }

    /**
     * Show the library's most-played tracks: everything with at least one play in
     * play_stats, plays descending, ties A–Z. A view over the stats, never a playlist
     * row — nothing here can be reordered, removed or exported.
     */
    fun openMostPlayed() {
        playlistId = MOST_PLAYED
        playlistName = MOST_PLAYED_NAME
        refresh()
    }

    /** Show the library newest-first (MediaStore dateAdded, ties A–Z). */
    fun openRecentlyAdded() {
        playlistId = RECENTLY_ADDED
        playlistName = RECENTLY_ADDED_NAME
        refresh()
    }

    /** Clear the panel back to its empty state (no playlist selected). */
    fun close() {
        playlistId = NO_PLAYLIST
        playlistName = ""
        refresh()
    }

    /** Re-read the playlist from the store and re-bind. Call after changing it elsewhere. */
    fun refresh() {
        if (playlistId == NO_PLAYLIST) {
            tracks = emptyList()
            nameView.text = context.getString(R.string.panel_no_playlist_selected)
            countView.text = context.resources.getQuantityString(R.plurals.panel_track_count, 0, 0)
            adapter.submit(emptyList())
            updateButtons()
            return
        }

        nameView.text = playlistName.ifBlank { context.getString(R.string.panel_untitled_playlist) }

        val s = store
        tracks = when {
            // Favourites read through the shared facade (its in-memory set is always
            // ahead of the async database write a star tap just queued).
            playlistId == FAVOURITES -> Favourites.ids().mapNotNull { library[it] }
            // Album rows were handed in whole; resolving against the library again could
            // only drop rows (album id vs track id), so submit them untouched.
            playlistId == ALBUM -> albumTracks
            playlistId == MOST_PLAYED -> {
                val stats = s?.playStats() ?: emptyMap()
                library.values
                    .filter { (stats[it.id]?.plays ?: 0) > 0 }
                    .sortedWith(
                        compareByDescending<Track> { stats[it.id]?.plays ?: 0 }
                            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
                    )
            }
            playlistId == RECENTLY_ADDED -> library.values.sortedWith(
                compareByDescending<Track> { it.dateAdded }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
            )
            s == null -> emptyList()
            else -> s.trackIdsIn(playlistId).mapNotNull { library[it] }
        }
        // Positions ride along for the reorder path; every virtual mode is either a set
        // or a view we don't own, so none has any.
        positions = if (playlistId < 0 || s == null) {
            List(tracks.size) { -1 }
        } else {
            s.trackRowsIn(playlistId).mapNotNull { (id, pos) ->
                if (library.containsKey(id)) pos else null
            }
        }

        countView.text = context.resources.getQuantityString(
            R.plurals.panel_track_count, tracks.size, tracks.size
        )
        adapter.submit(tracks)
        updateButtons()
    }

    /** Tracks currently listed, in playlist order. */
    fun tracks(): List<Track> = tracks

    /** Id of the playlist on screen, or [NO_PLAYLIST] when closed. */
    fun currentPlaylistId(): Long = playlistId

    /**
     * MediaStore id of the track the shared player holds, or null. Pushed down by the host
     * (the same value the track list gets) so playlist rows carry the now-playing cue too.
     */
    fun setCurrentTrackId(id: Long?, playing: Boolean) {
        // Playing first: the id's rebind then already sees the final state.
        adapter.isPlaying = playing
        adapter.currentTrackId = id
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Paired with the window below: RecyclerView's own detach hooks never fire on
        // Activity destroy, so they cannot be the pairing here.
        adapter.observeFavourites()
        Favourites.addListener(favouritesListener)
    }

    override fun onDetachedFromWindow() {
        // Paired add/remove with the window: a destroyed Activity leaks no listener.
        adapter.stopObservingFavourites()
        Favourites.removeListener(favouritesListener)
        super.onDetachedFromWindow()
    }

    // ---------------------------------------------------------------- internals

    /**
     * Favourites can change while this panel is on screen (a star tapped in the track
     * list or the full-screen player), so the pseudo-playlist keeps itself in step.
     */
    private val favouritesListener: (Long, Boolean) -> Unit = { _, _ ->
        if (playlistId == FAVOURITES) refresh()
    }

    /**
     * Long-press options for one row: reorder or remove — the same vocabulary the queue
     * rows get. Favourites keeps its old direct un-star instead: it is a set with no
     * order of its own, so there is nothing to move.
     */
    private fun showRowOptions(position: Int) {
        val track = tracks.getOrNull(position) ?: return
        if (playlistId == FAVOURITES) {
            removeAt(position)
            return
        }
        if (playlistId == ALBUM || playlistId == MOST_PLAYED || playlistId == RECENTLY_ADDED) {
            // Nothing here is reorderable or removable — the list is MediaStore's or the
            // stats', not ours. Hand the row to the host (add to playlist), same as
            // every list screen.
            onAlbumRowLongPress?.invoke(track)
            return
        }
        Dialogs.sheet(context)
            .setTitle(track.title)
            .setItems(
                arrayOf(
                    context.getString(R.string.action_move_up),
                    context.getString(R.string.action_move_down),
                    context.getString(R.string.panel_remove_from_playlist)
                )
            ) { _, which ->
                when (which) {
                    0 -> moveAt(position, -1)
                    1 -> moveAt(position, 1)
                    else -> removeAt(position)
                }
            }
            .setNegativeButton(context.getString(R.string.action_cancel), null)
            .sheetShow()
    }

    /**
     * Swap the row at [position] with its neighbour in the direction of [delta] — by DB
     * position, so a track that appears twice moves exactly the copy that was pressed.
     * At the top/bottom edge the target row does not exist and the swap is a no-op, which
     * is why the menu offers both directions unconditionally, as the queue's does.
     */
    private fun moveAt(position: Int, delta: Int) {
        val s = store ?: return
        val target = position + delta
        if (playlistId < 0 || target !in tracks.indices) return
        s.swapPositions(playlistId, positions[position], positions[target])
        refresh()
    }

    private fun removeAt(position: Int) {
        val track = tracks.getOrNull(position) ?: return
        if (playlistId == FAVOURITES) {
            // Long-press inside Favourites un-stars (there is no "playlist" to remove
            // from). The Favourites listener refreshes the list after the change.
            ignoreClicksUntil = SystemClock.elapsedRealtime() + CLICK_SUPPRESS_MS
            Favourites.set(track.id, false)
            return
        }
        val s = store ?: return
        s.removeTrack(playlistId, track.id)
        // Swallow the click that ends the long-press gesture.
        ignoreClicksUntil = SystemClock.elapsedRealtime() + CLICK_SUPPRESS_MS
        refresh()
    }

    private fun updateButtons() {
        val enabled = tracks.isNotEmpty()
        playAllButton.isEnabled = enabled
        shuffleAllButton.isEnabled = enabled
        playAllButton.alpha = if (enabled) 1f else DISABLED_ALPHA
        shuffleAllButton.alpha = if (enabled) 1f else DISABLED_ALPHA
        // Export belongs to Favourites and saved playlists: album/smart-list modes are
        // views over data we don't own, and there is nothing to export in an empty list.
        val exportVisible = (playlistId == FAVOURITES || playlistId > 0) && enabled
        exportButton.visibility = if (exportVisible) View.VISIBLE else View.GONE
        exportButton.isEnabled = exportVisible
    }

    companion object {
        /** Sentinel id used while no playlist is selected. */
        const val NO_PLAYLIST = -1L

        /**
         * Synthetic id for album mode. Real ids come from AUTOINCREMENT (positive) and
         * the other virtual modes take -2, -4 and -5, so -3 cannot collide.
         */
        const val ALBUM = -3L

        /**
         * Synthetic id for the Favourites pseudo-playlist. Real playlist ids come from
         * AUTOINCREMENT and are always positive, so a negative id can never collide.
         */
        const val FAVOURITES = -2L

        /** Synthetic ids for the two smart lists (views over play_stats / dateAdded). */
        const val MOST_PLAYED = -4L
        const val RECENTLY_ADDED = -5L

        private const val FAVOURITES_NAME = "Favourites"
        private const val MOST_PLAYED_NAME = "Most played"
        private const val RECENTLY_ADDED_NAME = "Recently added"
        private const val CLICK_SUPPRESS_MS = 700L
        private const val DISABLED_ALPHA = 0.4f
    }
}