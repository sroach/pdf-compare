# PDF Compare

Compare PDF text and page appearance in a browser, with PDF processing performed by a Kotlin/JVM Ktor server. The web
interface is plain JavaScript and static assets; it requires no Kotlin/Wasm runtime or frontend build step.

- [/app/jsApp](./app/jsApp) contains the JavaScript frontend, served directly as static files.
- [/core](./core) holds the code shared across the project.
- [/server](./server) contains the Ktor server application.
- [/mcp-service](./mcp-service) contains the separate Spring AI MCP service.

The `kotlin` (macOS/Linux) and `kotlin.bat` (Windows) scripts in the project root bootstrap the pinned Kotlin Toolchain
on first use. Build the whole project with `./kotlin build`.

## Run the web app and server

Start the server and static JavaScript app in separate terminals from the project root:

1. Start the comparison server: `./kotlin run -m server` — it listens on `http://localhost:8091`.
2. Serve the frontend: `python3 -m http.server 8080 --directory app/jsApp` — open `http://localhost:8080`.

The app uses the same-origin `/compare?api-version=1` endpoint by default, which works with the deployment Nginx
configuration below because versioning is carried in the query string. For local development, set the comparison server
URL under **Advanced settings** to `http://localhost:8091/compare?api-version=1`. If port `8080` is occupied, start the
frontend with `python3 -m http.server 8081 --directory app/jsApp` and open `http://localhost:8081`.

## Container deployment

The GitHub Actions workflow publishes three GHCR images for each `vX.Y.Z` tag:

- `ghcr.io/OWNER/REPOSITORY-server` runs the Ktor API on port `8091`.
- `ghcr.io/OWNER/REPOSITORY-web` serves the JavaScript frontend with Nginx and proxies `/compare` and `/render-page` to
  the server container. The Nginx upload limit is set to `22m` for the two-PDF requests.
- `ghcr.io/OWNER/REPOSITORY-mcp` serves the Spring AI Streamable HTTP MCP endpoint on port `8080` and calls the private
  server container over the Compose network.

Run all three images with Docker Compose, replacing the image repository and version with the values you published:

```sh
GHCR_IMAGE=ghcr.io/OWNER/REPOSITORY IMAGE_VERSION=1.2.3 docker compose -f deploy/compose.yaml up -d
```

The web container binds to `127.0.0.1:8080` by default; point your host Nginx TLS virtual host at that address and set
`client_max_body_size 22m` there as well. The MCP container binds to `127.0.0.1:8082` by default; route the gateway's
authenticated `/mcp` endpoint to it and allow request bodies up to `28m`. The API container is only reachable on the
Compose network. Set `WEB_PORT` or `MCP_PORT` to change the local ports; keep both bind addresses on loopback unless the
gateway is attached to a private container network. Make the GHCR packages public in GitHub package settings if
unauthenticated image pulls are required.

For manual deployments without pulling images from GHCR, each `vX.Y.Z` tag also attaches
`pdf-compare-vX.Y.Z-deployment.tar.gz` to its GitHub Release. The archive contains all three container images, a Compose file,
and deployment instructions. Download and extract it, then load the images and start the stack:

```sh
tar -xzf pdf-compare-v1.2.3-deployment.tar.gz
docker load --input images.tar
IMAGE_VERSION=1.2.3 docker compose --file compose.yaml up --detach
```

Replace `1.2.3` with the release version. See the included `README.md` for network exposure and shutdown instructions.

## Standalone release

Each `vX.Y.Z` tag attaches `pdf-compare-server-vX.Y.Z.jar` to the GitHub Release. This executable JAR contains only the Ktor server/API, not the browser frontend. It requires Java 21 and can be started with `java -jar pdf-compare-server-vX.Y.Z.jar`.

For a complete Docker-free deployment, use `pdf-compare-vX.Y.Z-standalone.tar.gz` instead. It contains the server JAR, static JavaScript frontend, a systemd unit, and an Nginx configuration. Nginx is needed to serve the frontend and proxy `/compare` and `/render-page` to the server; adjust the included configuration for your domain/TLS and allow `22m` request bodies. Follow the archive's included `README.md` to install and start everything.

To deploy only the frontend alongside an already-running server, download `pdf-compare-vX.Y.Z-web.tar.gz`. It contains the JavaScript app's static files, the Nginx configuration, and instructions; the API server must be reachable at `127.0.0.1:8091` from Nginx.

## Using the comparison workspace

The landing page includes an animated walkthrough of the synthetic contract fixtures in `server/test/resources/sample-pdfs`.
Click or keyboard-activate the preview to load the sample PDFs and run a real comparison. This uploads both sample documents
to the configured comparison server just like manually selected files; it does not use customer documents.

- Add one PDF to **Before PDF** and one to **After PDF** by dropping each file into its upload zone or browsing for it.
- Select **Compare PDFs** to upload both documents and run the server-side comparison.
- Review results in side-by-side, overlay, text-diff, or PDF.js view. Navigate pages, zoom, fit, and pan around the pages.
- The PDF.js view renders the selected pages in the browser from the chosen local files. It loads PDF.js `6.5.438` and its
  matching worker from jsDelivr, so a network connection to that CDN is needed when PDF.js is first used. The PDFs are still
  uploaded to the configured comparison server when you compare them.
- The server uses 72 DPI for initial page previews and visual comparison. It renders the selected page pair on demand at
  up to 144 DPI for sharper inspection; the actual DPI is reduced when needed to stay within the render dimension and
  pixel limits. This server-rendered enhancement is separate from the PDF.js view.

## API reference

API consumers can use the server without the browser UI. The [browser API reference](./app/jsApp/api-reference.html)
provides a quick start and operational notes; the [OpenAPI 3.1 contract](./app/jsApp/openapi.yaml) defines request and
response schemas. Consumer API versions are selected with the `api-version` query parameter to preserve the established
route paths used by Nginx and API gateways. Set `api-version=1` on both comparison operations to pin requests to the
stable v1 contract. Requests without the parameter retain legacy behavior for existing integrations; new consumers
should always specify a version. Unsupported or repeated version values return HTTP 400.

Within a major version, changes must remain backward-compatible and additive. Changes that remove or rename fields,
change their meaning, or alter existing behavior require a new major API version. Publish contract changes and migration
guidance with releases; announce a deprecation and sunset date before removing a supported version. The query version is
the API contract major and is independent of the product release version. Health and metrics routes remain unversioned
operational endpoints.

The comparison server accepts `multipart/form-data` at `POST /compare?api-version=1`, with PDF files in fields `before`
and `after`:

```sh
curl --fail-with-body -X POST 'http://localhost:8091/compare?api-version=1' \
  -F "before=@server/test/resources/sample-pdfs/reference.pdf;type=application/pdf" \
  -F "after=@server/test/resources/sample-pdfs/text-changed.pdf;type=application/pdf"
```

The browser creates a UUID `X-Correlation-ID` when a comparison starts and reuses it for that comparison and any subsequent
`POST /render-page` requests. Each HTTP request also carries a new UUID `X-Request-ID`. These identifiers are diagnostic
metadata, not user identity or authorization; API clients may supply the same headers, and the server generates a UUID
when a value is missing or invalid.

`POST /render-page?api-version=1` accepts the same two PDF fields plus a positive, one-based `pageNumber` in the aligned result. It
returns higher-resolution page images for targeted inspection. The comparison response includes page counts, text and
visual equality flags, page change summaries, text highlights, and Base64-encoded PNG previews/difference images; large
PDFs can therefore produce large JSON responses. Error responses are JSON objects with an `error` field. Invalid
requests, PDFs, or API version values return HTTP 400; a PDF larger than 10 MiB returns HTTP 413.

Each PDF is limited to 10 MiB and 30 pages. Page dimensions are limited to 2048 PDF points and the comparison enforces a
30-million-pixel total render budget. Text equality ignores whitespace after normalization. A page is marked visually
changed when at least 0.001% of pixels differ, with a per-channel difference threshold of 16. Initial previews render at
72 DPI; `POST /render-page?api-version=1` renders at up to 144 DPI within dimension/pixel limits. Example PDFs and
comparison scenarios are in [`server/test/resources/sample-pdfs`](./server/test/resources/sample-pdfs/README.md).

The application server does not implement authentication. In production, route API clients through the organization's
API gateway and pass credentials according to that gateway's configuration; do not expose the server directly to the
public internet.

## MCP comparison tool

The separate MCP service exposes one Streamable HTTP endpoint at `/mcp` and one tool named `compare_pdfs`. Configure MCP
clients to connect to the **customer API gateway URL**, for example `https://api.example.com/mcp`; do not point clients at
the loopback container port. The gateway must authenticate and authorize clients, route Streamable HTTP requests to the
MCP service, preserve streaming responses, and enforce an input-body limit of at least `28 MiB`. The MCP service adds no
authentication of its own. In Compose, it calls `http://server:8091` privately, and the REST port is not published.

`compare_pdfs` accepts two required arguments containing raw, standard, padded Base64 (not a data URL or a local path):

```json
{
  "beforePdfBase64": "<base64-encoded original PDF>",
  "afterPdfBase64": "<base64-encoded revised PDF>"
}
```

Each decoded PDF is limited to `10 MiB` and `30` pages. Because Base64 expands the files, the MCP JSON request is limited to
`28 MiB` total; configure the client and every gateway/proxy hop for that body size. For example, on macOS/Linux,
`base64 < before.pdf | tr -d '\n'` produces a single-line argument value. Input validation rejects malformed or unpadded
Base64 and bytes without a `%PDF-` signature before forwarding the multipart PDFs to `POST /compare?api-version=1`.

The result contains before/after page counts, text and visual equality flags, and page-indexed changes with a concise
summary, text/visual-change flags, and visual-difference percentage when available. It deliberately omits preview PNGs,
Base64 image payloads, and full extracted page text. Page summaries are bounded to three entries of at most 180 characters
per page.

Invalid inputs return actionable tool errors; API errors identify the 30-page and 10-MiB limits, rejected PDFs, busy API,
or temporary upstream/network failures. PDF bytes are held transiently for forwarding and are not staged in persistent
storage by the MCP service. Request logs include a UUID request ID, HTTP method, status, and duration only; they exclude
PDF bytes, Base64 arguments, and filenames. See [manual container deployment](./deploy/manual-deployment.md) for a gateway
reverse-proxy example.

## Operational visibility

- `GET /health/live` returns `{"status":"UP"}` while the server process responds. `GET /health/ready` currently reports
  process availability too; the server has no external runtime dependencies.
- `GET /metrics` exposes Prometheus text-format request counters, duration histograms, and parsed upload-byte totals for
  `/compare` and `/render-page`. Metrics are process-local and reset on restart; scrape each instance and aggregate in
  your monitoring system. Restrict this endpoint at the API gateway.
- Comparison requests accept validated `X-Request-ID` and `X-Correlation-ID` values or generate UUIDs, echo both in the
  response, and log them with route, status, duration, upload bytes, and outcome. The correlation ID groups requests for
  one UI comparison; it is not included in metric labels. Logs omit PDF contents, extracted text, and filenames. Container
  logs go to standard output; the standalone systemd deployment can be inspected with `journalctl` as described in
  [`deploy/standalone-deployment.md`](./deploy/standalone-deployment.md).

For container deployments, health and metrics endpoints are available on the private server service at port `8091`;
scrape them from a trusted network rather than exposing `/metrics` through the public web frontend.

## Testing

Run the Kotlin project checks with `./kotlin test`, or `./kotlin test -m <module>` for a single module. Run the MCP service
tests with `./mcp-service/mvnw --batch-mode -f mcp-service/pom.xml test`, and the frontend tests with
`npm test --prefix app/jsApp` (Node.js 22+).

## License

This project is licensed under the [MIT License](./LICENSE).
