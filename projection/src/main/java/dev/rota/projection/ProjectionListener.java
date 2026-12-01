package dev.rota.projection;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.kafka.listener.MessageListener;

import java.nio.charset.StandardCharsets;

/**
 * Kafka record → {@link ReadRosters#onEvent}. Reads the {@code eventId} / {@code eventType} headers
 * that both relays set (P10 poller, P11 Debezium EventRouter); missing headers fall back to the
 * payload envelope. An exception (bad payload) goes to the container's error handler, which retries
 * and then skips the record; the transaction is rolled back, so nothing is half-applied.
 */
public class ProjectionListener implements MessageListener<String, String> {

    private final ReadRosters readRosters;

    public ProjectionListener(ReadRosters readRosters) {
        this.readRosters = readRosters;
    }

    @Override
    public void onMessage(ConsumerRecord<String, String> record) {
        if (record.value() == null) {
            return; // tombstone: nothing to project
        }
        readRosters.onEvent(header(record, "eventId"), header(record, "eventType"), record.value());
    }

    /** Header as text; strips JSON quotes in case a header converter quoted the string (QUESTIONS P11 T4). */
    static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        if (header == null || header.value() == null) {
            return null;
        }
        String value = new String(header.value(), StandardCharsets.UTF_8);
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1);
        }
        return value.isBlank() ? null : value;
    }
}
