package com.carlink.core.detect

import com.carlink.core.detect.AndroidAutoRole.Grants
import com.carlink.core.detect.AndroidAutoRole.missing
import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidAutoRoleTest {
    @Test fun missingOnlyWhenAndroid13SaysNo() {
        assertEquals(false, missing(35, Grants(profile = true, selfManaged = true, system = true)))
        assertEquals(true, missing(35, Grants(profile = false, selfManaged = true, system = false)))
        assertEquals(true, missing(33, Grants(profile = true, selfManaged = false, system = false)))
        assertEquals("the role came with Android 13", false, missing(32, Grants(profile = false, selfManaged = false, system = false)))
        assertEquals("unreadable is not missing", false, missing(35, null))
    }
}
