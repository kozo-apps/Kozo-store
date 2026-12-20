package com.kozo.gitstore.data.remote

import com.kozo.gitstore.data.local.db.HttpCacheEntity
import com.kozo.gitstore.data.local.db.StoreDao

data class CachedHttpResponse(
    val url: String,
    val etag: String?,
    val bodyJson: String,
    val nextPageUrl: String?,
    val updatedAtMs: Long
)

interface HttpCacheStore {
    suspend fun get(url: String): CachedHttpResponse?
    suspend fun put(entry: CachedHttpResponse)
}

class RoomHttpCacheStore(
    private val dao: StoreDao
) : HttpCacheStore {
    override suspend fun get(url: String): CachedHttpResponse? {
        val entity = dao.getHttpCache(url) ?: return null
        return CachedHttpResponse(
            url = entity.url,
            etag = entity.etag,
            bodyJson = entity.bodyJson,
            nextPageUrl = entity.nextPageUrl,
            updatedAtMs = entity.updatedAtMs
        )
    }

    override suspend fun put(entry: CachedHttpResponse) {
        dao.putHttpCache(
            HttpCacheEntity(
                url = entry.url,
                etag = entry.etag,
                bodyJson = entry.bodyJson,
                nextPageUrl = entry.nextPageUrl,
                updatedAtMs = entry.updatedAtMs
            )
        )
    }
}
