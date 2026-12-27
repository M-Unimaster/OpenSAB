package com.opensab.sab.session.assignment

import kotlin.test.Test
import kotlin.test.assertIs

class AssignmentCompatibilityTest {
    @Test
    fun keepsPublicJvmDefaultConstructor() {
        assertIs<AssignmentManager>(DefaultAssignmentManager::class.java.getConstructor().newInstance())
    }
}
