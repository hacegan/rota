package dev.rota.search;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.listener.MessageListener;

/**
 * Kafka record → {@link RosterSearch#onEvent}. The record key is the aggregate (roster) id on both
 * relays (P10 poller, P11 EventRouter). The event is only a trigger: the document is rebuilt from
 * the roster's committed state, so duplicates and reordering converge to the same document.
 * Failures (Elasticsearch down) go to the container's error handler: retried, then skipped;
 * POST /api/search/reindex repairs any gap.
 */
public class SearchListener implements MessageListener<String, String> {

    private final RosterSearch search;

    public SearchListener(RosterSearch search) {
        this.search = search;
    }

    @Override
    public void onMessage(ConsumerRecord<String, String> record) {
        search.onEvent(record.key());
    }
}
