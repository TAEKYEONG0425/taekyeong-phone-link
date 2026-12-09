package com.taekyeong.phonelink

import kotlin.math.sqrt

/**
 * 펫 위의 손가락 하나를 읽는 작은 상태 기계 (v4.2.0).
 *
 * 펫은 두 가지 일을 한다 — **짧게 톡** 누르면 채팅이 열리고, **꾹 눌러 끌면**
 * 펫이 손끝을 따라 옮겨진다. 그 둘을 가르는 판단만 여기에 모아 두었다.
 * 안드로이드 클래스를 쓰지 않으므로 기기 없이 `gradle test`로 그대로 시험한다
 * ([PetDragTest]).
 *
 * | 손가락 | 결과 |
 * |---|---|
 * | DOWN → UP, [slopPx] 안쪽 | [Release.TAP] — 채팅창 |
 * | DOWN → 가만히 [longPressMs] → (진동) → 움직임 | 이동 모드, UP에 [Release.DRAGGED] |
 * | DOWN → 곧바로 [slopPx] 밖으로 이동 | 이동 모드(빠른 끌기) |
 *
 * 이동 모드로 들어간 뒤의 UP은 절대 TAP이 아니다. 펫을 옮기려다 채팅이 열리는
 * 일이 없어야 하기 때문이다.
 *
 * 좌표는 손가락의 화면 좌표(raw)를 그대로 받는다. 창 위치(lp.x/lp.y)는 부르는
 * 쪽(OverlayController)이 계산하는데, 이동 모드로 들어간 지점을 원점으로 삼기
 * 때문에 [Motion.dx]·[Motion.dy]는 "잡은 곳에서 얼마나 움직였는지"가 된다.
 */
class PetDrag(
    /** `ViewConfiguration.getLongPressTimeout()` — 보통 400ms. */
    val longPressMs: Long = 400L,
    /** `ViewConfiguration.scaledTouchSlop` — 이보다 작은 떨림은 누르기로 본다. */
    private val slopPx: Float = 24f
) {

    enum class Phase {
        /** 손가락이 없다. */
        IDLE,

        /** 누르고 있다. 아직 탭인지 이동인지 정해지지 않았다. */
        PRESS,

        /** 이동 모드 — 손끝을 따라 움직인다. */
        MOVE
    }

    /** 손을 뗐을 때의 뜻. */
    enum class Release {
        /** 짧게 눌렀다 뗐다 — 채팅창을 연다. */
        TAP,

        /** 옮기고 뗐다 — 채팅창은 열지 않는다. */
        DRAGGED,

        /** 누른 적이 없거나 취소됐다 — 아무것도 하지 않는다. */
        NONE
    }

    /** 한 번의 MOVE가 알려 주는 것. */
    data class Motion(
        /** 지금 이동 모드인가. */
        val moving: Boolean,
        /** 이번 MOVE에서 이동 모드로 **새로** 들어갔는가. */
        val entered: Boolean,
        /** 이동 모드의 원점에서 움직인 거리(px). */
        val dx: Float,
        val dy: Float
    )

    var phase: Phase = Phase.IDLE
        private set

    val isMoving: Boolean get() = phase == Phase.MOVE

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downAt = 0L

    /** 새 손가락. 이전 제스처가 어떻게 끝났든 상태를 처음부터 다시 센다. */
    fun down(x: Float, y: Float, now: Long) {
        downX = x
        downY = y
        lastX = x
        lastY = y
        downAt = now
        phase = Phase.PRESS
    }

    /**
     * 롱프레스 타이머가 울린 순간. 누르고 있으면서 손가락이 [slopPx] 안쪽이면
     * 이동 모드로 바꾸고 true를 돌려준다(부르는 쪽이 진동을 준다).
     *
     * 타이머가 일찍 울렸거나, 이미 움직여서 이동 모드이거나, 손가락이 이미
     * slop 밖으로 나갔다면 아무것도 하지 않고 false.
     */
    fun longPress(now: Long): Boolean {
        if (phase != Phase.PRESS) return false
        if (now - downAt < longPressMs) return false
        if (distance(lastX, lastY) > slopPx) return false
        // 여기까지 손가락이 떨린 만큼은 버린다: 잡은 자리에서 그대로 시작한다.
        downX = lastX
        downY = lastY
        phase = Phase.MOVE
        return true
    }

    /**
     * 손가락이 움직였다.
     *
     * 누르기 상태에서 slop을 넘으면(빠르게 끄는 손) 롱프레스를 기다리지 않고
     * 곧바로 이동 모드로 들어간다 — 그때도 원점을 넘어선 지점으로 옮겨, 펫이
     * slop만큼 튀지 않는다.
     */
    fun move(x: Float, y: Float): Motion {
        lastX = x
        lastY = y
        var entered = false
        if (phase == Phase.PRESS && distance(x, y) > slopPx) {
            downX = x
            downY = y
            phase = Phase.MOVE
            entered = true
        }
        return Motion(
            moving = phase == Phase.MOVE,
            entered = entered,
            dx = x - downX,
            dy = y - downY
        )
    }

    /** 손을 뗐다. 상태는 [Phase.IDLE]로 돌아간다. */
    fun up(): Release {
        val was = phase
        phase = Phase.IDLE
        return when (was) {
            Phase.MOVE -> Release.DRAGGED
            Phase.PRESS -> Release.TAP
            Phase.IDLE -> Release.NONE
        }
    }

    /** 창이 사라지거나 다른 창에 제스처를 빼앗겼다. */
    fun cancel() {
        phase = Phase.IDLE
    }

    private fun distance(x: Float, y: Float): Float {
        val dx = x - downX
        val dy = y - downY
        return sqrt(dx * dx + dy * dy)
    }
}

/**
 * 펫 창의 자리를 화면 안으로 가두는 순수 계산 (v4.2.0).
 *
 * 펫은 `Gravity.TOP or Gravity.START` + `FLAG_LAYOUT_IN_SCREEN` 창이라 `lp.x/y`가
 * 화면 왼쪽 위에서 잰 픽셀 좌표다. 손끝을 따라 옮기다 보면 화면 밖으로 나가
 * 펫의 일부(혹은 전부)가 사라지므로, 옮길 때마다 여기서 다시 가둔다. 저장해 둔
 * 자리를 다음에 다시 쓸 때도 같은 함수를 지난다 — 화면을 돌렸거나 기기가 바뀌면
 * 그때의 좌표가 이 화면 밖일 수 있기 때문이다.
 */
object PetPlacement {

    data class Spot(val x: Int, val y: Int)

    /**
     * @param size 펫 창의 한 변(px)
     * @param screenWidth [screenHeight] 이 화면의 크기(px)
     * @param topInset 위에서 비워 둘 높이(상태줄)
     * @param bottomInset 아래에서 비워 둘 높이(내비게이션 바)
     */
    fun clamp(
        x: Int,
        y: Int,
        size: Int,
        screenWidth: Int,
        screenHeight: Int,
        topInset: Int = 0,
        bottomInset: Int = 0
    ): Spot {
        val maxX = (screenWidth - size).coerceAtLeast(0)
        val topMin = topInset.coerceIn(0, (screenHeight - size).coerceAtLeast(0))
        val bottomMax = (screenHeight - size - bottomInset).coerceAtLeast(topMin)
        return Spot(
            x = x.coerceIn(0, maxX),
            y = y.coerceIn(topMin, bottomMax)
        )
    }

    /**
     * 저장해 둔 자리(없으면 -1)를 지금 화면 기준으로 되살린다. 저장된 적이
     * 없으면 null — 부르는 쪽이 기본 자리를 쓴다.
     */
    fun restore(
        savedX: Int,
        savedY: Int,
        size: Int,
        screenWidth: Int,
        screenHeight: Int,
        topInset: Int = 0,
        bottomInset: Int = 0
    ): Spot? {
        if (savedX < 0 || savedY < 0) return null
        return clamp(savedX, savedY, size, screenWidth, screenHeight, topInset, bottomInset)
    }
}
