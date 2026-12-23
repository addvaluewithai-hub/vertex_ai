package app.assara

import app.assara.core.PhotoMarkers
import app.assara.core.Skip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhotoMarkersTest {
    private fun photo(marker: String, at: Int, size: Int = 900_000) = ByteArray(size) { (it * 31).toByte() }
        .also { marker.toByteArray().copyInto(it, at) }.inputStream()

    @Test fun `motion photos are found wherever the maker put the mark`() {
        assertEquals(Skip.MOTION_PHOTO, PhotoMarkers.find(photo("GCamera:MotionPhoto=\"1\"", 2_000)))
        assertEquals(Skip.MOTION_PHOTO, PhotoMarkers.find(photo("MotionPhoto_Data", 700_123)))
    }

    @Test fun `a mark split across two reads is still found`() {
        for (shift in 0..20) {
            assertEquals(Skip.MOTION_PHOTO, PhotoMarkers.find(photo("MotionPhoto_Data", 256 * 1024 - shift)))
        }
    }

    @Test fun `spheres are found and ordinary photos pass`() {
        assertEquals(Skip.PANORAMA_360, PhotoMarkers.find(photo("GPano:ProjectionType", 5_000)))
        assertNull(PhotoMarkers.find(photo("MotionPhoto=\"0\"", 2_000)))
        assertNull(PhotoMarkers.find(ByteArray(0).inputStream()))
    }
}
