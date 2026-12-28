package at.technikum.swen3.paperless;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;

import java.net.CookieManager;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class DocumentSummaryIT {

    private static final String CSRF_HEADER = "X-CSRF-TOKEN";

    @Test
    void uploadedPdfBecomesSearchableAndHasASavedSummary() {
        try (var client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager())
                .connectTimeout(Duration.ofSeconds(5))
                .build()) {
            var requestFactory = new JdkClientHttpRequestFactory(client);
            requestFactory.setReadTimeout(Duration.ofSeconds(20));

            var api = RestClient.builder()
                    .baseUrl(System.getProperty("paperless.api-url", "http://localhost:8081"))
                    .requestFactory(requestFactory)
                    .build();

            String uploadToken = registerAndLogin(api);
            var upload = new MultipartBodyBuilder();
            upload.part("file", new ClassPathResource("fixtures/greenhouse.pdf"))
                    .contentType(MediaType.APPLICATION_PDF);
            upload.part("title", "Integration test document");

            var response = api.post()
                    .uri("/documents")
                    .header(CSRF_HEADER, uploadToken)
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(upload.build())
                    .retrieve()
                    .toEntity(DocumentResponse.class);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            var uploadedDocument = response.getBody();
            assertThat(uploadedDocument).isNotNull();
            Long documentId = uploadedDocument.id();
            assertThat(documentId).isPositive();

            await("OCR search result for document " + documentId)
                    .pollInterval(Duration.ofSeconds(1))
                    .atMost(Duration.ofSeconds(90))
                    .ignoreException(HttpServerErrorException.ServiceUnavailable.class)
                    .untilAsserted(() -> {
                        var results = api.get()
                                .uri("/documents?search=greenhouse")
                                .retrieve()
                                .body(new ParameterizedTypeReference<List<DocumentResponse>>() {});

                        assertThat(results)
                                .extracting(DocumentResponse::id)
                                .contains(documentId);
                    });

            await("saved summary for document " + documentId)
                    .pollInterval(Duration.ofSeconds(1))
                    .atMost(Duration.ofSeconds(90))
                    .untilAsserted(() -> {
                        var document = api.get()
                                .uri("/documents/{id}", documentId)
                                .retrieve()
                                .body(DocumentResponse.class);

                        assertThat(document).isNotNull();
                        assertThat(document.id()).isEqualTo(documentId);
                        assertThat(document.summary()).isNotBlank();
                    });
        }
    }

    private static String registerAndLogin(RestClient api) {
        var credentials = Map.of(
                "username", "summary-it-" + UUID.randomUUID(),
                "password", "SummaryIT9-" + UUID.randomUUID());
        String csrfToken = csrfToken(api);

        var registration = api.post()
                .uri("/auth/register")
                .header(CSRF_HEADER, csrfToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(credentials)
                .retrieve()
                .toBodilessEntity();
        assertThat(registration.getStatusCode()).as("test account registration").isEqualTo(HttpStatus.CREATED);

        var form = new LinkedMultiValueMap<String, String>();
        credentials.forEach(form::add);
        var login = api.post()
                .uri("/auth/login")
                .header(CSRF_HEADER, csrfToken)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .toBodilessEntity();
        assertThat(login.getStatusCode()).as("test account login").isEqualTo(HttpStatus.NO_CONTENT);

        return csrfToken(api);
    }

    private static String csrfToken(RestClient api) {
        var response = api.get().uri("/auth/csrf").retrieve().body(CsrfResponse.class);
        assertThat(response).isNotNull();
        assertThat(response.token()).isNotBlank();
        return response.token();
    }

    private record CsrfResponse(String token) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record DocumentResponse(Long id, String summary) {}
}
