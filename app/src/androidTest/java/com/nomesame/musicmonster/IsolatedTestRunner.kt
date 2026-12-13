package com.nomesame.musicmonster

import androidx.test.runner.AndroidJUnitRunner

/** Reject normal installations before JUnit constructs tests or runs fixture setup. */
class IsolatedTestRunner : AndroidJUnitRunner() {
    override fun onStart() {
        ValidationTarget.run(targetContext.packageName) { super.onStart() }
    }
}
