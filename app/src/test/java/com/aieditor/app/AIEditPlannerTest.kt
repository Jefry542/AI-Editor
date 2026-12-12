package com.aieditor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AIEditPlannerTest {
    @Test
    fun minecraftCinematicInstructionCreatesReviewablePlan() {
        val plan = AIEditPlanner.createPlan(
            "Haz que este video de Minecraft parezca cinematográfico, agrega efectos morados, zooms, música épica y transiciones profesionales"
        )
        assertEquals("MINECRAFT CINEMATIC", plan.suggestedTitle)
        assertNotNull(plan.zoom)
        assertTrue(plan.musicRequested)
        assertEquals("Zoom", plan.transition)
        assertTrue(plan.summary.contains("REQUIERE UNA INTEGRACIÓN ADICIONAL"))
        assertTrue(plan.purpleLookRequested)
    }

    @Test
    fun trimRangeIsRecognized() {
        val plan = AIEditPlanner.createPlan("recorta desde el segundo 5 hasta el segundo 20")
        assertEquals(5L, plan.startSeconds)
        assertEquals(20L, plan.endSeconds)
    }

    @Test
    fun unsupportedVoiceAndBackgroundRemovalAreNotClaimedAsApplied() {
        val plan = AIEditPlanner.createPlan("elimina el fondo, agrega voz IA y cámara lenta")
        assertTrue(plan.summary.contains("eliminación automática del fondo"))
        assertTrue(plan.summary.contains("generación de voz IA"))
        assertTrue(plan.slowMotionRequested)
        assertTrue(plan.summary.contains("Cámara lenta: se aplicará a 0.5x"))
    }
}


class AIEditPlannerSupportedEffectsTest {
    @Test
    fun purpleAndSlowMotionAreMarkedAsApplicable() {
        val plan = AIEditPlanner.createPlan("Agrega efectos morados y cámara lenta")
        assertTrue(plan.purpleLookRequested)
        assertTrue(plan.slowMotionRequested)
        assertTrue(plan.summary.contains("gradación RGB violeta"))
        assertTrue(plan.summary.contains("0.5x"))
    }
}
