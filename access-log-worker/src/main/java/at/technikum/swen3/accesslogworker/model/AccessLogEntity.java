package at.technikum.swen3.accesslogworker.model;

import java.time.OffsetDateTime;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(schema = "access_import", name = "access_logs")
public class AccessLogEntity {
    // Der Primärschlüssel der Tabelle besteht aus Quellsystem und Ereignis-ID.
    @Embeddable
    public record Id(
            @Column(name = "source", nullable = false, columnDefinition = "text") String source,
            @Column(name = "event_id", nullable = false, columnDefinition = "text") String eventId) {}

    @EmbeddedId
    private Id id;

    @Column(name = "occurred_at", nullable = false, columnDefinition = "timestamptz")
    private OffsetDateTime occurredAt;

    @Column(name = "external_user_id", nullable = false, columnDefinition = "text")
    private String userId;

    @Column(name = "external_document_id", nullable = false, columnDefinition = "text")
    private String documentId;

    @Column(name = "action", nullable = false, columnDefinition = "text")
    private String action;

    // JPA verwendet diesen Konstruktor beim Laden einer Zeile.
    protected AccessLogEntity() {}

    public AccessLogEntity(String source, String eventId, OffsetDateTime occurredAt,
                           String userId, String documentId, String action) {
        this.id = new Id(source, eventId);
        this.occurredAt = occurredAt;
        this.userId = userId;
        this.documentId = documentId;
        this.action = action;
    }

    public Id getId() {
        return id;
    }

    public OffsetDateTime getOccurredAt() {
        return occurredAt;
    }

    public String getUserId() {
        return userId;
    }

    public String getDocumentId() {
        return documentId;
    }

    public String getAction() {
        return action;
    }
}
