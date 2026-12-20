package io.github.sahilkoditkar.instadm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateCheckTest {

    private fun release(code: Long, url: String = "https://github.com/sahilkoditkar/instaDM/releases/download/build-42/InstaDM.apk") = """
        {"tag_name":"build-42","name":"InstaDM build 42",
         "html_url":"https://github.com/sahilkoditkar/instaDM/releases/tag/build-42",
         "body":"Back works like an app\n\nversionCode: $code",
         "assets":[{"name":"InstaDM.apk","browser_download_url":"$url"}]}
    """.trimIndent()

    @Test
    fun aNewerReleaseIsOffered() {
        val u = UpdateCheck.newer(release(30_000_000), installed = 29_962_846)!!
        assertEquals(30_000_000L, u.versionCode)
        assertEquals("InstaDM build 42", u.title)
        assertEquals("https://github.com/sahilkoditkar/instaDM/releases/download/build-42/InstaDM.apk", u.apkUrl)
    }

    @Test
    fun theSameOrOlderIsNot() {
        assertNull(UpdateCheck.newer(release(29_962_846), installed = 29_962_846))
        assertNull(UpdateCheck.newer(release(1), installed = 29_962_846))
    }

    @Test
    fun onlyGithubDownloadsAndOnlyWellFormedReleases() {
        assertNull(UpdateCheck.newer(release(30_000_000, "https://example.com/InstaDM.apk"), 1))
        assertNull(UpdateCheck.newer("""{"body":"no version here","assets":[]}""", 1))
        assertNull(UpdateCheck.newer("not json", 1))
    }
}
