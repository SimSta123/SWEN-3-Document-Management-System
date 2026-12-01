package at.technikum.swen3.paperless.service;

import static at.technikum.swen3.paperless.auth.LibraryUser.currentId;

import at.technikum.swen3.paperless.model.DocumentEntity;
import at.technikum.swen3.paperless.model.ProjectEntity;
import at.technikum.swen3.paperless.rabbitMQ.DocumentEventPublisher;
import at.technikum.swen3.paperless.repository.DocumentRepository;
import at.technikum.swen3.paperless.repository.ProjectRepository;
import at.technikum.swen3.paperless.service.mapping.ProjectMapper;
import at.technikum.swen3.paperless.service.model.Document;
import at.technikum.swen3.paperless.service.model.Project;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import at.technikum.swen3.paperless.service.exception.InvalidInputException;
import at.technikum.swen3.paperless.service.exception.NotFoundException;
import org.slf4j.Logger;

import java.util.List;

@Service
@Transactional(readOnly = true)
public class DefaultProjectService implements ProjectService {
    private final ProjectRepository projects;
    private final DocumentRepository documents;
    private final ProjectMapper mapper;
    private final Logger logger;

    public DefaultProjectService(ProjectRepository projects, DocumentRepository documents, ProjectMapper mapper, Logger logger, DocumentEventPublisher eventPublisher) {
        this.projects = projects;
        this.documents = documents;
        this.mapper = mapper;
        this.logger = logger;
    }

    @Override
    @Transactional
    public Project createProject(String name, String description) {
        if (name == null || name.isBlank()) {
            logger.debug("Creating project failed, cause: empty name");
            throw new InvalidInputException("Project name must not be blank");
        }

        String cleanName = name.strip();

        if (cleanName.length() > 200) {
            logger.debug("Creating project failed, cause: name too long");
            throw new InvalidInputException("Project name must not exceed 200 characters");
        }

        String cleanDescription = description == null ? "" : description.strip();

        if (cleanDescription.length() > 2000) {
            logger.debug("Creating project failed, cause: description too long, length={}", cleanDescription.length());
            throw new InvalidInputException("Project description must not exceed 2000 characters");
        }

        ProjectEntity newProject = projects.save(new ProjectEntity(currentId(), cleanName, cleanDescription));

        logger.info("Created project :{}, description: {}, id: {}", newProject.getName(), newProject.getDescription(), newProject.getId());

        return mapper.toProject(newProject);
    }

    @Override
    public List<Project> listProjects() {
        List<Project> projectList =  projects.findByOwnerIdOrderByIdAsc(currentId()).stream().map(mapper::toProject).toList();
        logger.debug("Listed projects: count={}", projectList.size());
        return projectList;
    }

    @Override
    @Transactional
    public Document assignDocument(Long projectId, Long documentId) {
        if (projectId == null || projectId <= 0 || documentId == null || documentId <= 0) {
            logger.debug("Assigning document failed, cause: project or document id must be positive, got: projectId: {}, documentId: {}", projectId, documentId);
            throw new InvalidInputException("IDs must be positive");
        }

        ProjectEntity project = projects.findByIdAndOwnerId(projectId, currentId())
                .orElseThrow(() -> {
                    logger.debug("Assigning document failed: projectId={} not found, documentId={}", projectId, documentId);
                    return new NotFoundException("Project not found");
                });
        DocumentEntity document = documents.findByIdAndOwnerId(documentId, currentId())
                .orElseThrow(() ->  {
                    logger.debug("Assigning document failed: documentId={} not found, projectId={}", documentId, projectId);
                    return new NotFoundException("Document not found");
                });
        // Assigning again is safe; assigning to another project moves the document.
        document.assignTo(project);

        DocumentEntity newDocument = documents.save(document);

        logger.info("Assigned documentId={} to projectId={}", newDocument.getId(), projectId);

        return mapper.toDocument(newDocument);

    }

    @Override
    @Transactional
    public void unassignDocument(Long documentId) {
        if (documentId == null || documentId <= 0) {
            throw new InvalidInputException("Document id must be positive");
        }
        if (documents.removeProject(documentId, currentId()) == 0) {
            throw new NotFoundException("Document not found");
        }
        logger.info("Unassigned documentId={}", documentId);
    }

    @Override
    public List<Document> listDocumentsInProject(Long projectId) {
        if (projectId == null || projectId <= 0) {
            logger.debug("listing documents failed, cause: project id must be positive, got={}", projectId);
            throw new InvalidInputException("Project id must be positive");
        }

        if (!projects.existsByIdAndOwnerId(projectId, currentId())) {
            logger.debug("listing documents failed, cause: project not found");
            throw new NotFoundException("Project not found");
        }

        List<Document> documentsList = documents.findByProjectIdOrderByIdAsc(projectId).stream().map(mapper::toDocument).toList();

        logger.debug("Listed documents: count={} for project {}", documentsList.size(), projectId);

        return documentsList;
    }

    @Override
    @Transactional
    public void deleteProject(Long projectId) {
        ProjectEntity project = projects.findByIdAndOwnerId(projectId, currentId()).orElseThrow(() -> new NotFoundException("Project not found"));

        for (DocumentEntity document : documents.findByProjectIdOrderByIdAsc(projectId)) {
            document.assignTo(null);
        }

        projects.delete(project);
    }
}
