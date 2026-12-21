package com.github.damontecres.wholphin.services

import org.jellyfin.sdk.model.api.MediaStream

/**
 * Avrana: like Bazarr's English (SRT) profile, prefer text subtitles over image ones (PGS/VobSub) and regular over
 * SDH/hearing-impaired.
 *
 * A forced track that isn't the default goes last first of all. Forced tracks are usually text and never SDH, so
 * otherwise one would beat the full subtitles of a foreign language film and only show a few lines.
 */
val avranaSubtitleOrder: Comparator<MediaStream> =
    compareByDescending<MediaStream> { it.isDefault || !it.isForced }
        .thenByDescending { it.isTextSubtitleStream }
        .thenByDescending { it.isHearingImpaired != true }
