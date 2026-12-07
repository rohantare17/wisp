package io.github.rohantare17.wisp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TariffsTest {
    // Bug in build-45: Flight Forum 1500 (Eneco, tariff "WS020") showed another operator's €0.23
    // because tariff ids were matched without the operator.
    @Test fun party_from_charger_id() {
        assertEquals("NL-ENE", Tariffs.partyOf("NL-ENE-885AFA03-3CDC-4EF1-8827-A814BFAF0663"))
        assertEquals("NL-NUO", Tariffs.partyOf("NL-NUO-00000000-0000-0000-0000-000000000000"))
        assertEquals("NL-505", Tariffs.partyOf("NL-505-91179747"))
        assertNull(Tariffs.partyOf("12345"))
    }
}
