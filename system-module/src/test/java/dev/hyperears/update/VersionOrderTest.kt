package dev.hyperears.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionOrderTest {
    @Test
    fun comparesReleaseVersionsNumerically() {
        assertTrue(VersionOrder.compare("2.10.0", "2.9.9") > 0)
        assertEquals(0, VersionOrder.compare("v2.2.1", "2.2.1+build.7"))
        assertTrue(VersionOrder.compare("2.2.1", "2.2.1-rc.1") > 0)
        assertTrue(VersionOrder.compare("2.2.1-rc.2", "2.2.1-rc.1") > 0)
    }

    @Test
    fun rejectsNonNumericReleaseTags() {
        assertFalse(VersionOrder.isValid("latest"))
        assertFalse(VersionOrder.isValid("2.x.1"))
        assertTrue(VersionOrder.isValid("v2.2.1"))
    }

    @Test
    fun personalRevisionsAreNumericAndNeverOverrideTheBaseVersion() {
        assertTrue(PersonalVersion.compare("4.1.0+pro5.13", "4.1.0+pro5.12") > 0)
        assertTrue(PersonalVersion.compare("4.1.0+pro5.9", "4.1.0+pro5.10") < 0)
        assertEquals(0, PersonalVersion.compare("4.1.0+pro5.13", "4.1.0+pro5.13"))
        assertTrue(PersonalVersion.compare("4.2.0+pro5.1", "4.1.0+pro5.99") > 0)
        assertEquals(0, VersionOrder.compare("4.1.0+pro5.13", "4.1.0+pro5.12"))
    }

    @Test
    fun renameKeepsOneNumericSequenceWithinEachBaseVersion() {
        assertTrue(PersonalVersion.compare("4.1.0+personal.16", "4.1.0+pro5.15") > 0)
        assertTrue(PersonalVersion.compare("4.1.0+pro5.15", "4.1.0+personal.16") < 0)
        assertEquals(0, PersonalVersion.compare("4.1.0+pro5.15", "4.1.0+personal.15"))
        assertTrue(PersonalVersion.compare("4.1.0+personal.100", "4.1.0+personal.99") > 0)
        assertTrue(PersonalVersion.compare("4.2.0+personal.1", "4.1.0+pro5.99") > 0)
        assertTrue(PersonalVersion.compare("4.1.0+personal.99", "4.2.0+pro5.1") < 0)
    }

    @Test
    fun acceptsGithubRedirectsWithEitherSpellingOfThePlusSign() {
        val releases = "https://github.com/mikumifa/HyperEars/releases"
        assertEquals("$releases/latest", GitHubReleaseUrl.LATEST)
        for (tag in listOf("v4.1.0+pro5.13", "v4.1.0%2Bpro5.13")) {
            val url = "$releases/tag/$tag"
            assertEquals(ReleaseInfo("4.1.0+pro5.13", url), GitHubReleaseUrl.parse(url))
        }
    }

    @Test
    fun rejectsForeignReleasesAndMalformedTags() {
        val prefix = "https://github.com/mikumifa/HyperEars/releases/tag/"
        val valid = prefix + "v4.1.0+pro5.13"
        for (invalid in listOf(
            valid.replace("mikumifa", "silverpoetry"), valid.replace("https", "http"),
            valid.replace("github.com", "example.com"), valid.replace("github.com", "user@github.com"),
            valid.replace("github.com", "github.com:1234"), "$valid?other", "$valid#tag", "$valid%2Fother",
        )) assertEquals(invalid, null, GitHubReleaseUrl.parse(invalid))
        for (tag in listOf(
            "v5.0.0", "v4.1.0+sony.8", "v4.1.0+pro5.", "v4.1.0+pro5.1-rc",
            "v4.1.0+personal.", "v4.1.0+personal.16-rc", "v4.1.0+personal.16/other",
            "v4.1.0+personal.999999999999999999999", "v4.1.0+personal.16+pro5.17",
            "v4.1.0+pro5.999999999999999999999", "v4.1.0+pro5.1/extra", "latest",
        )) assertEquals(tag, null, GitHubReleaseUrl.parse(prefix + tag))
    }
}
