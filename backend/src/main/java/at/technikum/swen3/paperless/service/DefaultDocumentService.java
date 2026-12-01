package at.technikum.swen3.paperless.service;

import java.util.UUID;

import static at.technikum.swen3.paperless.auth.LibraryUser.currentId;

import at.technikum.swen3.paperless.model.DocumentEntity;
import at.technikum.swen3.paperless.model.ProjectEntity;
import at.technikum.swen3.paperless.repository.ProjectRepository;
import at.technikum.swen3.paperless.rabbitMQ.DocumentEventPublisher;
import at.technikum.swen3.paperless.repository.DocumentRepository;
import at.technikum.swen3.paperless.service.exception.InvalidInputException;
import at.technikum.swen3.paperless.service.exception.NotFoundException;
import at.technikum.swen3.paperless.service.mapping.ProjectMapper;
import at.technikum.swen3.paperless.service.model.Document;
import at.technikum.swen3.paperless.service.model.DocumentPdf;
import at.technikum.swen3.paperless.storage.DocumentStorage;
import org.slf4j.Logger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class DefaultDocumentService implements DocumentService {
    private final Logger logger;
    private final DocumentRepository documents;
    private final ProjectRepository projects;
    private final ProjectMapper mapper;
    private final DocumentEventPublisher eventPublisher;
    private final DocumentStorage storeDocument;
    private final ElasticsearchClient elasticsearchClient;

    public DefaultDocumentService(DocumentRepository documents, ProjectRepository projects, ProjectMapper mapper,
                                  Logger logger, DocumentEventPublisher eventPublisher, DocumentStorage storeDocument,
                                  ElasticsearchClient elasticsearchClient) {
        this.projects = projects;
        this.documents = documents;
        this.logger = logger;
        this.eventPublisher = eventPublisher;
        this.mapper = mapper;
        this.storeDocument = storeDocument;
        this.elasticsearchClient = elasticsearchClient;
    }

    @Override
    @Transactional
    public Document createDocument(String title) {
        if (title == null || title.isBlank()) {
            logger.debug("Creating document failed, cause: empty title");
            throw new InvalidInputException("Document title must not be blank");
        }

        String cleanTitle = title.strip();

        if (cleanTitle.length() > 255) {
            logger.debug("Creating document failed, cause: title too long");
            throw new InvalidInputException("Document title must not exceed 255 characters");
        }

        DocumentEntity newDocument = documents.save(new DocumentEntity(currentId(), cleanTitle));

        eventPublisher.publishDocumentCreated(newDocument.getId());

        logger.info("Created document {} with id: {}", newDocument.getTitle(), newDocument.getId());

        return mapper.toDocument(newDocument);
    }

    @Override
    @Transactional
    public Document createActualDocument(MultipartFile multipartFile, String title, Long projectId) throws IOException {
        if (multipartFile == null) {
            logger.debug("Creating document failed, cause: empty title");
            throw new InvalidInputException("Document title must not be blank");
        }

        String cleanTitle = title == null ? multipartFile.getOriginalFilename() : title;

        if (cleanTitle == null || cleanTitle.isBlank()) {
            throw new InvalidInputException("Document title must not be blank");
        }

        cleanTitle = cleanTitle.strip();

        if (cleanTitle.length() > 255) {
            logger.debug("Creating document failed, cause: title too long");
            throw new InvalidInputException("Document title must not exceed 255 characters");
        }

        long ownerId = currentId();
        ProjectEntity project = null;
        if (projectId != null) {
            project = projects.findOwnedForUpdate(projectId, ownerId)
                    .orElseThrow(() -> new NotFoundException("Project not found"));
        }

        String key = storeDocument.upload(multipartFile);
        var document = new DocumentEntity(ownerId, cleanTitle, key, multipartFile.getOriginalFilename(),
                "application/pdf", multipartFile.getSize());
        document.assignTo(project);
        DocumentEntity newDocument = documents.save(document);

        eventPublisher.publishDocumentCreatedWKey(newDocument.getId(), key);

        logger.info("Created document {} with id: {} with key: {}", newDocument.getTitle(), newDocument.getId(), key);

        return mapper.toDocument(newDocument);
    }

    @Override
    public List<Document> listAllDocuments() {
        List<Document> documentList = documents.findByOwnerIdOrderByIdAsc(currentId()).stream().map(mapper::toDocument).toList();
        logger.debug("Listed documents: count={}", documentList.size());
        return documentList;
    }

    @Override
    public Document getDocument(Long documentId) {
        Document document = mapper.toDocument(findDocument(documentId));
        logger.debug("Fetched documentId={}", documentId);
        return document;
    }

    @Override
    public DocumentPdf getPdf(Long documentId) throws IOException {
        DocumentEntity document = findDocument(documentId);
        String key = document.getObjectKey();
        if (key == null) {
            throw new NotFoundException("This document has no stored PDF");
        }

        String filename = document.getOriginalFilename();
        if (filename == null || filename.isBlank()) {
            filename = document.getTitle();
        }
        try (var input = storeDocument.download(key)) {
            return new DocumentPdf(filename, input.readAllBytes());
        } catch (SdkException error) {
            if (error instanceof S3Exception storageError && storageError.statusCode() == 404) {
                throw new NotFoundException("The stored PDF could not be found");
            }
            throw new IOException("Could not read the stored PDF", error);
        }
    }

    private DocumentEntity findDocument(Long documentId) {
        if (documentId == null || documentId <= 0) {
            logger.debug("Getting document failed, cause: document id must be positive, got id: {}", documentId);
            throw new InvalidInputException("Document id must be positive");
        }

        return documents.findByIdAndOwnerId(documentId, currentId())
                .orElseThrow(() -> {
                    logger.debug("Getting document failed, cause: document id not found, got id: {}", documentId);
                    return new NotFoundException("Document not found");
                });

    }

    @Override
    @Transactional(rollbackFor = IOException.class)
    public void deleteDocument(Long documentId) throws IOException{
        if (documentId == null || documentId <= 0) {
            throw new InvalidInputException("Document id must be positive");
        }
        DocumentEntity document = documents.findOwnedForDeletion(documentId, currentId())
                .orElseThrow(() -> new NotFoundException("Document not found"));

        String key = document.getObjectKey();

        if (key != null) {
            storeDocument.delete(key);
        }

        elasticsearchClient.delete(documentId);

        documents.delete(document);
    }

    @Override
    public List<Document> searchDocuments(String term) throws IOException {
        if (term == null || term.isBlank()) {
            return listAllDocuments();
        }

        List<Long> ownedIds = documents.findIdsByOwner(currentId());
        if (ownedIds.isEmpty()) {
            return List.of();
        }
        List<Long> matchingIds = elasticsearchClient.search(term, ownedIds);

        if (matchingIds.isEmpty()) {
            return List.of();
        }

        var documentsById = documents.findByIdInAndOwnerId(matchingIds, currentId())
                .stream()
                .collect(Collectors.toMap(
                        DocumentEntity::getId,
                        mapper::toDocument
                ));

        return matchingIds.stream()
                .map(documentsById::get)
                .filter(Objects::nonNull)
                .toList();
    }

    @Transactional
    @Override
    public Document regenerateSummary(long documentId) throws IOException {
        var document = documents.findOwnedForDeletion(documentId, currentId())
                .orElseThrow(() -> new NotFoundException("Document not found"));
        if (document.isSummaryPending()) return mapper.toDocument(document);
        if (!document.isRegeneratable()) {
            throw new InvalidInputException("A saved OCR result is required to regenerate the summary.");
        }
        String text = elasticsearchClient.readOcrText(documentId);
        if (text == null || text.isBlank()) {
            throw new InvalidInputException("No readable OCR text is available for this PDF.");
        }
        var requestId = document.beginRegeneration();
        eventPublisher.requestSummary(documentId, text, requestId);
        return mapper.toDocument(document);
    }

    @Transactional
    @Override
    public void applySummary(long documentId, UUID requestId, String summary) {
        documents.findForDeletion(documentId).ifPresent(document -> document.applySummary(requestId, summary));
    }
}
