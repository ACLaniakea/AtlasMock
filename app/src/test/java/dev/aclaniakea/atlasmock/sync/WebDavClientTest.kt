package dev.aclaniakea.atlasmock.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavClientTest {
    @Test
    fun enforcesHttpsByDefaultAndBuildsDirectoryChain() {
        val ok = WebDavClient.validateAndBuildFileUrl(
            serverUrl = "https://dav.jianguoyun.com/dav/",
            remoteDir = "/AtlasMock/backups/",
            allowLanHttp = false,
        )
        assertTrue(ok.isSuccess)
        val (dirs, fileUrl) = ok.getOrThrow()
        assertEquals(2, dirs.size)
        assertEquals("https://dav.jianguoyun.com/dav/AtlasMock/", dirs[0].toString())
        assertEquals("https://dav.jianguoyun.com/dav/AtlasMock/backups/", dirs[1].toString())
        assertEquals("https://dav.jianguoyun.com/dav/AtlasMock/backups/atlasmock-sync.json", fileUrl.toString())

        val deniedHttp = WebDavClient.validateAndBuildFileUrl(
            serverUrl = "http://192.168.1.10:5244/dav/",
            remoteDir = "/AtlasMock/",
            allowLanHttp = false,
        )
        assertTrue(deniedHttp.isFailure)
    }

    @Test
    fun allowsHttpStrictlyForLanHostsWhenEnabled() {
        assertTrue(WebDavClient.validateAndBuildFileUrl("http://192.168.1.10:5244/dav", "/AtlasMock", allowLanHttp = true).isSuccess)
        assertTrue(WebDavClient.validateAndBuildFileUrl("http://10.0.0.5/dav", "/AtlasMock", allowLanHttp = true).isSuccess)
        assertTrue(WebDavClient.validateAndBuildFileUrl("http://172.16.5.4/dav", "/AtlasMock", allowLanHttp = true).isSuccess)
        assertTrue(WebDavClient.validateAndBuildFileUrl("http://nas.local/dav", "/AtlasMock", allowLanHttp = true).isSuccess)
        assertTrue(WebDavClient.validateAndBuildFileUrl("http://localhost:8080/dav", "/AtlasMock", allowLanHttp = true).isSuccess)

        assertFalse(WebDavClient.validateAndBuildFileUrl("http://example.com/dav", "/AtlasMock", allowLanHttp = true).isSuccess)
        assertFalse(WebDavClient.validateAndBuildFileUrl("http://8.8.8.8/dav", "/AtlasMock", allowLanHttp = true).isSuccess)
        assertFalse(WebDavClient.isLanHost("172.32.0.1"))
        assertTrue(WebDavClient.isLanHost("nas"))
    }
}
