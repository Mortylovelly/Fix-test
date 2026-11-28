package com.mortylovelly.optimizationfix.memory;

import jdk.jfr.FlightRecorder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JfrEventAvailabilityTest {
    @Test
    void java17RuntimeExposesAllocationGcSummaryAndPostGcClassCensusEvents() {
        var eventTypes = FlightRecorder.getFlightRecorder().getEventTypes();

        assertNotNull(eventTypes);
        assertTrue(eventTypes.stream().anyMatch(type ->
                "jdk.ObjectAllocationSample".equals(type.getName())));
        assertTrue(eventTypes.stream().anyMatch(type ->
                "jdk.GCHeapSummary".equals(type.getName())));
        assertTrue(eventTypes.stream().anyMatch(type ->
                "jdk.ObjectCountAfterGC".equals(type.getName())));
    }
}
