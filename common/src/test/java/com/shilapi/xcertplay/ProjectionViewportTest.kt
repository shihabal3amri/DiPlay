package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProjectionViewportTest {
    private val sample = ProjectionViewport(1920, 1080, 1760, 960, ProjectionViewport.Edges(120, 40, 40, 80))
    private val sizes = "Last CarPlay layout (px): window=1920x1080 videoView=1760x960"

    @Test fun insetsApplyOnceToWindowOnly() {
        assertEquals("$sizes insetsLTRB=120,40,40,80 insetWindow=1760x960", sample.report())
        assertEquals("$sizes insetsLTRB=0,0,0,0 insetWindow=1920x1080",
            sample.copy(insets = ProjectionViewport.Edges(0, 0, 0, 0)).report())
    }

    @Test fun missingOrTransientInsetsDoNotInventUsablePixels() {
        for (edges in listOf(null, ProjectionViewport.Edges(-1, 0, 0, 0),
            ProjectionViewport.Edges(0, 80, 0, 1000), ProjectionViewport.Edges(Int.MAX_VALUE, 0, Int.MAX_VALUE, 0))) {
            assertEquals("$sizes insets=unknown", sample.copy(insets = edges).report())
        }
    }

    @Test fun ignoreUnmeasuredViews() {
        assertNull(sample.copy(videoWidth = 0).report())
        assertNull(sample.copy(windowHeight = 0).report())
    }
}
