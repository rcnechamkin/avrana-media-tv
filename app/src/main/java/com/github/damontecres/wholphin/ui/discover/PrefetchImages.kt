package com.github.damontecres.wholphin.ui.discover

import android.content.Context
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest

/** Avrana: download images that are likely to be shown soon, so they're there when they are */
fun Context.prefetchImages(urls: List<String?>) {
    urls.filterNotNull().forEach { url ->
        imageLoader.enqueue(
            ImageRequest
                .Builder(this)
                .data(url)
                // Only to disk: decode tiny and keep nothing in memory
                .size(16)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .build(),
        )
    }
}
