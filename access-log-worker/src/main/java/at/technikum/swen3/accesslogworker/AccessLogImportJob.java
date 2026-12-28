package at.technikum.swen3.accesslogworker;

import at.technikum.swen3.accesslogworker.service.AccessLogImportService;
import at.technikum.swen3.accesslogworker.xml.AccessLogXmlReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class AccessLogImportJob {
    private static final Logger LOG = LoggerFactory.getLogger(AccessLogImportJob.class);

    private final AccessLogXmlReader xmlReader;
    private final AccessLogImportService importService;
    private final Path inputDir;
    private final Path archiveDir;
    private final String filenamePattern;

    /**
     * @param xmlReader liest und prüft die Zugriffseinträge einer XML-Datei
     * @param importService speichert die Einträge einer Datei in einer Transaktion
     * @param inputDir ist der Ordner, in dem der Job nach XML-Dateien sucht
     * @param archiveDir ist der Zielordner für verarbeitete Dateien
     * @param filenamePattern filtert Dateinamen, zum Beispiel access-*.xml
     */
    public AccessLogImportJob(
            AccessLogXmlReader xmlReader,
            AccessLogImportService importService,
            @Value("${access-log.input-dir}") String inputDir,
            @Value("${access-log.archive-dir}") String archiveDir,
            @Value("${access-log.filename-pattern}") String filenamePattern) {
        this.xmlReader = xmlReader;
        this.importService = importService;
        this.inputDir = Path.of(inputDir);
        this.archiveDir = Path.of(archiveDir);
        this.filenamePattern = filenamePattern;
    }

    // Spring liest Zeitpunkt und Zeitzone aus der Konfiguration.
    @Scheduled(cron = "${access-log.cron}", zone = "${access-log.zone}")
    public void runImport() throws IOException {
        // Legt fehlende Ordner beim ersten Lauf an.
        Files.createDirectories(inputDir);
        Files.createDirectories(archiveDir);

        // Sucht im Eingangsordner nach Dateien mit passendem Namen.
        try (var files = Files.newDirectoryStream(inputDir, filenamePattern)) {
            for (Path file : files) {
                // Symbolische Links werden übersprungen.
                if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    importFile(file);
                }
            }
        }
    }

    private void importFile(Path file) {
        try {
            // Liest und prüft die komplette Datei vor der Transaktion.
            var entries = xmlReader.readEntries(file);
            int inserted = importService.saveEntries(entries);

            // Erst nach dem Commit archivieren. Die UUID verhindert Namenskollisionen.
            Path archivedFile = archiveDir.resolve(UUID.randomUUID() + "-" + file.getFileName());
            Files.move(file, archivedFile);
            LOG.info("Datei {} archiviert. {} neu, {} bereits vorhanden.",
                    file.getFileName(), inserted, entries.size() - inserted);
        } catch (IOException | RuntimeException e) {
            // Der Import kann mit der nächsten Datei fortfahren.
            LOG.error("Verarbeitung von {} fehlgeschlagen", file.getFileName(), e);
        }
    }
}
