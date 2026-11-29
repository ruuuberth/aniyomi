package eu.kanade.tachiyomi.extension.anime.model

/**
 * Keeps one available extension per package, choosing the newest version.
 *
 * A package can be returned by more than one store. Every consumer (update detection,
 * installed status and APK download) must use the same entry, so the selection happens once
 * at the repository boundary instead of relying on `find` or `associateBy` semantics.
 */
fun List<AnimeExtension.Available>.selectLatestAnimeExtensions(): List<AnimeExtension.Available> {
    val selected = linkedMapOf<String, AnimeExtension.Available>()

    for (extension in this) {
        val current = selected[extension.pkgName]
        if (current == null || extension.isNewerThan(current)) {
            selected[extension.pkgName] = extension
        }
    }

    return selected.values.toList()
}

private fun AnimeExtension.Available.isNewerThan(other: AnimeExtension.Available): Boolean {
    if (versionCode != other.versionCode) {
        return versionCode > other.versionCode
    }
    if (libVersion != other.libVersion) {
        return libVersion > other.libVersion
    }
    // If both stores serve the same version, prefer the canonical (non-legacy) store.
    return store.isLegacy && !other.store.isLegacy
}
