package at.technikum.swen3.paperless.service;

import java.util.UUID;

import at.technikum.swen3.paperless.service.model.Document;
import at.technikum.swen3.paperless.service.model.DocumentPdf;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

public interface DocumentService {
    Document createDocument(String title);
    Document createActualDocument(MultipartFile multipartFile, String title, Long projectId) throws IOException;
    List<Document> listAllDocuments();
    Document getDocument(Long documentId);
    DocumentPdf getPdf(Long documentId) throws IOException;
    void deleteDocument(Long documentId) throws IOException;
    List<Document> searchDocuments(String term) throws IOException;
    Document regenerateSummary(long documentId) throws IOException;
    void applySummary(long documentId, UUID requestId, String summary);
}
