package at.technikum.swen3.paperless.rabbitMQ;

import java.util.UUID;

public interface DocumentEventPublisher {
    void requestSummary(long documentId, String text, UUID requestId);
    void publishDocumentCreated(Long documentId);
    void publishDocumentCreatedWKey(Long documentId, String key);
}
