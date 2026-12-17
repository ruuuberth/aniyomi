package eu.kanade.tachiyomi.ui.player.utils

import tachiyomi.domain.track.anime.model.AnimeTrack

private const val MY_ANIME_LIST_ID = 1L
private const val ANILIST_ID = 2L

class AniSkipMalIdResolver(
    private val resolveAniList: (Long) -> Long,
) {
    fun resolve(tracks: List<AnimeTrack>): Long? {
        return tracks.firstNotNullOfOrNull { track ->
            when (track.trackerId) {
                MY_ANIME_LIST_ID -> track.remoteId
                ANILIST_ID -> resolveAniList(track.remoteId).takeIf { it != 0L }
                else -> null
            }
        }
    }
}
