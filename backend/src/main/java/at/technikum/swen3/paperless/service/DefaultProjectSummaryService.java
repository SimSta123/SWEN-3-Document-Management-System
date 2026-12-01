package at.technikum.swen3.paperless.service;

import static at.technikum.swen3.paperless.auth.LibraryUser.currentId;

import at.technikum.swen3.paperless.model.DocumentEntity;
import at.technikum.swen3.paperless.model.ProjectEntity;
import at.technikum.swen3.paperless.model.ProjectSummaryStatus;
import at.technikum.swen3.paperless.rabbitMQ.SummaryResultListener;
import at.technikum.swen3.paperless.repository.DocumentRepository;
import at.technikum.swen3.paperless.repository.ProjectRepository;
import at.technikum.swen3.paperless.service.exception.InvalidInputException;
import at.technikum.swen3.paperless.service.exception.NotFoundException;
import at.technikum.swen3.paperless.service.model.SummaryState;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import at.technikum.swen3.paperless.rabbitMQ.ProjectSummaryRequest;
import at.technikum.swen3.paperless.rabbitMQ.ProjectSummaryRequestPublisher;

import java.util.List;
import java.util.UUID;

@Service
public class DefaultProjectSummaryService implements ProjectSummaryService {

    private final ProjectRepository projects;
    private final DocumentRepository documents;
    private final ProjectSummaryRequestPublisher publisher;

    public DefaultProjectSummaryService(ProjectRepository projects, DocumentRepository documents, ProjectSummaryRequestPublisher publisher) {
        this.projects = projects;
        this.documents = documents;
        this.publisher = publisher;
    }

    @Override
    @Transactional
    public void startSummary(long projectId) {
        ProjectEntity project = projects.findOwnedForUpdate(projectId, currentId()).orElseThrow(() -> new NotFoundException("Project not found"));

        ProjectSummaryStatus status = project.getSummaryStatus();
        if (status == ProjectSummaryStatus.WAITING || status == ProjectSummaryStatus.QUEUED) {
            return;
        }

        if (findProjectPdfs(projectId).isEmpty()) {
            throw new InvalidInputException("The project has no PDFs");
        }

        project.startSummaryRequest(UUID.randomUUID());
    }

    @Override
    @Transactional
    public void tryQueue(long projectId) {
        ProjectEntity project = projects.findForUpdate(projectId).orElse(null);

        if (project == null || project.getSummaryStatus() != ProjectSummaryStatus.WAITING) {
            return;
        }

        List<DocumentEntity> pdfs = findProjectPdfs(projectId);

        if (pdfs.stream().anyMatch(pdf -> !pdf.hasSummary() && !pdf.isSummaryFailed())) {
            return;
        }

        List<ProjectSummaryRequest.SummarySource> sources = pdfs.stream()
                .filter(DocumentEntity::hasSummary)
                .map(pdf -> new ProjectSummaryRequest.SummarySource(pdf.getTitle(), pdf.getSummary()))
                .toList();
        if (sources.isEmpty()) {
            project.failSummary();
            return;
        }

        project.markSummaryQueued();
        publisher.publish(new ProjectSummaryRequest(projectId, project.getSummaryRequestId(), sources));
    }

    @Override
    @Transactional(readOnly = true)
    public SummaryState getStatus(long projectId) {
        ProjectEntity project = projects.findByIdAndOwnerId(projectId, currentId()).orElseThrow(() -> new NotFoundException("Project not found"));

        return toState(project, findProjectPdfs(projectId));
    }

    private List<DocumentEntity> findProjectPdfs(long projectId) {
        return documents.findByProjectIdOrderByIdAsc(projectId).stream()
                .filter(document -> document.getObjectKey() != null).toList();
    }

    private SummaryState toState(ProjectEntity project, List<DocumentEntity> pdfs) {
        long readyDocuments = pdfs.stream().filter(DocumentEntity::hasSummary).count();

        return new SummaryState(project.getSummaryRequestId(), project.getSummaryStatus(), readyDocuments, pdfs.size(), project.getSummary());
    }

    @Override
    @Transactional
    public void applyResult(SummaryResultListener.ProjectSummaryResult result) {
        ProjectEntity project = projects.findForUpdate(result.projectId()).orElse(null);

        if (project == null
                || project.getSummaryStatus() != ProjectSummaryStatus.QUEUED
                || !result.requestId().equals(project.getSummaryRequestId())) {
            return;
        }

        if (result.summary() != null && !result.summary().isBlank()) {
            project.completeSummary(result.summary().strip());
        } else {
            project.failSummary();
        }
    }
}