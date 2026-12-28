package at.technikum.swen3.accesslogworker.service;

import java.util.List;
import at.technikum.swen3.accesslogworker.model.AccessLogEntity;
import at.technikum.swen3.accesslogworker.repository.AccessLogRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccessLogImportService {
    private final AccessLogRepository repository;

    public AccessLogImportService(AccessLogRepository repository) {
        this.repository = repository;
    }

    // Ein Aufruf entspricht einer Datei. Alle INSERTs gehören zur selben Transaktion.
    @Transactional
    public int saveEntries(List<AccessLogEntity> entries) {
        int inserted = 0;
        for (AccessLogEntity entry : entries) {
            var id = entry.getId();
            inserted += repository.insertIfAbsent(
                    id.source(), id.eventId(), entry.getOccurredAt(),
                    entry.getUserId(), entry.getDocumentId(), entry.getAction());
        }
        return inserted;
    }
}
