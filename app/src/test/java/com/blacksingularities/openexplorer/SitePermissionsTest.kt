package com.blacksingularities.openexplorer

import com.blacksingularities.openexplorer.data.Decision
import com.blacksingularities.openexplorer.data.SitePermission
import com.blacksingularities.openexplorer.data.SitePermissions
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Zapamiętane zgody stron. */
class SitePermissionsTest {
    private val cam = SitePermission.CAMERA
    private val mic = SitePermission.MICROPHONE

    @Test
    fun roundTripAndReset() {
        val s = SitePermissions("a.pl").with(cam, Decision.ALLOW).with(mic, Decision.DENY)
        assertEquals(s, SitePermissions.fromJson(JSONObject(s.toJson().toString())))
        assertEquals(Decision.ASK, s[SitePermission.LOCATION])
        assertTrue(s.with(cam, Decision.ASK).with(mic, Decision.ASK).values.isEmpty())
        assertNull(SitePermissions.fromJson(JSONObject("""{"host":"a.pl","camera":"tak"}""")))
        assertNull(SitePermissions.fromJson(JSONObject("""{"camera":"allow"}""")))
    }

    @Test
    fun hostKey() {
        assertEquals("a.pl", SitePermissions.key(" WWW.A.pl. "))
        assertEquals("x.a.pl", SitePermissions.key("x.a.pl"))
    }

    @Test
    fun decisions() {
        val s = SitePermissions("a.pl").with(cam, Decision.ALLOW)
        assertEquals(Decision.ALLOW, SitePermissions.decide(s, listOf(cam), trusted = true))
        // Ramka, http albo zły certyfikat: zgoda nie działa bez pytania.
        assertEquals(Decision.ASK, SitePermissions.decide(s, listOf(cam), trusted = false))
        assertEquals(Decision.ASK, SitePermissions.decide(s, listOf(cam, mic), trusted = true))
        // Odmowa działa zawsze i dla całej prośby.
        assertEquals(Decision.DENY, SitePermissions.decide(s.with(mic, Decision.DENY), listOf(cam, mic), trusted = false))
        assertEquals(Decision.ASK, SitePermissions.decide(s, emptyList(), trusted = true))
        assertEquals(Decision.ASK, SitePermissions.decide(null, listOf(cam), trusted = true))
    }
}
