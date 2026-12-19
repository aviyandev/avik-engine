package com.avik.engine.core.state

import com.avik.engine.core.time.Easings
import com.avik.engine.core.time.TimerScheduler
import com.avik.engine.core.time.TweenRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimerTweenStateTest {
    private enum class Phase { MENU, PLAYING, PAUSED }

    @Test
    fun timersFireRepeatCancelAndDeferChainedScheduling() {
        val scheduler = TimerScheduler()
        var oneShot = 0
        var repeats = 0
        var chained = 0

        scheduler.after(0.5f) { oneShot++ }
        val rep = scheduler.every(intervalSeconds = 0.25f) { repeats++ }

        scheduler.update(0.24f)
        assertEquals(0, oneShot)
        assertEquals(0, repeats)

        scheduler.update(0.02f)
        assertEquals(0, oneShot)
        assertEquals(1, repeats)

        scheduler.update(0.24f)
        assertEquals(1, oneShot)
        assertEquals(2, repeats)

        rep.cancel()
        scheduler.update(1.0f)
        assertEquals(1, oneShot)
        assertEquals(2, repeats)

        scheduler.after(0.1f) {
            chained++
            scheduler.after(0.1f) { chained++ }
        }
        scheduler.update(0.1f)
        assertEquals(1, chained)
        scheduler.update(0.1f)
        assertEquals(2, chained)
    }

    @Test
    fun tweensInterpolateAndCompleteCleanly() {
        val runner = TweenRunner()
        var latest = -1f
        var completed = false

        runner.to(
            from = 0f,
            to = 100f,
            durationSeconds = 1.0f,
            easing = Easings.Linear,
            onUpdate = { latest = it },
            onComplete = { completed = true }
        )

        runner.update(0.25f)
        assertEquals(25f, latest, 1e-4f)
        assertFalse(completed)

        runner.update(0.75f)
        assertEquals(100f, latest, 1e-4f)
        assertTrue(completed)
        assertEquals(0, runner.activeCount)

        var instant = 0f
        runner.to(from = 1f, to = 5f, durationSeconds = 0f, onUpdate = { instant = it })
        runner.update(0f)
        assertEquals(5f, instant, 1e-4f)
        assertEquals(0, runner.activeCount)
    }

    @Test
    fun stateMachineEnforcesGuardsAndTracksTime() {
        val log = mutableListOf<String>()
        val fsm = StateMachine<Phase> { from, to ->
            !(from == Phase.PLAYING && to == Phase.MENU)
        }
            .register(Phase.MENU, onEnter = { log.add("enter:MENU") }, onExit = { log.add("exit:MENU") })
            .register(
                Phase.PLAYING,
                onEnter = { log.add("enter:PLAYING") },
                onUpdate = { log.add("update:PLAYING") },
                onExit = { log.add("exit:PLAYING") }
            )
            .register(Phase.PAUSED, onEnter = { log.add("enter:PAUSED") })

        fsm.start(Phase.MENU)
        assertEquals(Phase.MENU, fsm.currentState)
        assertTrue(fsm.transitionTo(Phase.PLAYING))
        assertEquals(Phase.MENU, fsm.previousState)
        assertFalse(fsm.transitionTo(Phase.PLAYING))
        assertFalse(fsm.transitionTo(Phase.MENU))

        fsm.update(0.5f)
        assertEquals(0.5f, fsm.timeInCurrentState, 1e-4f)

        assertTrue(fsm.transitionTo(Phase.PAUSED))
        assertEquals(0f, fsm.timeInCurrentState, 1e-4f)
        assertEquals(
            listOf("enter:MENU", "exit:MENU", "enter:PLAYING", "update:PLAYING", "exit:PLAYING", "enter:PAUSED"),
            log
        )
    }

    @Test
    fun stateMachineResetClearsWithoutExitAndSupportsSilentOrNotifiedRestart() {
        val log = mutableListOf<String>()
        val fsm = StateMachine<Phase>()
            .register(Phase.MENU, onEnter = { log.add("enter:MENU") }, onExit = { log.add("exit:MENU") })
            .register(Phase.PLAYING, onEnter = { log.add("enter:PLAYING") }, onExit = { log.add("exit:PLAYING") })

        fsm.start(Phase.PLAYING)
        fsm.update(0.4f)
        log.clear()

        // reset() to null leaves unstarted without firing exit:PLAYING
        fsm.reset()
        assertEquals(null, fsm.currentState)
        assertEquals(null, fsm.previousState)
        assertEquals(0f, fsm.timeInCurrentState, 1e-5f)
        assertTrue(log.isEmpty())

        fsm.start(Phase.MENU)
        assertEquals(listOf("enter:MENU"), log)
        log.clear()

        // reset(initialState, notifyEnter = false) switches silently
        fsm.reset(Phase.PLAYING, notifyEnter = false)
        assertEquals(Phase.PLAYING, fsm.currentState)
        assertTrue(log.isEmpty())

        // reset(initialState, notifyEnter = true) fires new onEnter without old onExit
        fsm.reset(Phase.MENU, notifyEnter = true)
        assertEquals(Phase.MENU, fsm.currentState)
        assertEquals(listOf("enter:MENU"), log)
    }
}