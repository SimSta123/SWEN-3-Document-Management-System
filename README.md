# SWEN3 Document Management System

Software Engineering 3 Labor, WS 2026, Group G

Yann Polini and Simon Stangelberger

[Repository](https://github.com/SimSta123/SWEN-3-Document-Management-System) · [Kanban board](https://github.com/users/YannPolini/projects/4) · [Milestones](https://github.com/SimSta123/SWEN-3-Document-Management-System/milestones)

Paperless is our document management system for SWEN3. Each account has its own PDF library. We can upload several PDFs at once, organise them into projects and subprojects, and search their contents. The app reads each PDF with OCR and generates an AI summary. We can also request a summary for a project.

## Run the project

You need Docker Desktop with Linux containers enabled.

1. Copy `.env.example` to `.env`.
2. Set the database and RabbitMQ passwords, the RustFS access keys, `ELASTIC_PASSWORD`, `KIBANA_PASSWORD` and `OPENAI_API_KEY`. Keep the key in your local `.env`.
3. Start the app from the project folder.

   ```sh
   docker compose up --build --detach --wait
   ```

4. Open [localhost](http://localhost/) and create an account or sign in.

The first build takes a while because it downloads the images and builds the Java applications. The `kibana-setup` container should finish and exit successfully. It only sets up Kibana's service account; the other services keep running.

| Service | Default address | Login |
| --- | --- | --- |
| Website | http://localhost/ | Paperless account |
| Backend API | http://localhost:8081 | Paperless session cookie for library requests |
| RabbitMQ management | http://localhost:15672 | `paperless` / `RABBITMQ_PASSWORD` |
| RustFS console | http://localhost:9001 | RustFS access keys |
| Elasticsearch | http://localhost:9200 | `elastic` / `ELASTIC_PASSWORD` |
| Kibana | http://localhost:5601 | `elastic` / `ELASTIC_PASSWORD` |
| Logstash JSON input | http://localhost:18080 | None |

Passwords and keys come from your `.env`. `KIBANA_PASSWORD` is for the internal `kibana_system` account, not the Kibana website login. RustFS uses port 9000 for its S3 API.

You can change the website, backend and Elastic ports with `WEB_PORT`, `API_PORT`, `ELASTICSEARCH_PORT`, `KIBANA_PORT` and `LOGSTASH_PORT`. PostgreSQL is available to local tools at `127.0.0.1:5433`. Published service ports are bound to localhost. Elasticsearch uses HTTP with password authentication for this local setup.

Run `docker compose down` to stop the project. This keeps the stored data in Docker volumes. Keep `.env` out of Git. Changing `POSTGRES_PASSWORD` in the file does not change the password in an existing database volume.

## How it works

The website uses HTML, CSS and JavaScript, served by nginx. The backend uses Java 25, Spring Boot and Maven. PostgreSQL stores document metadata, projects and summaries. We use RustFS for the PDF files.

```mermaid
flowchart TD
    Upload["Upload PDF"] --> Backend["REST backend"]
    Backend --> Files[("RustFS")]
    Backend -->|RabbitMQ| OCR["OCR worker"]
    Files -->|Original PDF| OCR
    OCR --> Text["OCR result via RabbitMQ"]
    Text --> Index["Indexing listener"] --> Search[("Elasticsearch")]
    Text --> Summaries["Summary worker"] --> OpenAI["OpenAI API"]
    OpenAI -->|Summary| Summaries
    Summaries -->|RabbitMQ| Backend
    Backend --> Database[("PostgreSQL")]
```

When we upload a PDF, the backend saves the file in RustFS and its metadata in PostgreSQL, then queues the upload in RabbitMQ. The OCR worker downloads the PDF and reads it with Tesseract. RabbitMQ sends the extracted text to both the indexing listener and the summary worker. One makes the text searchable in Elasticsearch. The other calls OpenAI and sends the result back to the backend, which saves the summary in PostgreSQL.

In the backend, controllers handle HTTP requests, services handle the logic and repositories access the database. Spring injects these dependencies through constructors. MapStruct converts database entities into API response records. Flyway creates the tables, and Hibernate checks them against the entities. nginx forwards `/api/` requests to the backend and removes that prefix.

## Website and API

Uploads default to the project you have open, or to **Unassigned** from the library. You can change the destination before uploading. To move a document later, use the move button on its row or drag it onto a folder in the sidebar.

Open a document to read its summary or click **Open PDF** to view and download the original in your browser. Open a project and click **Generate** or **Regenerate** to summarise its documents. The project icon opens the emoji picker. Your choice is stored in your browser.

Search looks through the OCR text of your own documents. Elasticsearch tolerates small spelling mistakes, so both `Hello` and `Helo` can find a PDF containing “Hello World”. A new upload becomes searchable after the indexing worker processes it. Deleting a project leaves its documents unassigned. Deleting a document removes its database record, PDF and search entry. Queued or running OCR jobs cannot bring a successfully deleted document back.

The table below uses the backend paths. When calling through nginx, add `/api`, for example `/api/documents`.

| Method | Endpoint | Action |
| --- | --- | --- |
| POST | `/projects` | Create a project with an optional `parentId` |
| PUT | `/projects/{projectId}/parent/{parentId}` | Move a project and its branch under an owned project |
| DELETE | `/projects/{projectId}/parent` | Move a project and its branch to the top level |
| GET | `/projects` | List projects |
| POST | `/projects/{projectId}/summary` | Start generating a project summary |
| GET | `/projects/{projectId}/summary` | Read the project summary and its status |
| DELETE | `/projects/{projectId}` | Delete a project and leave its documents unassigned |
| POST | `/documents` | Create a record from JSON or upload a multipart PDF |
| GET | `/documents` | List the signed-in user's documents |
| GET | `/documents?search=Hello` | Find documents whose OCR text matches the search |
| GET | `/documents/{documentId}` | Read a document |
| POST | `/documents/{documentId}/summary` | Generate a replacement summary from the saved OCR text |
| GET | `/documents/{documentId}/pdf` | Open the original PDF |
| DELETE | `/documents/{documentId}` | Delete a document, its PDF and its search entry |
| DELETE | `/documents/{documentId}/project` | Move a document to Unassigned |
| PUT | `/projects/{projectId}/documents/{documentId}` | Assign or move a document |
| GET | `/projects/{projectId}/documents` | List a project's documents |

See [project and document requests](requests/projects.http) and [health requests](requests/health.http) for examples.

### Reviewer sign-in and private libraries

Open the website and choose **Create an account**. Pick a username (3–64 letters, digits, dots, underscores or hyphens) and a password (8–128 characters, including a lowercase letter, an uppercase letter and a digit). Registration opens an empty library. To demonstrate isolation, upload a PDF or create a project, then open a private browser window and register a second account. A document link copied from the first account returns 404 in the second.

Passwords use salted PBKDF2 hashes. Spring Security manages a server-side session with an HttpOnly cookie, a 30-minute idle timeout and logout. On an HTTPS deployment set `SERVER_SERVLET_SESSION_COOKIE_SECURE=true` on the backend. The local Compose website uses HTTP on loopback.

For API clients, keep a cookie jar across requests. Read `GET /auth/csrf` and send its `token` in the `X-CSRF-TOKEN` header for writes. Register via JSON at `POST /auth/register`, then send URL-encoded `username` and `password` to `POST /auth/login`. Fetch a fresh token after login. `GET /auth/me` shows the session username, and `POST /auth/logout` ends the session. Use the website's `/api` prefix when going through nginx.

Each new project and document belongs to a numeric account ID. The course demo starts with a fresh database. If you reuse an older database, its pre-account records stay outside every user library.

### Organize projects

A top-level project can have children and grandchildren. Select a parent when creating a project, or use **Move project** to move an existing branch. Only destinations that fit the whole branch appear. The sidebar arrows expand and collapse branches. Upload and document-move destinations show full paths.

Each project lists and summarizes its own PDFs. Deleting a project moves its directly filed documents to Unassigned and promotes its children one level, keeping their branches and documents together.

### Upload a PDF

Select one or more PDFs in the upload dialog. The destination defaults to the open project or to Unassigned in the library root. Choose another project or Unassigned before uploading. Successful batches close automatically. If a file fails, the dialog keeps its per-file results visible and successful uploads stay available. For API uploads, send one multipart request per PDF with a `file` field and an optional `projectId` for a project owned by the signed-in account. The API also accepts an optional `title`; otherwise it uses the filename.

```sh
curl --fail-with-body -b cookies.txt -H "X-CSRF-TOKEN: $CSRF_TOKEN" -F "file=@/path/to/notes.pdf;type=application/pdf" -F "title=Course notes" http://localhost/api/documents
docker compose logs --since 1m ocr-worker
```

The command assumes a signed-in cookie jar and its current CSRF token. On Windows, use `curl.exe` and replace the path with your PDF's path. The response should be 201 with the new document ID. After processing, the worker logs `OCR completed: documentId=<id>`.

Uploads are limited to 10 MiB. The REST endpoint rejects empty files and files without a `%PDF-` header. It only checks the header; the worker parses the PDF later. Creating a record from a JSON title still works, but that record has no PDF to process.

### Document processing and regeneration

The library and document details show worker progress from PostgreSQL. Indexing and the initial summary run independently after OCR. **Ready** means Elasticsearch accepted the index entry and the summary was saved. PDFs uploaded before progress tracking show **Status unavailable** until a new operation confirms their state. Metadata-only records show **No PDF**.

On a document, **Regenerate** retrieves its indexed OCR text and sends a request to the same summary queue as an initial upload. The current summary stays visible until a replacement succeeds. The worker echoes the request ID so a delayed result cannot overwrite a newer summary. A failed generation can be retried if readable indexed text is available.

## OCR and indexing

The upload queue is `document.uploaded`. A stored PDF produces a message like `Document created: 42 with key: <objectKey>`. The worker uses the key to fetch the PDF from the same `documents` bucket as the backend.

[PdfOcr](ocr-worker/src/main/java/at/technikum/swen3/worker/PdfOcr.java) renders every page at 300 DPI and runs Tesseract with English language data. Tesseract is installed in the worker image, so it does not need to be installed on the host. Temporary PDFs and page images are removed after processing. Each page has a 60-second timeout.

The OCR result goes to `document.ocr.completed` as persistent JSON:

```json
{"documentId":42,"text":"Hello World"}
```

[IndexingListener](ocr-worker/src/main/java/at/technikum/swen3/worker/IndexingListener.java) checks the result and passes it to [ElasticsearchIndexer](ocr-worker/src/main/java/at/technikum/swen3/worker/ElasticsearchIndexer.java). The `documents` index stores `documentId` as `long` and the extracted `text` as searchable text. Its Elasticsearch ID matches the document ID in PostgreSQL. Processing the same result again replaces the entry instead of creating a duplicate.

The indexer creates the index if needed and writes with `refresh=wait_for`. It acknowledges the result message after Elasticsearch accepts the entry and makes it visible to search. The search API can use the stored `documentId` to look up the document's title and metadata.

`OCR_QUEUE`, `OCR_RESULT_QUEUE` and `ELASTICSEARCH_INDEX` change the default queue and index names. The worker also supports `TESSERACT_COMMAND`, `OCR_LANGUAGE` and `OCR_PAGE_TIMEOUT` in its environment. Other OCR languages need their trained data installed in the image.

### Deleting a document during processing

The worker checks that the document still exists before downloading its PDF and after OCR. Deletion and indexing also lock the same PostgreSQL record. If indexing finishes first, deletion removes its result. If deletion finishes first, the worker skips the old result. Upload messages only become available after the new database record commits.

The database, RustFS and Elasticsearch do not share one transaction. If deletion fails partway through, some external data may already be gone; the request returns an error and deletion can be retried. Failed worker messages stay in the failed queues for manual inspection.

### Failed messages

Both RabbitMQ queues are durable. Failed upload processing goes to `document.uploaded.failed`; invalid OCR results and indexing failures go to `document.ocr.completed.failed`. These queues have no consumer, so we can inspect or manually retry the messages instead of retrying a bad message forever. Changing a queue name also changes its failed queue to that name plus `.failed`.

Blank or invalid UTF-8 upload messages are rejected. Older metadata-only messages and the text/JSON test messages are still logged, but do not start OCR because they have no storage key. Spring acknowledges messages after successful processing and reconnects if RabbitMQ goes offline.

An older local queue may exist without the failed-message settings. RabbitMQ will reject the new arguments for that queue. Drain its pending messages before recreating it, or use a new queue name for testing. Do not delete queued uploads or OCR results.

Use `docker compose logs -f ocr-worker` for worker logs and the RabbitMQ management page to inspect queues.

## Summary worker

A project summary is generated on request and uses the saved document summaries. If documents are still processing, the project waits for them. If there are no usable summaries, add a readable PDF and retry.

The summary worker logs the start, result or failure category with the document ID. Failed document jobs go to `document.genai.requested.failed`, and the worker can continue with the next document.

```sh
docker compose logs summary-worker
```

## Access log import

The `access-log-worker` looks for `access-*.xml` in `access-log-data/incoming/` at 01:00 Europe/Vienna time by default. It writes the events in each file to `access_import.access_logs` in one PostgreSQL transaction. After the commit, the worker moves the file to `access-log-data/archive/`.

The [partner-a sample](access-log-worker/examples/access-partner-a.xml) and [partner-b sample](access-log-worker/examples/access-partner-b.xml) contain fictional access events. Both use event ID `evt-1001` to show that PostgreSQL identifies an event by the combination of source and event ID.

### Test the import

1. Follow the [local setup](#run-the-project) to prepare `.env`. For this test, set `ACCESS_LOG_CRON="0 * * * * *"` in `.env` so the worker runs at the start of every minute.
2. With the default folder settings, run these PowerShell commands from the repository root to copy the samples and start the worker.

   ```powershell
   New-Item -ItemType Directory -Force -Path .\access-log-data\incoming, .\access-log-data\archive | Out-Null
   Copy-Item -LiteralPath .\access-log-worker\examples\access-partner-a.xml, .\access-log-worker\examples\access-partner-b.xml -Destination .\access-log-data\incoming
   docker compose up --build --detach --wait access-log-worker
   ```

3. Use `docker compose logs access-log-worker` to check that Spring Boot reports `Started AccessLogWorkerApplication`. After the next full minute, both files should appear in `access-log-data/archive/` with UUIDs prefixed to their names.
4. Query PostgreSQL from the repository root.

   ```powershell
   docker compose exec -T database psql -U paperless -d paperless -c "SELECT source, event_id, occurred_at AT TIME ZONE 'UTC' AS occurred_at_utc, external_user_id, external_document_id, action FROM access_import.access_logs WHERE (source, event_id) IN (('partner-a', 'evt-1001'), ('partner-b', 'evt-1001')) ORDER BY source, event_id;"
   ```

   Expect two rows, one for each source.

   | source | event_id | occurred_at_utc | external_user_id | external_document_id | action |
   | --- | --- | --- | --- | --- | --- |
   | partner-a | evt-1001 | 2026-12-16 14:23:00 | user-42 | doc-17 | READ |
   | partner-b | evt-1001 | 2026-12-16 15:05:00 | user-84 | doc-32 | DOWNLOAD |

5. To check duplicate handling, copy the same two samples into `incoming/` again. The next run archives both copies, and the query still returns two rows.
6. Restore your previous `ACCESS_LOG_CRON` setting in `.env`, or remove the test setting to use the daily default. Run `docker compose up --detach access-log-worker` to apply the schedule.

## RustFS and ELK

Compose starts RustFS, the worker, Elasticsearch, Logstash and Kibana alongside the database, RabbitMQ, backend and frontend. The backend and worker wait for RustFS readiness. The worker and Logstash wait for Elasticsearch, and Kibana waits for its account setup to finish.

Elasticsearch, Logstash and Kibana all use version 9.5.6. Their stored data uses Docker volumes. Elasticsearch runs as a single node.

The [Logstash pipeline](docker/elk/logstash.conf) accepts JSON over HTTP, keeps a persistent queue and writes events to `paperless-logs-*` in Elasticsearch. Kibana connects to Elasticsearch so we can inspect the data. This is a simple ELK connection setup; it does not collect every application's logs automatically. OCR text is stored separately in `documents`.

## Validation and API errors

The website accepts PDF uploads and checks project names. The API and service validate document titles, project names and IDs, including calls made directly to the service.

[ApiExceptionHandler](backend/src/main/java/at/technikum/swen3/paperless/controller/ApiExceptionHandler.java) returns JSON problem responses: 400 for invalid input, 404 for missing records, 409 for database conflicts and 503 for temporary database failures. Other failures return 500. Full errors stay in the logs; responses do not include SQL or connection details.

The request filter logs HTTP requests. Services log their operations and rejected inputs. Service DEBUG logging is configured in [application.properties](backend/src/main/resources/application.properties).

## Tests and checks

Backend unit tests use JUnit and Mockito for service logic. HTTP tests that start the backend in the test process use H2 with RabbitMQ mocked. We check PostgreSQL, RabbitMQ, RustFS and Elasticsearch separately in the running Compose stack.

The backend, OCR worker and summary worker run Java tests during their Docker builds. With JDK 25 and Maven installed, you can run `mvn verify` in `backend/`, `ocr-worker/` or `summary-worker/`. The backend also includes a Maven wrapper. Backend coverage is written to `backend/target/site/jacoco/index.html`.

The OCR tests cover a two-page image-only PDF, message validation, Elasticsearch requests and deletion/indexing races. The summary worker tests cover blank OCR text and API failures. [GitHub CI](.github/workflows/ci.yml) runs the backend tests and checks the Compose stack.

| Script | What it checks |
| --- | --- |
| `python scripts/check-ocr-worker.py` | Message logs, acknowledgements and failed-message routing |
| `python scripts/check-ocr-flow.py` | PDF upload, RustFS retrieval, OCR, exact and fuzzy search across two private libraries, repeated delivery and invalid results |
| `python scripts/check-elk.py` | Kibana availability and a Logstash event arriving in Elasticsearch |
| `python scripts/check-deletion-flow.py` | Deletion from all three stores, queued jobs, redelivery and OCR finishing after deletion |

Use a disposable test stack. These scripts create test data and read failed messages; the deletion check also temporarily stops and restarts that stack's worker. Set `RABBITMQ_PASSWORD` and `ELASTIC_PASSWORD` in your shell to match that stack. The deletion check also needs `RUSTFS_ACCESS_KEY` and `RUSTFS_SECRET_KEY`. The OCR and deletion flow checks use `API_URL`, defaulting to `http://localhost:8081`; CI sets it to the nginx API address.

The checks support `RABBITMQ_MANAGEMENT_URL`, `ELASTICSEARCH_URL`, `ELASTICSEARCH_INDEX`, `KIBANA_URL` and `LOGSTASH_URL` for other addresses. They also accept `ELASTICSEARCH_PASSWORD` in place of `ELASTIC_PASSWORD`. The worker checks use the configured queue names. The Elasticsearch checks wait through temporary 404/503 responses while the first index shards start, then fail if the data does not appear in time.

For a quick check, open a project and upload a PDF containing “Hello World”. When it shows **Ready**, search for `Helo` and open the result. Click **Regenerate** to request a fresh document summary. Back on the project page, click **Generate** to summarise the PDFs filed there.

### PDF upload and summary integration test

`DocumentSummaryIT` registers a fresh test account and signs in through the REST API. It uploads a sample PDF to that account, waits for it to appear in full-text search, and checks that the saved summary is available under the same document ID.

Use JDK 25 and a running Paperless test instance with working OCR, full-text search, and summary generation. If the summary worker uses OpenAI, configure its API key and model access as part of the test instance setup.

Run these commands from the repository root in PowerShell. Set `paperless.api-url` to the base URL of your test instance if it uses a different address.

```powershell
Set-Location backend
.\mvnw.cmd "-Dtest=DocumentSummaryIT" "-Dpaperless.api-url=http://localhost:8081" test
```

## Code and references

- [Backend](backend/src/main/java/at/technikum/swen3/paperless): controllers, services, entities and repositories
- [Database migrations](backend/src/main/resources/db/migration)
- [Frontend](frontend/public)
- [OCR worker](ocr-worker/src/main/java/at/technikum/swen3/worker)
- [Summary worker](summary-worker/src/main/java/at/technikum/swen3/summary)
- [Docker Compose setup](compose.yaml)
- [Spring AMQP listeners](https://docs.spring.io/spring-amqp/reference/amqp/receiving-messages/async-annotation-driven.html) and [error handling](https://docs.spring.io/spring-amqp/reference/amqp/exception-handling.html)
- [Elasticsearch index API](https://www.elastic.co/docs/api/doc/elasticsearch/operation/operation-index) and [Docker setup](https://www.elastic.co/docs/deploy-manage/deploy/self-managed/install-elasticsearch-docker-basic)
- [Kibana Docker setup](https://www.elastic.co/docs/deploy-manage/deploy/self-managed/install-kibana-with-docker) and [Logstash configuration](https://www.elastic.co/docs/reference/logstash/docker-config)

One problem we ran into was nginx forwarding the wrong path. Removing `/api/` fixed it. We also added validation in the service because frontend and controller checks do not cover direct service calls. For Sprint 4, we had to account for Elasticsearch taking a moment to make a new index searchable, so the checks wait for it within a time limit.

We work on sprint branches and check the whole app before merging into `main`. Tasks are on the board linked above. We used Codex to help with implementation, tests and documentation, and both go through the code before the review.
