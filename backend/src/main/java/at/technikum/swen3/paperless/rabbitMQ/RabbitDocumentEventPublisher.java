package at.technikum.swen3.paperless.rabbitMQ;

import tools.jackson.databind.json.JsonMapper;
import java.util.Map;
import java.util.UUID;
import org.springframework.amqp.core.MessageBuilder;

import org.slf4j.Logger;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class RabbitDocumentEventPublisher implements DocumentEventPublisher {

    private final RabbitTemplate rabbit;
    private final String uploadQueue;
    private final String summaryQueue;
    private final JsonMapper json = JsonMapper.builder().build();
    private final Logger logger;

    public RabbitDocumentEventPublisher(RabbitTemplate rabbit, @Value("${paperless.ocr.queue}") String uploadQueue,
            @Value("${paperless.summary.request-queue}") String summaryQueue, Logger logger) {
        this.rabbit = rabbit;
        // Spring synchronizes the AMQP commit after the surrounding database transaction.
        // Otherwise the worker could receive the ID before its record is visible.
        this.rabbit.setChannelTransacted(true);
        this.uploadQueue = uploadQueue;
        this.summaryQueue = summaryQueue;
        this.logger = logger;
    }

    @Override
    public void requestSummary(long documentId, String text, UUID requestId) {
        var body = json.writeValueAsBytes(Map.of("documentId", documentId, "text", text, "requestId", requestId));
        var message = MessageBuilder.withBody(body).setContentType("application/json").build();
        rabbit.send("", summaryQueue, message);
    }

    @Override
    public void publishDocumentCreated(Long documentId) {
        rabbit.convertAndSend(uploadQueue, "Document created: " + documentId);

        logger.debug("Published document-created message: documentId={}, queue={}", documentId, uploadQueue);
    }

    @Override
    public void publishDocumentCreatedWKey(Long documentId, String key) {
        rabbit.convertAndSend(uploadQueue, "Document created: " + documentId + " with key: " + key);

        logger.debug("Published document-created message: documentId={}, key={}, queue={}", documentId, key, uploadQueue);
    }
}
