package mihon.domain.extension.anime.model

/**
 * The extension store this fork ships with. The entry point is the published `repo.json`, whose
 * `index_v2` redirects to the canonical `index.pb`; `AnimeExtensionStoreService.fetch` stores the
 * row under that canonical URL, so an existing install can hold the very same store under any of
 * the equivalent URLs below.
 */
object DefaultAnimeExtensionStore {
    const val BASE_URL: String = "https://raw.githubusercontent.com/ruuuberth/anime-repo/repo"

    /** The built-in store entry point; fetching it publishes the real signing fingerprint. */
    const val REPO_JSON_URL: String = "$BASE_URL/repo.json"

    private val INDEX_SUFFIXES = listOf("/repo.json", "/index.min.json", "/index.json", "/index.pb")

    /**
     * Whether [indexUrl] points at the built-in store under any of its equivalent URLs. Local
     * repositories built by users never match this check.
     */
    fun isDefaultStore(indexUrl: String): Boolean {
        val normalized = indexUrl.trimEnd('/')
        val base = INDEX_SUFFIXES.fold(normalized) { url, suffix ->
            if (url.endsWith(suffix)) url.removeSuffix(suffix) else url
        }
        return base == BASE_URL
    }
}
