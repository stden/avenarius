package com.avenarius.app.util

import kotlin.test.Test
import kotlin.test.assertEquals

class ResultExtUnitTest {
    @Test
    fun ignoreResultAcceptsBothSuccessAndFailureWithoutThrowing() {
        var ran = 0
        runCatching {
            ran++
            "ok"
        }.ignoreResult()

        runCatching {
            ran++
            error("expected failure")
        }.ignoreResult()

        assertEquals(2, ran)
    }
}
