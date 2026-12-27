package dev.stan.yotsuba.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Test

/** Reading a WebDAV listing, which needs Android's own XML parser. */
class ListingTest {
    @Test fun theFilesInAFolderAreListedWithTheirSizes() {
        val xml = """<?xml version="1.0"?>
            <d:multistatus xmlns:d="DAV:" xmlns:s="http://sabredav.org/ns" xmlns:oc="http://owncloud.org/ns">
             <d:response><d:href>/remote.php/dav/files/me/yotsuba-vault/m/</d:href>
              <d:propstat><d:prop/><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
              <d:propstat><d:prop><d:getcontentlength/></d:prop><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat></d:response>
             <d:response><d:href>/remote.php/dav/files/me/yotsuba-vault/m/aa11</d:href>
              <d:propstat><d:prop><d:getcontentlength>5000000000</d:getcontentlength></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
             <d:response><d:href>/remote.php/dav/files/me/yotsuba-vault/m/bb22</d:href>
              <d:propstat><d:prop><d:getcontentlength>7</d:getcontentlength></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
            </d:multistatus>"""
        assertEquals(mapOf("aa11" to 5_000_000_000L, "bb22" to 7L), NextcloudFolder.parseListing(xml.byteInputStream()))
    }

    @Test fun anEmptyFolderHasNoFiles() {
        val xml = """<d:multistatus xmlns:d="DAV:"><d:response><d:href>/x/m/</d:href>
            <d:propstat><d:prop/><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat></d:response></d:multistatus>"""
        assertEquals(emptyMap<String, Long>(), NextcloudFolder.parseListing(xml.byteInputStream()))
    }
}
