package dev.rota.jobs;

import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * RabbitMQ side of the jobs. Queue {@code rota.jobs} dead-letters rejected messages to
 * {@code rota.jobs.dlq} through the default exchange. A message is just the job id (text, persistent,
 * messageId = job id); the job's fixture and operation live in the MongoDB dossier.
 */
public final class JobQueue {

    public static final String QUEUE = "rota.jobs";
    public static final String DEAD_LETTER_QUEUE = "rota.jobs.dlq";

    private final RabbitTemplate template;
    private final RabbitAdmin admin;

    public JobQueue(RabbitTemplate template, RabbitAdmin admin) {
        this.template = Objects.requireNonNull(template, "template");
        this.admin = Objects.requireNonNull(admin, "admin");
    }

    /** Declared by the RabbitAdmin bean when the first connection opens. */
    static Declarables declarables() {
        return new Declarables(
                QueueBuilder.durable(QUEUE).deadLetterExchange("").deadLetterRoutingKey(DEAD_LETTER_QUEUE).build(),
                QueueBuilder.durable(DEAD_LETTER_QUEUE).build());
    }

    // shortcut: no publisher confirms, a broker-side loss after send() leaves the job QUEUED; add confirms when that matters
    public void publish(String jobId) {
        MessageProperties properties = new MessageProperties();
        properties.setMessageId(jobId);
        properties.setContentType(MessageProperties.CONTENT_TYPE_TEXT_PLAIN);
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        template.send("", QUEUE, new Message(jobId.getBytes(StandardCharsets.UTF_8), properties));
    }

    /** Ready messages in the dead-letter queue (0 when it does not exist yet). */
    public long deadLetterDepth() {
        QueueInformation info = admin.getQueueInfo(DEAD_LETTER_QUEUE);
        return info == null ? 0 : info.getMessageCount();
    }
}
