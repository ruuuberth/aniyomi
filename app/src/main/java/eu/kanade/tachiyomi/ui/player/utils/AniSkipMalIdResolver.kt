package eu.kanade.tachiyomi.ui.player.utils

import tachiyomi.domain.track.anime.model.AnimeTrack

class AniSkipMalIdResolver(
    private val myAnimeListId: Long,
    private val aniListId: Long,
    private val resolveAniList: (Long) -> Long,
) {
    fun resolve(tracks: List<AnimeTrack>): Long? {
        return tracks.firstNotNullOfOrNull { track ->
            when (track.trackerId) {
                myAnimeListId -> track.remoteId
                aniListId -> resolveAniList(track.remoteId).takeIf { it != 0L }
                else -> null
            }
        }
    }
}
