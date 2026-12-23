package com.pakilino.cleaner

import org.junit.Assert.assertEquals
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun appIdentityIsStable() {
        assertEquals("com.pakilino.cleaner", BuildConfig.APPLICATION_ID.removeSuffix(".debug"))
    }
}
