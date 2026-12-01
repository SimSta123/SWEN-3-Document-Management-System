package at.technikum.swen3.paperless.model;

import org.hibernate.annotations.DynamicUpdate;
import java.util.UUID;
import java.util.Objects;

import jakarta.persistence.*;
import org.jspecify.annotations.Nullable;

@DynamicUpdate
@Entity
@Table(name = "documents")
public class DocumentEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_id", updatable = false)
    private Long ownerId;

    @Column(nullable = false, length = 255)
    private String title;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_id")
    private ProjectEntity project;

    @Column(name = "object_key", length = 512)
    private String objectKey;

    @Column(name = "original_filename", length = 255)
    private String originalFilename;

    @Column(name = "content_type", length = 100)
    private String contentType;

    @Column(name = "size_bytes")
    private Long sizeBytes;

    @Column(name = "summary", columnDefinition = "TEXT")
    private String summary;

    @Column(name = "summary_failed", nullable = false)
    private boolean summaryFailed;

    @Column(name = "extraction_stage", nullable = false, length = 24)
    private String extractionStage = "QUEUED";

    @Column(name = "summary_request_id")
    private UUID summaryRequestId;

    @Column(name = "summary_pending", nullable = false)
    private boolean summaryPending;

    protected DocumentEntity() {}

    public DocumentEntity(long ownerId, String title) {
        this.ownerId = ownerId;
        this.title = title;
    }

    //Titel = Name des Documents
    //Key = Key in RustFS für das Doku
    public DocumentEntity(long ownerId, String title, String key, @Nullable String originalFilename, String contentType, long size) {
        this.ownerId = ownerId;
        this.title = title;
        this.objectKey = key;
        this.originalFilename = originalFilename;
        this.contentType = contentType;
        this.sizeBytes = size;
    }

    public Long getId() { return id; }
    public String getTitle() { return title; }
    public String getObjectKey() { return objectKey; }
    public String getOriginalFilename() { return originalFilename; }
    public ProjectEntity getProject() { return project; }

    public void assignTo(ProjectEntity project) {
        this.project = project;
    }

    public String getSummary() { return summary; }

    public boolean hasSummary() {
        return summary != null && !summary.isBlank();
    }

    public boolean isSummaryFailed() { return summaryFailed; }

    public void setSummary(String summary) {
        this.summary = summary;
        this.summaryFailed = false;
    }

    public String getProcessingStatus() {
        if (objectKey == null) return null;
        return switch (extractionStage) {
            case "OCR_FAILED", "INDEX_FAILED", "NO_TEXT" -> extractionStage;
            case "QUEUED", "OCR" -> extractionStage;
            case "EXTRACTED" -> hasSummary() || summaryFailed ? "INDEXING" : "SUMMARIZING";
            case "INDEXED" -> {
                if (summaryFailed) yield "SUMMARY_FAILED";
                yield hasSummary() && !summaryPending ? "READY" : "SUMMARIZING";
            }
            default -> "UNKNOWN";
        };
    }

    public boolean isSummaryPending() { return summaryPending; }

    public boolean isRegeneratable() {
        return objectKey != null && !summaryPending && ("UNKNOWN".equals(extractionStage)
                || ("INDEXED".equals(extractionStage) && (hasSummary() || summaryFailed)));
    }

    public UUID beginRegeneration() {
        // Finding the saved OCR text also confirms indexing for pre-tracking PDFs.
        extractionStage = "INDEXED";
        summaryRequestId = UUID.randomUUID();
        summaryPending = true;
        summaryFailed = false;
        return summaryRequestId;
    }

    public void applySummary(UUID requestId, String text) {
        if (!Objects.equals(requestId, summaryRequestId)) return;
        // A completed replacement and an existing first-run summary both survive redelivery.
        if (requestId != null ? !summaryPending : hasSummary()) return;
        summaryPending = false;
        summaryFailed = text == null;
        if (text != null) setSummary(text.strip());
    }
}
