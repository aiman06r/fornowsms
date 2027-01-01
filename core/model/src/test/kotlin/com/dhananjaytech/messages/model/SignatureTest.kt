package com.dhananjaytech.messages.model

import kotlin.test.Test
import kotlin.test.assertEquals

class SignatureTest {
    @Test fun aSignatureComesAndGoes() {
        assertEquals("Hi\nMeena", "Hi".signed(" Meena "))
        assertEquals("Hi", "Hi\nMeena".unsigned("Meena "))
        assertEquals("", "".signed("Meena"))
        assertEquals("Hi", "Hi".signed(" "))
        assertEquals("Hi\n", "Hi\n".unsigned(""))
    }
}
