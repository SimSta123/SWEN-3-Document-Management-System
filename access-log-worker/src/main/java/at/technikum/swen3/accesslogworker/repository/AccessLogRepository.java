package at.technikum.swen3.accesslogworker.repository;

import java.time.OffsetDateTime;
import at.technikum.swen3.accesslogworker.model.AccessLogEntity;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

// Repository gibt Spring Data den Entity- und ID-Typ vor, ohne CRUD-Methoden zu erben.
public interface AccessLogRepository extends Repository<AccessLogEntity, AccessLogEntity.Id> {

    // Native SQL-Abfrage, damit PostgreSQL ON CONFLICT auswertet.
    // 1 bedeutet eingefügt, 0 bedeutet bereits vorhanden.
    @Modifying
    @Query(value = """
            INSERT INTO access_import.access_logs
                (source, event_id, occurred_at, external_user_id, external_document_id, action)
            VALUES (:source, :eventId, :occurredAt, :userId, :documentId, :action)
            ON CONFLICT (source, event_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("source") String source,
            @Param("eventId") String eventId,
            @Param("occurredAt") OffsetDateTime occurredAt,
            @Param("userId") String userId,
            @Param("documentId") String documentId,
            @Param("action") String action);
}
