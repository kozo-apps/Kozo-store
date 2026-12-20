package com.kozo.gitstore.data.remote

/**
 * Parses GitHub RFC 5988 Link headers such as:
 * `<https://api.github.com/user/123/repos?per_page=100&page=2>; rel="next", <...>; rel="last"`
 */
object LinkHeaderParser {
    private val LINK_REGEX = Regex("""<([^>]+)>\s*;\s*rel="([^"]+)"""")

    fun parseNextUrl(linkHeader: String?): String? {
        if (linkHeader.isNullOrBlank()) return null
        return LINK_REGEX.findAll(linkHeader)
            .firstOrNull { it.groupValues[2].equals("next", ignoreCase = true) }
            ?.groupValues
            ?.get(1)
    }
}
