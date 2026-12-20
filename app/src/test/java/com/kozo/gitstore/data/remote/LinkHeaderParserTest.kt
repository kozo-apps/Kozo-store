package com.kozo.gitstore.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkHeaderParserTest {

    @Test
    fun `parseNextUrl extracts next page url from GitHub Link header`() {
        val header =
            """<https://api.github.com/user/123/repos?per_page=100&page=2>; rel="next", <https://api.github.com/user/123/repos?per_page=100&page=4>; rel="last""""
        assertEquals(
            "https://api.github.com/user/123/repos?per_page=100&page=2",
            LinkHeaderParser.parseNextUrl(header)
        )
    }

    @Test
    fun `parseNextUrl returns null when on last page or header missing`() {
        val lastPageHeader =
            """<https://api.github.com/user/123/repos?per_page=100&page=1>; rel="prev", <https://api.github.com/user/123/repos?per_page=100&page=1>; rel="first""""
        assertNull(LinkHeaderParser.parseNextUrl(lastPageHeader))
        assertNull(LinkHeaderParser.parseNextUrl(null))
        assertNull(LinkHeaderParser.parseNextUrl(""))
    }
}
