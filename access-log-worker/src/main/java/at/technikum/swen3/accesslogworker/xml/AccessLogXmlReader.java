package at.technikum.swen3.accesslogworker.xml;

import at.technikum.swen3.accesslogworker.model.AccessLogEntity;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.springframework.stereotype.Component;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

@Component
public class AccessLogXmlReader {

    /**
     * Liest und validiert eine vollständige XML-Datei.
     *
     * @param file ist der Pfad zur XML-Datei
     * @return die eingelesenen Einträge für den Importservice
     * @throws IOException wenn die Datei oder das XML nicht gelesen werden kann
     * @throws IllegalArgumentException wenn die XML-Struktur oder ein Pflichtfeld fehlt oder falsch platziert ist
     * @throws java.time.format.DateTimeParseException wenn der Zeitstempel ungültig ist
     */
    public List<AccessLogEntity> readEntries(Path file) throws IOException {
        try (var input = Files.newInputStream(file)) {
            var factory = DocumentBuilderFactory.newDefaultInstance();

            // Sperrt DTDs und externe XML-Ressourcen.
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");

            var root = factory.newDocumentBuilder().parse(input).getDocumentElement();
            if (!"accessLog".equals(root.getTagName()) || root.getAttribute("source").isBlank()) {
                throw new IllegalArgumentException("Erwartet: <accessLog source=\"…\">");
            }

            // Das Quellsystem gilt für alle Zugriffe dieser Datei.
            String source = root.getAttribute("source").strip();
            var nodes = root.getElementsByTagName("entry");
            if (nodes.getLength() == 0) {
                throw new IllegalArgumentException("Kein entry vorhanden");
            }

            var entries = new ArrayList<AccessLogEntity>();
            for (int i = 0; i < nodes.getLength(); i++) {
                var entry = (Element) nodes.item(i);
                String id = entry.getAttribute("id").strip();
                if (entry.getParentNode() != root || id.isEmpty()) {
                    throw new IllegalArgumentException("Erwartet: <entry id=\"…\"> in accessLog");
                }

                // Der Zeitstempel braucht einen Offset, etwa Z oder +01:00.
                entries.add(new AccessLogEntity(source, id,
                        OffsetDateTime.parse(requiredText(entry, "timestamp")),
                        requiredText(entry, "userId"), requiredText(entry, "documentId"),
                        requiredText(entry, "action")));
            }
            return entries;
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException("XML konnte nicht gelesen werden: " + file.getFileName(), e);
        }
    }

    private static String requiredText(Element entry, String name) {
        var nodes = entry.getElementsByTagName(name);

        // Ein Pflichtfeld muss genau einmal und direkt unter entry stehen.
        if (nodes.getLength() == 1 && nodes.item(0).getParentNode() == entry) {
            String value = nodes.item(0).getTextContent().strip();
            if (!value.isEmpty()) {
                return value;
            }
        }
        throw new IllegalArgumentException("Erwartet: ein ausgefülltes Feld " + name);
    }
}
