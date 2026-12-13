package com.nomesame.musicmonster

import org.junit.Assert.*
import org.junit.Test

class ValidationTargetTest {
    @Test fun bothOwnedValidationPackagesRunTheirFixturesExactlyOnce() {
        for (name in listOf("com.nomesame.musicmonster.validation", "com.nomesame.musicmonster.private.validation")) {
            var calls = 0
            ValidationTarget.run(name) { calls++ }
            assertEquals(1, calls)
        }
    }

    @Test fun neitherNormalInstallationCanExecuteAFixture() {
        for (name in listOf("com.nomesame.musicmonster", "com.nomesame.musicmonster.private")) {
            assertRejectedBeforeFixture(name)
        }
    }

    @Test fun suffixMatchesAndTestApkNamesAreNotValidationTargets() {
        for (name in listOf("other.app.validation", "com.nomesame.musicmonster.validation.test",
            "com.nomesame.musicmonster.private.validation.test", "com.nomesame.musicmonster.validation.extra")) {
            assertRejectedBeforeFixture(name)
        }
    }

    @Test fun emptyMalformedOrNearMatchingNamesCannotExecuteAFixture() {
        for (name in listOf("", "com.nomesame.musicmonster.validation ", "COM.NOMESAME.MUSICMONSTER.validation",
            "com.nomesame.musicmonster..validation", "com.nomesame.musicmonster.validation\u0000")) {
            assertRejectedBeforeFixture(name)
        }
    }

    private fun assertRejectedBeforeFixture(name: String) {
        var ranFixture = false
        val error = runCatching { ValidationTarget.run(name) { ranFixture = true } }.exceptionOrNull()
        assertFalse("Fixture executed against [$name]", ranFixture)
        assertTrue("Rejected targets must fail visibly", error is IllegalStateException)
    }
}
