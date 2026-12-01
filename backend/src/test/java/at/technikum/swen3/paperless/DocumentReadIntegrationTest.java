package at.technikum.swen3.paperless;

import at.technikum.swen3.paperless.rabbitMQ.SummaryResultListener;
import at.technikum.swen3.paperless.repository.DocumentRepository;
import at.technikum.swen3.paperless.repository.ProjectRepository;
import at.technikum.swen3.paperless.service.DocumentService;
import at.technikum.swen3.paperless.service.ProjectService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ContentDisposition;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.CookieManager;
import java.net.CookiePolicy;
import at.technikum.swen3.paperless.auth.LibraryUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.junit.jupiter.api.AfterEach;
import tools.jackson.databind.json.JsonMapper;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.io.ByteArrayOutputStream;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.mockito.ArgumentCaptor;

import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

// Check controller, service, mapper and persistence together using real HTTP.
// https://docs.spring.io/spring-boot/reference/testing/spring-boot-applications.html
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class DocumentReadIntegrationTest {
    @MockitoBean
    private software.amazon.awssdk.services.s3.S3Client s3;

    @LocalServerPort private int port;
    @Autowired private ProjectService service;
    @Autowired private DocumentService docService;
    @Autowired private DocumentRepository documents;
    @Autowired private ProjectRepository projects;
    @Autowired private SummaryResultListener summaryResults;

    @Autowired private JdbcTemplate db;
    private HttpClient client;
    private String csrf;
    private static final String TEST_PASSWORD = "Example8";

    private void newBrowser() {
        client = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
    }

    private void refreshCsrf() throws Exception {
        csrf = JsonMapper.builder().build().readTree(request("GET", "/auth/csrf", null).body()).get("token").asString();
    }

    private void registerAndLogin(String name) throws Exception {
        refreshCsrf();
        assertThat(request("POST", "/auth/register", "{\"username\":\"" + name + "\",\"password\":\"" + TEST_PASSWORD + "\"}").statusCode()).isEqualTo(201);
        var login = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/auth/login"))
                .header("Content-Type", "application/x-www-form-urlencoded").header("X-CSRF-TOKEN", csrf)
                .POST(HttpRequest.BodyPublishers.ofString("username=" + name + "&password=" + TEST_PASSWORD)).build();
        assertThat(client.send(login, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(204);
        refreshCsrf();
    }

    @AfterEach
    void closeSession() {
        SecurityContextHolder.clearContext();
        client.close();
    }

    @BeforeEach
    void clearRecords() throws Exception {
        documents.deleteAll();
        projects.deleteAllInBatch();
        db.update("DELETE FROM accounts");
        newBrowser();
        registerAndLogin("reviewer");
        long owner = db.queryForObject("SELECT id FROM accounts WHERE username = 'reviewer'", Long.class);
        AccountServiceTestSupport.authenticate(new LibraryUser(owner, "reviewer", ""));
    }

    @MockitoBean
    private RabbitTemplate rabbit;

    @MockitoBean
    private at.technikum.swen3.paperless.service.ElasticsearchClient elasticsearch;

    @Test
    void registrationRejectsShortOrIncompletePasswords() throws Exception {
        for (String password : new String[]{"Short1x", "lowercase1", "UPPERCASE1", "MixedCase"}) {
            var body = "{\"username\":\"new-user\",\"password\":\"" + password + "\"}";
            assertThat(request("POST", "/auth/register", body).statusCode()).isEqualTo(400);
        }
    }

    @Test
    void deletingPdfRemovesMetadataOriginalAndSearchEntry() throws Exception {
        upload(PDF_HEADER, "Delete me");
        var document = documents.findAll().getFirst();
        assertThat(request("DELETE", "/documents/" + document.getId(), null).statusCode()).isEqualTo(204);
        assertThat(documents.existsById(document.getId())).isFalse();
        verify(s3).deleteObject(any(software.amazon.awssdk.services.s3.model.DeleteObjectRequest.class));
        verify(elasticsearch).delete(document.getId());
        assertThat(request("GET", "/documents/" + document.getId(), null).statusCode()).isEqualTo(404);
    }

    @Test
    void failedExternalDeletionKeepsMetadataAndCanBeRetried() throws Exception {
        var document = docService.createDocument("Retry deletion");
        doThrow(new java.io.IOException("Elasticsearch unavailable")).when(elasticsearch).delete(document.id());
        assertThat(request("DELETE", "/documents/" + document.id(), null).statusCode()).isEqualTo(503);
        assertThat(documents.existsById(document.id())).isTrue();
        doNothing().when(elasticsearch).delete(document.id());
        assertThat(request("DELETE", "/documents/" + document.id(), null).statusCode()).isEqualTo(204);
        assertThat(documents.existsById(document.id())).isFalse();
    }

    @Test
    void deletionValidatesIdAndPreservesNotFoundResponse() throws Exception {
        assertThat(request("DELETE", "/documents/0", null).statusCode()).isEqualTo(400);
        assertThat(request("DELETE", "/documents/9223372036854775807", null).statusCode()).isEqualTo(404);
    }

    private HttpResponse<String> request(String method, String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .header("X-CSRF-TOKEN", csrf == null ? "" : csrf)
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void listIncludesAssignedAndUnassignedDocuments() throws Exception {
        var unassigned = docService.createDocument("Unassigned notes");
        var assigned = docService.createDocument("Project notes");
        var project = service.createProject("University", "");
        service.assignDocument(project.id(), assigned.id());
        var response = request("GET", "/documents", null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains(
                "{\"id\":" + unassigned.id() + ",\"title\":\"Unassigned notes\",\"projectId\":null,\"summary\":null}",
                "{\"id\":" + assigned.id() + ",\"title\":\"Project notes\",\"projectId\":" + project.id()
                        + ",\"summary\":null}");
    }

    @Test
    void unassigningDocumentPreservesItsSummaryAndProject() throws Exception {
        var document = docService.createDocument("Project notes");
        var project = service.createProject("University", "");
        service.assignDocument(project.id(), document.id());
        docService.applySummary(document.id(), null, "A saved summary.");
        String path = "/documents/" + document.id() + "/project";

        assertThat(request("DELETE", path, null).statusCode()).isEqualTo(204);
        assertThat(request("DELETE", path, null).statusCode()).isEqualTo(204);
        var response = request("GET", "/documents/" + document.id(), null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains(
                "\"title\":\"Project notes\"", "\"projectId\":null", "\"summary\":\"A saved summary.\"");
        assertThat(projects.existsById(project.id())).isTrue();
        assertThat(request("DELETE", "/documents/0/project", null).statusCode()).isEqualTo(400);
        assertThat(request("DELETE", "/documents/9223372036854775807/project", null).statusCode())
                .isEqualTo(404);
    }

    @Test
    void movingBranchesEnforcesTwoSubprojectLevelsAndRejectsCycles() throws Exception {
        var root = service.createProject("University", "");
        var other = service.createProject("Archive", "");
        var semester = service.createProject("Semester", "", root.id());
        var course = service.createProject("Course", "", semester.id());
        String path = "/projects/" + semester.id() + "/parent";
        assertThat(request("POST", "/projects", "{\"name\":\"Too deep\",\"parentId\":" + course.id() + "}")
                .statusCode()).isEqualTo(400);
        assertThat(request("PUT", path + "/" + course.id(), null).statusCode()).isEqualTo(400);
        assertThat(request("PUT", path + "/" + semester.id(), null).statusCode()).isEqualTo(400);
        assertThat(request("PUT", "/projects/" + root.id() + "/parent/" + other.id(), null).statusCode()).isEqualTo(400);
        assertThat(projects.findById(root.id()).orElseThrow().getParentId()).isNull();
        assertThat(request("DELETE", path, null).statusCode()).isEqualTo(200);
        assertThat(projects.findById(semester.id()).orElseThrow().getParentId()).isNull();
        assertThat(request("PUT", path + "/" + other.id(), null).statusCode()).isEqualTo(200);
        assertThat(projects.findById(semester.id()).orElseThrow().getParentId()).isEqualTo(other.id());
        assertThat(projects.findById(course.id()).orElseThrow().getParentId()).isEqualTo(semester.id());
    }

    @Test
    void deletingParentPromotesOnlyItsChildrenAndUnassignsOnlyItsOwnDocuments() throws Exception {
        var root = service.createProject("University", "");
        var created = request("POST", "/projects", "{\"name\":\"Semester\",\"parentId\":" + root.id() + "}");
        assertThat(created.statusCode()).isEqualTo(201);
        var semester = JsonMapper.builder().build().readTree(created.body());
        assertThat(semester.get("parentId").asLong()).isEqualTo(root.id());
        long semesterId = semester.get("id").asLong();
        var course = service.createProject("Course", "", semesterId);
        long directPdf = addPdfToProject(semesterId, "Semester notes");
        long nestedPdf = addPdfToProject(course.id(), "Course notes");
        assertThat(request("GET", "/projects/" + root.id() + "/documents", null).body()).isEqualTo("[]");
        assertThat(request("GET", "/projects/" + root.id() + "/summary", null).body()).contains("\"totalDocuments\":0");
        assertThat(request("DELETE", "/projects/" + semesterId, null).statusCode()).isEqualTo(204);
        assertThat(projects.findById(course.id()).orElseThrow().getParentId()).isEqualTo(root.id());
        assertThat(request("GET", "/documents/" + directPdf, null).body()).contains("\"projectId\":null");
        assertThat(request("DELETE", "/projects/" + root.id(), null).statusCode()).isEqualTo(204);
        assertThat(projects.findById(course.id()).orElseThrow().getParentId()).isNull();
        assertThat(request("GET", "/documents/" + nestedPdf, null).body()).contains("\"projectId\":" + course.id());
    }

    @Test
    void emptyLibraryReturnsEmptyArray() throws Exception {
        var response = request("GET", "/documents", null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("[]");
    }

    @Test
    void detailReturnsSelectedRecordWithProjectAndSummary() throws Exception {
        var document = docService.createDocument("Selected document");
        var project = service.createProject("Course", "");
        service.assignDocument(project.id(), document.id());
        String summary = "Notes from the course. ".repeat(12) + "Final remarks.";
        docService.applySummary(document.id(), null, summary);
        var response = request("GET", "/documents/" + document.id(), null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"id\":" + document.id()
                + ",\"title\":\"Selected document\",\"projectId\":" + project.id()
                + ",\"summary\":\"" + summary + "\"}");
    }

    @Test
    void missingDocumentReturnsNotFound() throws Exception {
        assertThat(request("GET", "/documents/9223372036854775807", null).statusCode()).isEqualTo(404);
    }

    @Test
    void existingTitleCreationStillWorksAndRejectsBlankTitles() throws Exception {
        var created = request("POST", "/documents", "{\"title\":\"  Sprint 2 notes  \"}");
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(created.body()).contains("\"title\":\"Sprint 2 notes\"", "\"projectId\":null");
        assertThat(request("GET", "/documents", null).body()).contains("\"title\":\"Sprint 2 notes\"");
        assertThat(request("POST", "/documents", "{\"title\":\" \"}").statusCode()).isEqualTo(400);
    }

    private HttpResponse<String> upload(byte[] file, String title) throws Exception {
        return upload(file, title, null);
    }

    private HttpResponse<String> upload(byte[] file, String title, Long projectId) throws Exception {
        String boundary = "swen3-upload-test-boundary";
        var body = new ByteArrayOutputStream();
        if (file != null) {
            body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"notes.pdf\""
                    + "\r\nContent-Type: application/pdf\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            body.writeBytes(file);
            body.writeBytes("\r\n".getBytes(StandardCharsets.UTF_8));
        }
        if (projectId != null) {
            body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"projectId\"\r\n\r\n"
                    + projectId + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        if (title != null) {
            body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"title\"\r\n\r\n"
                    + title + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        body.writeBytes(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/documents"))
                .timeout(Duration.ofSeconds(10))
                .header("X-CSRF-TOKEN", csrf)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void failedFileDoesNotPreventTheNextSummaryFromBeingSavedAndUsed() throws Exception {
        var project = service.createProject("Two PDFs", "");
        long failedId = addPdfToProject(project.id(), "First PDF");
        long nextId = addPdfToProject(project.id(), "Second PDF");
        String path = "/projects/" + project.id() + "/summary";

        assertThat(request("POST", path, null).body()).contains("\"status\":\"WAITING\"");
        receiveSummaryResult("{\"documentId\":" + failedId + ",\"failed\":true}");
        assertThat(documents.findById(failedId).orElseThrow().isSummaryFailed()).isTrue();
        assertThat(request("GET", path, null).body()).contains("\"status\":\"WAITING\"");

        receiveSummaryResult("{\"documentId\":" + nextId + ",\"summary\":\"Second PDF summary\"}");

        assertThat(documents.findById(nextId).orElseThrow().getSummary()).isEqualTo("Second PDF summary");
        assertThat(request("GET", path, null).body())
                .contains("\"status\":\"QUEUED\"", "\"readyDocuments\":1", "\"totalDocuments\":2");
        var published = ArgumentCaptor.forClass(Message.class);
        verify(rabbit).send(eq(""), eq("project.summary.requested"), published.capture());
        assertThat(new String(published.getValue().getBody(), StandardCharsets.UTF_8))
                .contains("Second PDF summary").doesNotContain("First PDF");

        var requestId = projects.findById(project.id()).orElseThrow().getSummaryRequestId();
        String projectResult = "{\"projectId\":" + project.id() + ",\"requestId\":\"" + requestId
                + "\",\"summary\":\"Project description\"}";
        summaryResults.receiveProjectSummary(new Message(projectResult.getBytes(StandardCharsets.UTF_8)));
        assertThat(request("GET", path, null).body())
                .contains("\"status\":\"COMPLETED\"", "\"summary\":\"Project description\"");
    }

    @Test
    void projectWithOnlyFailedFilesCanRetryAndLateFailuresKeepSavedSummaries() throws Exception {
        var project = service.createProject("One PDF", "");
        long documentId = addPdfToProject(project.id(), "Retry PDF");
        String path = "/projects/" + project.id() + "/summary";

        assertThat(request("POST", path, null).body()).contains("\"status\":\"WAITING\"");
        String failure = "{\"documentId\":" + documentId + ",\"failed\":true}";
        receiveSummaryResult(failure);
        assertThat(request("GET", path, null).body()).contains("\"status\":\"FAILED\"");

        receiveSummaryResult("{\"documentId\":" + documentId + ",\"summary\":\"Recovered summary\"}");
        receiveSummaryResult(failure);

        var saved = documents.findById(documentId).orElseThrow();
        assertThat(saved.getSummary()).isEqualTo("Recovered summary");
        assertThat(saved.isSummaryFailed()).isFalse();
        assertThat(request("POST", path, null).body()).contains("\"status\":\"QUEUED\"");
    }

    private long addPdfToProject(long projectId, String title) throws Exception {
        assertThat(upload(PDF_HEADER, title).statusCode()).isEqualTo(201);
        long id = documents.findAll().stream().filter(file -> file.getTitle().equals(title))
                .findFirst().orElseThrow().getId();
        service.assignDocument(projectId, id);
        return id;
    }

    private void receiveSummaryResult(String json) {
        summaryResults.receive(new Message(json.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void accountsIsolateContentAndMutationsAcrossSessions() throws Exception {
        var privateDocument = docService.createDocument("Private file");
        var privateProject = service.createProject("Private folder", "");
        service.assignDocument(privateProject.id(), privateDocument.id());
        String file = "/documents/" + privateDocument.id();
        String folder = "/projects/" + privateProject.id();
        assertThat(request("POST", "/auth/logout", null).statusCode()).isEqualTo(204);
        assertThat(request("GET", file, null).statusCode()).isEqualTo(401);
        client.close();
        newBrowser();
        registerAndLogin("second");
        assertThat(request("GET", "/documents", null).body()).isEqualTo("[]");
        assertThat(request("GET", "/projects", null).body()).isEqualTo("[]");
        for (String endpoint : new String[]{file, file + "/pdf", folder + "/documents", folder + "/summary"}) {
            assertThat(request("GET", endpoint, null).statusCode()).isEqualTo(404);
        }
        assertThat(request("POST", folder + "/summary", null).statusCode()).isEqualTo(404);
        assertThat(request("POST", file + "/summary", null).statusCode()).isEqualTo(404);
        verify(elasticsearch, never()).readOcrText(privateDocument.id());
        assertThat(request("DELETE", file + "/project", null).statusCode()).isEqualTo(404);
        assertThat(request("DELETE", file, null).statusCode()).isEqualTo(404);
        assertThat(request("DELETE", folder, null).statusCode()).isEqualTo(404);
        var json = JsonMapper.builder().build();
        var ownProject = json.readTree(request("POST", "/projects", "{\"name\":\"Second folder\",\"description\":\"\"}").body()).get("id").asLong();
        var ownDocument = json.readTree(request("POST", "/documents", "{\"title\":\"Second file\"}").body()).get("id").asLong();
        assertThat(request("PUT", "/projects/" + ownProject + file, null).statusCode()).isEqualTo(404);
        assertThat(request("PUT", folder + "/documents/" + ownDocument, null).statusCode()).isEqualTo(404);
        assertThat(request("PUT", "/projects/" + ownProject + "/parent/" + privateProject.id(), null).statusCode()).isEqualTo(404);
        assertThat(request("DELETE", folder + "/parent", null).statusCode()).isEqualTo(404);
        assertThat(request("POST", "/projects", "{\"name\":\"Foreign parent\",\"parentId\":" + privateProject.id() + "}")
                .statusCode()).isEqualTo(404);
        when(elasticsearch.search("file", java.util.List.of(ownDocument)))
                .thenReturn(java.util.List.of(privateDocument.id(), ownDocument));
        assertThat(request("GET", "/documents?search=file", null).body()).contains("Second file").doesNotContain("Private file");
        csrf = "invalid";
        assertThat(request("DELETE", "/documents/" + ownDocument, null).statusCode()).isEqualTo(403);
        assertThat(documents.count()).isEqualTo(2);
    }

    @Test
    void projectUploadsAreImmediatelyAssignedAndIndependent() throws Exception {
        var project = service.createProject("Course", "");
        assertThat(upload(PDF_HEADER, "First", project.id()).body()).contains("\"projectId\":" + project.id());
        assertThat(upload(new byte[0], "Invalid", project.id()).statusCode()).isEqualTo(400);
        assertThat(upload(PDF_HEADER, "Second", project.id()).statusCode()).isEqualTo(201);
        assertThat(upload(PDF_HEADER, "Loose", null).body()).contains("\"projectId\":null");
        assertThat(request("GET", "/projects/" + project.id() + "/documents", null).body())
                .contains("First", "Second").doesNotContain("Invalid", "Loose");
        assertThat(request("GET", "/documents", null).body()).contains("First", "Second", "Loose");
    }

    @Test
    void rejectsAnotherAccountsUploadDestinationBeforeStoringAnything() throws Exception {
        var project = service.createProject("Private", "");
        registerAndLogin("another");
        assertThat(upload(PDF_HEADER, "Foreign", project.id()).statusCode()).isEqualTo(404);
        assertThat(upload(PDF_HEADER, "Missing", Long.MAX_VALUE).statusCode()).isEqualTo(404);
        assertThat(documents.count()).isZero();
        verify(s3, never()).putObject(any(software.amazon.awssdk.services.s3.model.PutObjectRequest.class),
                any(java.nio.file.Path.class));
    }

    @Test
    void replacementUsesIndexedTextAndOnlyAcceptsThePendingRequest() throws Exception {
        var uploaded = upload(PDF_HEADER, "Regenerate");
        assertThat(uploaded.body()).contains("\"processingStatus\":\"QUEUED\"");
        long id = documents.findAll().getFirst().getId();
        String path = "/documents/" + id;
        docService.applySummary(id, null, "Original");
        db.update("UPDATE documents SET extraction_stage='EXTRACTED' WHERE id=?", id);
        assertThat(request("GET", path, null).body()).contains("INDEXING");
        db.update("UPDATE documents SET extraction_stage='INDEXED' WHERE id=?", id);
        assertThat(request("GET", path, null).body()).contains("READY");
        when(elasticsearch.readOcrText(id)).thenReturn("Saved OCR");
        assertThat(request("POST", path + "/summary", null).body()).contains("SUMMARIZING", "Original");
        assertThat(request("POST", path + "/summary", null).statusCode()).isEqualTo(202);
        var message = ArgumentCaptor.forClass(Message.class);
        verify(rabbit).send(eq(""), eq("document.genai.requested"), message.capture());
        var job = JsonMapper.builder().build().readTree(message.getValue().getBody());
        assertThat(job.get("text").asString()).isEqualTo("Saved OCR");
        var first = java.util.UUID.fromString(job.get("requestId").asString());
        receiveSummaryResult("{\"documentId\":" + id + ",\"requestId\":\"" + first + "\",\"failed\":true}");
        assertThat(request("GET", path, null).body()).contains("SUMMARY_FAILED", "Original");
        request("POST", path + "/summary", null);
        var second = db.queryForObject("SELECT summary_request_id FROM documents WHERE id=?", java.util.UUID.class, id);
        docService.applySummary(id, first, "Stale");
        docService.applySummary(id, null, "Redelivered initial summary");
        assertThat(request("GET", path, null).body()).contains("Original", "SUMMARIZING");
        docService.applySummary(id, second, "Replacement");
        docService.applySummary(id, second, null);
        assertThat(request("GET", "/documents", null).body()).contains("Replacement", "READY").doesNotContain("Original");
    }

    private static final byte[] PDF_HEADER = "%PDF-1.4\n".getBytes(StandardCharsets.US_ASCII);

    @Test
    void storedPdfIsAvailableInlineWithItsOriginalFilename() throws Exception {
        assertThat(upload(PDF_HEADER, "A different title").statusCode()).isEqualTo(201);
        var document = documents.findAll().getFirst();
        when(s3.getObject(any(GetObjectRequest.class))).thenAnswer(invocation ->
                new ResponseInputStream<>(GetObjectResponse.builder().build(), new ByteArrayInputStream(PDF_HEADER)));

        assertThat(request("GET", "/documents/" + document.getId(), null).body()).contains("\"hasPdf\":true");
        String path = "/documents/" + document.getId() + "/pdf";
        var response = request("GET", path, null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).contains("application/pdf");
        var disposition = ContentDisposition.parse(response.headers().firstValue("Content-Disposition").orElseThrow());
        assertThat(disposition.isInline()).isTrue();
        assertThat(disposition.getFilename()).isEqualTo("notes.pdf");
        assertThat(response.body()).isEqualTo(new String(PDF_HEADER, StandardCharsets.US_ASCII));
        verify(s3).getObject(argThat((GetObjectRequest request) -> request.key().equals(document.getObjectKey())));

        var rangeRequest = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10)).header("Range", "bytes=0-4").build();
        var range = client.send(rangeRequest, HttpResponse.BodyHandlers.ofString());
        assertThat(range.statusCode()).isEqualTo(206);
        assertThat(range.body()).isEqualTo("%PDF-");
    }

    @Test
    void openingPdfHandlesLegacyAndMissingFiles() throws Exception {
        var legacy = docService.createDocument("Title only");
        assertThat(request("GET", "/documents/" + legacy.id() + "/pdf", null).statusCode()).isEqualTo(404);
        assertThat(request("GET", "/documents/0/pdf", null).statusCode()).isEqualTo(400);
        assertThat(request("GET", "/documents/9223372036854775807/pdf", null).statusCode()).isEqualTo(404);
        verify(s3, never()).getObject(any(GetObjectRequest.class));

        assertThat(upload(PDF_HEADER, null).statusCode()).isEqualTo(201);
        var uploaded = documents.findAll().stream().filter(doc -> doc.getObjectKey() != null).findFirst().orElseThrow();
        String path = "/documents/" + uploaded.getId() + "/pdf";
        when(s3.getObject(any(GetObjectRequest.class))).thenThrow(S3Exception.builder().statusCode(404).build());
        assertThat(request("GET", path, null).statusCode()).isEqualTo(404);
        doThrow(S3Exception.builder().statusCode(503).build()).when(s3).getObject(any(GetObjectRequest.class));
        assertThat(request("GET", path, null).statusCode()).isEqualTo(503);
    }

    @Test
    void pdfUploadCreatesRecordUsingFilenameAndPublishesMessage() throws Exception {
        var response = upload(PDF_HEADER, null);
        assertThat(response.statusCode()).isEqualTo(201);
        var saved = documents.findAll();
        assertThat(saved).hasSize(1);
        assertThat(saved.getFirst().getTitle()).isEqualTo("notes.pdf");
        assertThat(response.body()).contains("\"id\":" + saved.getFirst().getId(), "\"title\":\"notes.pdf\"");
        assertThat(saved.getFirst().getObjectKey()).startsWith("documents/").endsWith(".pdf");
        verify(rabbit).convertAndSend("document.uploaded", "Document created: "
                + saved.getFirst().getId() + " with key: " + saved.getFirst().getObjectKey());
    }

    @Test
    void pdfUploadUsesOptionalTitle() throws Exception {
        var response = upload(PDF_HEADER, "  Course notes  ");
        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(response.body()).contains("\"title\":\"Course notes\"");
        assertThat(documents.findAll().getFirst().getTitle()).isEqualTo("Course notes");
    }

    @Test
    void missingEmptyAndNonPdfFilesAreRejectedWithoutSavingOrPublishing() throws Exception {
        for (byte[] file : new byte[][]{null, new byte[0], "not a PDF".getBytes(StandardCharsets.UTF_8)}) {
            assertThat(upload(file, "Invalid upload").statusCode()).isEqualTo(400);
        }
        assertThat(documents.count()).isZero();
        verify(rabbit, never()).convertAndSend(anyString(), any(Object.class));
    }

    @Test
    void invalidUploadTitlesAreRejectedWithoutSavingOrPublishing() throws Exception {
        assertThat(upload(PDF_HEADER, " ").statusCode()).isEqualTo(400);
        assertThat(upload(PDF_HEADER, "x".repeat(256)).statusCode()).isEqualTo(400);
        assertThat(documents.count()).isZero();
        verify(rabbit, never()).convertAndSend(anyString(), any(Object.class));
    }

    @Test
    void publicationFailureReturnsErrorAndRollsBackDocument() throws Exception {
        doThrow(new AmqpException("private broker details")).when(rabbit).convertAndSend(anyString(), any(Object.class));
        var response = upload(PDF_HEADER, null);
        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.body()).doesNotContain("private broker details");
        assertThat(documents.count()).isZero();
    }
}
