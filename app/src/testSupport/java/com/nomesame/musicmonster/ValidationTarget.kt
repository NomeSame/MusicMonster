package com.nomesame.musicmonster

/** Test-only entry boundary, shared by the device runner and local contracts. */
internal object ValidationTarget {
    fun run(packageName: String, tests: () -> Unit) {
        check(packageName == "com.nomesame.musicmonster.validation" ||
            packageName == "com.nomesame.musicmonster.private.validation") {
            "Device tests require an isolated validation target. Build with -PisolatedDeviceTest=true."
        }
        tests()
    }
}
