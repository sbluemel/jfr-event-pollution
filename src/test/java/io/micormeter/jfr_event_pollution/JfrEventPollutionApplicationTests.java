package io.micormeter.jfr_event_pollution;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

import io.micrometer.java21.instrument.binder.jdk.VirtualThreadMetrics;
import jdk.jfr.EventType;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import jdk.jfr.consumer.RecordingStream;
import org.hibernate.event.jfr.internal.DirtyCalculationEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reproducer in a real Spring Boot application: Boot auto-configures {@link VirtualThreadMetrics}
 * (JvmMetricsAutoConfiguration), hibernate-jfr is on the classpath. Every JPA flush now
 * produces {@code org.hibernate.orm.*} JFR events that end up in Micrometer's in-memory
 * RecordingStream although nobody asked for them.
 */
@SpringBootTest
class JfrEventPollutionApplicationTests {

	@Autowired
	VirtualThreadMetrics virtualThreadMetrics;

	@Autowired
	BookRepository books;

	@Autowired
	TransactionTemplate tx;

	@TempDir
	Path tempDir;

	@Test
	void micrometerRecordingStreamRecordsHibernateEvents() throws Exception {
		assertThat(EventType.getEventType(DirtyCalculationEvent.class).isEnabled())
			.as("org.hibernate.orm.DirtyCalculationEvent enabled by VirtualThreadMetrics' RecordingStream")
			.isTrue();

		Long id = tx.execute(s -> books.save(new Book("JFR")).getId());
		for (int i = 0; i < 100; i++) {
			int n = i;
			// load + modify a managed entity -> flush performs a dirty check -> DirtyCalculationEvent
			tx.executeWithoutResult(s -> books.findById(id).orElseThrow().setTitle("JFR " + n));
		}

		Map<String, Integer> recorded = dumpRecordingStreamOf(virtualThreadMetrics);
		System.out.println("Events in VirtualThreadMetrics' RecordingStream: " + recorded);

		// Expected: only jdk.VirtualThread* events (if any).
		// Actual:   lots of org.hibernate.orm.* events, e.g. DirtyCalculationEvent.
		assertThat(recorded).containsKey(DirtyCalculationEvent.NAME);
		assertThat(recorded.get(DirtyCalculationEvent.NAME)).isGreaterThanOrEqualTo(100);
	}

	/** Dumps the (private) RecordingStream of VirtualThreadMetrics and counts events per type. */
	private Map<String, Integer> dumpRecordingStreamOf(VirtualThreadMetrics metrics) throws Exception {
		Field field = VirtualThreadMetrics.class.getDeclaredField("recordingStream");
		field.setAccessible(true);
		RecordingStream stream = (RecordingStream) field.get(metrics);

		Path dump = tempDir.resolve("virtual-thread-metrics.jfr");
		stream.dump(dump);
		System.out.println("Dumped VirtualThreadMetrics' RecordingStream to " + dump + " (" + Files.size(dump) + " bytes)");

		Map<String, Integer> counts = new TreeMap<>();
		for (RecordedEvent event : RecordingFile.readAllEvents(dump)) {
			counts.merge(event.getEventType().getName(), 1, Integer::sum);
		}
		return counts;
	}

}
