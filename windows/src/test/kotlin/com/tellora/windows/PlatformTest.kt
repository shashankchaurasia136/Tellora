package com.tellora.windows

import com.tellora.windows.core.Platform
import kotlin.test.Test
import kotlin.test.assertEquals

class PlatformTest {

    /** Settings, the log and the phone all see the version from build.gradle.kts. */
    @Test
    fun appVersionMatchesTheBuild() {
        assertEquals(System.getProperty("tellora.expectedVersion"), Platform.APP_VERSION)
    }
}
