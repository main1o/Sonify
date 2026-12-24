package yos.music.player.data.repositories

import org.junit.Assert.assertEquals
import org.junit.Test

class KuwoDesTest {
    @Test
    fun encryptQueryMatchesReferenceImplementation() {
        val query = "corp=kuwo&source=kwplayer_ar_5.1.0.0_B_jiakong_vh.apk&p2p=1&type=convert_url2&sig=0&format=mp3&rid=228908"
        val expected = "NI8S5evAnmHH4UXcuKKslDk4RFzONrTj1BvCoyMODMTUvpQlWnft3Eccd/NC9JdLFsVy/tvCgksRUHX6eSWQFEXV3zZS3yrqb2ASAUwCJKYLJ6ShYiU19qWNmoyxI7Y++CSjtD1oYCxcIJY6wyjLJA=="
        assertEquals(expected, KuwoDes.encryptQuery(query))
    }
}
