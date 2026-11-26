package io.micormeter.jfr_event_pollution;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.java21.instrument.binder.jdk.VirtualThreadMetrics;
import jdk.jfr.EventType;
import org.hibernate.event.jfr.internal.DirtyCalculationEvent;
import org.junit.jupiter.api.Test;

/**
 * Minimal reproducer without Spring: just instantiating {@link VirtualThreadMetrics}
 * switches on Hibernate's JFR events JVM-wide.
 * <p>
 * {@code VirtualThreadMetrics#createRecordingStream} does {@code new RecordingStream()}
 * without any configuration and only calls {@code enable(..)} for the two virtual thread
 * events. A recording without configuration uses every event type's default settings,
 * and custom events (like the ones in hibernate-jfr) are {@code @Enabled(true)} by default.
 * <p>
 * Requires its own JVM (see surefire {@code reuseForks=false} in the pom), otherwise a
 * recording started by another test could already have enabled the event.
 */
class VirtualThreadMetricsEnablesHibernateJfrEventsTest {

	@Test
	void creatingVirtualThreadMetricsEnablesHibernateDirtyCalculationEvent() {
		EventType dirtyCalculation = EventType.getEventType(DirtyCalculationEvent.class);

		// no recording running -> Hibernate's JfrEventMonitor#beginDirtyCalculationEvent returns null
		assertThat(dirtyCalculation.isEnabled()).as("enabled before VirtualThreadMetrics").isFalse();

		try (VirtualThreadMetrics metrics = new VirtualThreadMetrics()) {
			metrics.bindTo(new SimpleMeterRegistry());

			// Expected: false - VirtualThreadMetrics only needs jdk.VirtualThreadPinned / jdk.VirtualThreadSubmitFailed.
			// Actual:   true  - the unconfigured RecordingStream enables all events with default enabled=true.
			assertThat(dirtyCalculation.isEnabled()).as("enabled while VirtualThreadMetrics is active").isTrue();
		}

		assertThat(dirtyCalculation.isEnabled()).as("enabled after VirtualThreadMetrics#close").isFalse();
	}

}
