package com.kozo.gitstore.data.local.model

import kotlinx.serialization.Serializable

@Serializable
data class StoredApkAsset(
    val id: Long,
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val contentType: String? = null
)
