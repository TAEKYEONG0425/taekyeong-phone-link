package com.taekyeong.phonelink

import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GemsLaunchTest {
    private val t = Instant.parse("2026-12-18T10:25:45+09:00").toEpochMilli()
    private fun pc(sec: Int, runner: String = "OFF") = JSONObject()
        .put("pc_time", Instant.ofEpochMilli(t + sec * 1000L).toString())
        .put("runner", runner)
        .put("live", when (runner) { "OFF" -> false; "ACTIVE" -> true; else -> JSONObject.NULL })
    private val launch = GemsLaunch()
    private fun read(row: JSONObject, fresh: Boolean = true) = launch.state(row, fresh, t)
    private fun start(status: Int, json: String) = GemsControl.decode(GemsControl.Action.START, status, JSONObject(json))

    @Test fun replayTwoTapsAndStartup() {
        assertEquals(GemsControl.Action.START, read(pc(-5)).action)
        launch.sent(t)
        val first = start(200, """{"ok":true,"status":"STARTING","active":false,"pending":true}""")
        assertTrue(first.pending)
        assertFalse(first.message.contains("켰습니다"))
        launch.response(first)
        for (sec in listOf(-5, 0, 15, 30, 45)) {
            assertEquals(GemsRun.STARTING, read(pc(sec)))
            assertNull(read(pc(sec)).action)
        }
        val duplicate = start(400, """{"ok":false,"code":"START_PENDING"}""")
        assertTrue(duplicate.pending)
        assertFalse(duplicate.message.contains("올바르지"))
        launch.response(duplicate)
        assertNull(read(pc(47)).action)
        assertEquals(GemsRun.STARTING, read(pc(49, "STARTING")))
        assertEquals(GemsRun.ACTIVE, read(pc(95, "ACTIVE")))
        assertEquals(GemsControl.Action.STOP, read(pc(95, "ACTIVE")).action)
        assertNull(read(pc(15)).action)
        assertEquals(GemsRun.STOPPING, read(pc(96, "STOPPING")))
        assertEquals(GemsRun.OFF, read(pc(99)))
    }

    @Test fun reservationIsNotApprovalOrOff() {
        val st = pc(0).put("end", "2026-12-30T20:00:00+09:00")
        assertEquals(GemsRun.OFF, read(st))
        st.put("next_start_at","2026-12-19T08:00:00+09:00")
        assertEquals(GemsRun.RESERVED, read(st))
        assertNull(read(st).action)
        assertEquals(GemsRun.OFF, read(st.put("next_start_at", JSONObject.NULL)))
        assertEquals(GemsRun.STARTING, read(st.put("start_pending",true)))
        assertNull(read(st).action)
        assertEquals(GemsRun.HALTED, read(st.put("emergency_stop",true)))
    }

    @Test fun explicitFailureAndRetry() {
        launch.sent(t)
        launch.response(start(400, """{"ok":false,"code":"START_FAILED"}"""))
        assertEquals(GemsRun.FAILED, read(pc(1)))
        assertEquals(GemsControl.Action.START, read(pc(1)).action)
        launch.sent(t+2000)
        assertEquals(GemsRun.STARTING,read(pc(3)))
        assertEquals(GemsRun.STARTING,read(pc(4,"STARTING")))
        assertEquals(GemsRun.FAILED,read(pc(6).put("stage","시작 중단 · 설정 복구")))
        assertEquals(GemsRun.ACTIVE,read(pc(10,"ACTIVE")))
    }

    @Test fun recentFailureBeatsOffButNotNewerStop() {
        val old = JSONObject().put("event","시작 실패").put("time","2026-12-18T10:25:44+09:00")
        launch.sent(t)
        assertEquals(GemsRun.STARTING,read(pc(1).append("alerts",old)))
        val failure = JSONObject().put("event","시작 실패").put("time","2026-12-18T10:25:47+09:00")
        assertEquals(GemsRun.FAILED,read(pc(3).append("alerts",failure)))
        val stop = JSONObject().put("event","실거래 종료").put("time","2026-12-18T10:25:49+09:00")
        assertEquals(GemsRun.OFF,read(pc(4).append("alerts",stop).append("alerts",failure)))
    }

    @Test fun staleUnknownAndTimeoutNeverConfirmTrading() {
        assertEquals(GemsRun.UNKNOWN,read(pc(0,"ACTIVE"),false))
        assertNull(read(pc(1),false).action)
        assertNull(read(pc(2,"UNKNOWN")).action)
        launch.sent(t)
        launch.response(start(400,"""{"ok":false,"code":"PC_RESULT_UNKNOWN"}"""))
        assertNull(read(pc(15)).action)
        assertEquals(GemsRun.OFF,read(pc(190)))
        assertEquals(GemsRun.UNKNOWN,read(pc(191,"ACTIVE").put("live",false)))
    }
}
