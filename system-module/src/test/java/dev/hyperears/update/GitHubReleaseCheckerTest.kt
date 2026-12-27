package dev.hyperears.update

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLStreamHandler
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubReleaseCheckerTest {
    private fun checker(location: String): GitHubReleaseChecker {
        val endpoint = URL(null, GitHubReleaseUrl.LATEST, object : URLStreamHandler() {
            override fun openConnection(u: URL) = object : HttpURLConnection(u) {
                override fun connect() = Unit
                override fun disconnect() = Unit
                override fun usingProxy() = false
                override fun getResponseCode() = HTTP_MOVED_TEMP
                override fun getHeaderField(name: String?): String? =
                    location.takeIf { name == "Location" && !instanceFollowRedirects }
            }
        })
        return GitHubReleaseChecker(endpoint)
    }

    @Test
    fun onlyANewerPersonalReleaseOffersAnUpdate() = runBlocking {
        val path = "/mikumifa/HyperEars/releases/tag/v4.1.0%2Bpro5.13"
        val checker = checker(path)
        assertEquals(
            UpdateCheckResult.Available(ReleaseInfo("4.1.0+pro5.13", "https://github.com$path")),
            checker.check("4.1.0+pro5.12"),
        )
        assertEquals(UpdateCheckResult.UpToDate, checker.check("4.1.0+pro5.13"))
        assertEquals(UpdateCheckResult.UpToDate, checker.check("4.1.0+pro5.14"))
    }

    @Test
    fun upstreamAndUnexpectedTagsNeverOfferAnInstall() = runBlocking {
        for (path in listOf(
            "https://github.com/silverpoetry/HyperEars/releases/tag/v5.0.0+pro5.1",
            "/mikumifa/HyperEars/releases/tag/v5.0.0",
        )) {
            assertTrue(checker(path).check("4.1.0+pro5.13") is UpdateCheckResult.Failed)
        }
    }
}
