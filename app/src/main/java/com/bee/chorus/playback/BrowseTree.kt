package com.bee.chorus.playback

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.bee.chorus.R
import com.bee.chorus.data.LibraryReader
import com.bee.chorus.data.PlaylistStore
import com.bee.chorus.data.Track
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * The browse tree behind [PlaybackService]'s MediaLibrarySession — what Android Auto
 * (and any MediaLibrarySession client) sees when it browses Chorus.
 *
 * Media ids:
 *   `root` | `albums` | `artists` | `playlists`  — group nodes (browsable)
 *   `album/<albumId>`                            — one album (browsable)
 *   `artist/<url-encoded name>`                  — one artist (browsable)
 *   `playlist/<playlistId>`                      — one playlist (browsable)
 *   `<trackId>`                                  — a playable track: the numeric MediaStore
 *   id, exactly what [Track.asMediaItem] uses, so a queue started from the car persists
 *   and crossfades like any queue started in the app.
 *
 * A playable leaf carries one extra so a car tap becomes a whole queue rather than a
 * one-track queue with a dead Next button:
 *   - [EXTRA_CONTAINER]: the browsable parent's media id (browse leaves), or
 *   - [EXTRA_SIBLINGS]: the ids of the whole result list (search hits).
 * [queueFor] turns either into (tracks, startIndex). Every method here touches
 * MediaStore or SQLite, so the service calls them on its browse IO thread, never the
 * main looper.
 */
class BrowseTree(private val context: Context, private val store: PlaylistStore) {

    fun rootNode(): MediaItem =
        node("root", context.getString(R.string.app_name), null, MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, null)

    fun children(parentId: String): List<MediaItem> {
        val reader = LibraryReader(context)
        val ts = reader.loadTracks()
        return when {
            parentId == "albums" -> reader.loadAlbums(ts).map {
                node("album/${it.id}", it.title, it.artist, MediaMetadata.MEDIA_TYPE_ALBUM, it.artUri)
            }
            parentId == "artists" -> ts.map { it.artist }.distinct()
                .sortedBy { it.lowercase() }
                .map { name ->
                    node("artist/${URLEncoder.encode(name, "UTF-8")}", name, null,
                        MediaMetadata.MEDIA_TYPE_ARTIST, null)
                }
            parentId == "playlists" -> store.listPlaylists().map { (id, name) ->
                node("playlist/$id", name, null, MediaMetadata.MEDIA_TYPE_PLAYLIST, null)
            }
            parentId.startsWith("album/") ->
                tracksInAlbum(parentId).map { leaf(it, containerExtras(parentId)) }
            parentId.startsWith("artist/") ->
                tracksInArtist(parentId).map { leaf(it, containerExtras(parentId)) }
            parentId.startsWith("playlist/") ->
                resolveIds(playlistIds(parentId)).map { leaf(it, containerExtras(parentId)) }
            else -> emptyList()
        }
    }

    /** The item for [mediaId], or null when the id is not in this tree. */
    fun itemFor(mediaId: String): MediaItem? {
        val reader = LibraryReader(context)
        return when {
            mediaId.toLongOrNull() != null ->
                resolveIds(listOf(mediaId.toLong())).firstOrNull()?.let { leaf(it, null) }
            mediaId.startsWith("album/") ->
                reader.loadAlbums(reader.loadTracks())
                    .find { "album/${it.id}" == mediaId }
                    ?.let { node(mediaId, it.title, it.artist, MediaMetadata.MEDIA_TYPE_ALBUM, it.artUri) }
            mediaId.startsWith("artist/") ->
                node(mediaId, artistName(mediaId), null, MediaMetadata.MEDIA_TYPE_ARTIST, null)
            mediaId.startsWith("playlist/") ->
                store.listPlaylists()
                    .find { "playlist/${it.first}" == mediaId }
                    ?.let { node(mediaId, it.second, null, MediaMetadata.MEDIA_TYPE_PLAYLIST, null) }
            mediaId in GROUP_IDS -> rootNodeGroups().find { it.mediaId == mediaId }
            else -> null
        }
    }

    fun search(query: String): List<MediaItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val hits = LibraryReader(context).loadTracks().filter {
            it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true)
        }.take(SEARCH_LIMIT)
        // Each hit queues the whole hit list: a car tap on one result keeps playing
        // through the rest of what was found.
        val extras = Bundle().apply { putLongArray(EXTRA_SIBLINGS, hits.map { it.id }.toLongArray()) }
        return hits.map { leaf(it, extras) }
    }

    /**
     * True when [item] is this tree's to resolve — a browse leaf with a container
     * extra, a search hit with siblings, or a browsable node id. Pure and cheap: the
     * service tests it synchronously on the main looper to decide between the queue
     * expansion below and the session default.
     */
    fun isOurs(item: MediaItem): Boolean {
        val extras = item.mediaMetadata.extras
        return extras?.containsKey(EXTRA_CONTAINER) == true ||
            extras?.containsKey(EXTRA_SIBLINGS) == true ||
            item.mediaId.startsWith("album/") ||
            item.mediaId.startsWith("artist/") ||
            item.mediaId.startsWith("playlist/")
    }

    /**
     * The queue a tap on [item] should start, with the tapped track's index — or null
     * when there is nothing to expand and the item should play as-is.
     */
    fun queueFor(item: MediaItem): Pair<List<Track>, Int>? {
        val id = item.mediaId
        val extras = item.mediaMetadata.extras
        val container = extras?.getString(EXTRA_CONTAINER)
        val siblings = extras?.getLongArray(EXTRA_SIBLINGS)
        return when {
            container != null -> containerQueue(container, id)
            siblings != null -> siblingQueue(siblings, id)
            id.startsWith("album/") -> containerQueue(id, null)
            id.startsWith("artist/") -> containerQueue(id, null)
            id.startsWith("playlist/") -> containerQueue(id, null)
            else -> null
        }
    }

    private fun containerQueue(containerId: String, tappedId: String?): Pair<List<Track>, Int>? {
        val ts = when {
            containerId.startsWith("album/") -> tracksInAlbum(containerId)
            containerId.startsWith("artist/") -> tracksInArtist(containerId)
            containerId.startsWith("playlist/") -> resolveIds(playlistIds(containerId))
            else -> return null
        }
        if (ts.isEmpty()) return null
        val idx = tappedId?.let { tapped -> ts.indexOfFirst { it.id.toString() == tapped } } ?: -1
        return ts to idx.coerceAtLeast(0)
    }

    private fun siblingQueue(siblings: LongArray, tappedId: String): Pair<List<Track>, Int>? {
        val ts = resolveIds(siblings.toList())
        val idx = siblings.indexOfFirst { it.toString() == tappedId }
        if (idx < 0 || ts.isEmpty()) return null
        return ts to idx
    }

    private fun tracksInAlbum(parentId: String): List<Track> {
        val albumId = parentId.removePrefix("album/").toLongOrNull() ?: return emptyList()
        return LibraryReader(context).loadTracks()
            .filter { it.albumId == albumId }
            .sortedWith(compareBy({ it.trackNo }, { it.title.lowercase() }))
    }

    private fun tracksInArtist(parentId: String): List<Track> {
        val name = artistName(parentId)
        return LibraryReader(context).loadTracks()
            .filter { it.artist == name }
            .sortedWith(compareBy({ it.album.lowercase() }, { it.trackNo }, { it.title.lowercase() }))
    }

    private fun playlistIds(parentId: String): List<Long> =
        parentId.removePrefix("playlist/").toLongOrNull()?.let { store.trackIdsIn(it) } ?: emptyList()

    private fun artistName(parentId: String): String =
        URLDecoder.decode(parentId.removePrefix("artist/"), "UTF-8")

    /** Resolve MediaStore ids to tracks, keeping the given order and dropping the gone. */
    private fun resolveIds(ids: List<Long>): List<Track> {
        if (ids.isEmpty()) return emptyList()
        val wanted = ids.toHashSet()
        val found = HashMap<Long, Track>(ids.size)
        for (t in LibraryReader(context).loadTracks()) if (t.id in wanted) found[t.id] = t
        return ids.mapNotNull { found[it] }
    }

    private fun rootNodeGroups(): List<MediaItem> = listOf(
        node("albums", context.getString(R.string.browse_albums), null,
            MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS, null),
        node("artists", context.getString(R.string.browse_artists), null,
            MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS, null),
        node("playlists", context.getString(R.string.browse_playlists), null,
            MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS, null),
    )

    private fun node(
        id: String, title: String, subtitle: String?, type: Int, art: Uri?,
    ): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setMediaType(type)
                .setArtworkUri(art)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .build()
        )
        .build()

    private fun leaf(track: Track, extras: Bundle?): MediaItem = MediaItem.Builder()
        .setMediaId(track.id.toString())
        .setUri(track.uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.artist)
                .setAlbumTitle(track.album)
                .setArtworkUri(track.albumArtUri)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .apply { extras?.let { setExtras(it) } }
                .build()
        )
        .build()

    private fun containerExtras(containerId: String): Bundle =
        Bundle().apply { putString(EXTRA_CONTAINER, containerId) }

    companion object {
        /** Queue-expansion hints carried on playable leaves — see the class doc. */
        const val EXTRA_CONTAINER = "com.bee.chorus.CONTAINER"
        const val EXTRA_SIBLINGS = "com.bee.chorus.SIBLINGS"

        private const val SEARCH_LIMIT = 25
        private val GROUP_IDS = hashSetOf("root", "albums", "artists", "playlists")
    }
}
