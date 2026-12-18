# PDF Compare

Compare PDF text and page appearance in a browser, with PDF processing performed by a Kotlin/JVM Ktor server. The standalone
browser app is plain JavaScript and static assets; it requires no Kotlin/Wasm runtime or frontend build step.

- [/app/jsApp](./app/jsApp) contains the standalone JavaScript frontend, served directly as static files.
- [/app/shared](./app/shared) and [/app/webApp](./app/webApp) contain the existing Kotlin/Compose WebAssembly implementation.
- [/core](./core) holds the code shared across the project.
- [/server](./server) contains the Ktor server application.

The `kotlin` (macOS/Linux) and `kotlin.bat` (Windows) scripts in the project root bootstrap the pinned Kotlin Toolchain
on first use. Build the whole project with `./kotlin build`.

## Run the web app and server

Start the server and static JavaScript app in separate terminals from the project root:

1. Start the comparison server: `./kotlin run -m server` — it listens on `http://localhost:8091`.
2. Serve the frontend: `python3 -m http.server 8080 --directory app/jsApp` — open `http://localhost:8080`.

The app uses the same-origin `/compare` endpoint by default, which works when it is served through the deployment Nginx
configuration below. For local development, set the comparison server URL under **Advanced settings** to
`http://localhost:8091/compare`. If port `8080` is occupied, start the frontend with
`python3 -m http.server 8081 --directory app/jsApp` and open `http://localhost:8081`.

## Container deployment

The GitHub Actions workflow publishes two GHCR images for each `vX.Y.Z` tag:

- `ghcr.io/OWNER/REPOSITORY-server` runs the Ktor API on port `8091`.
- `ghcr.io/OWNER/REPOSITORY-web` serves the JavaScript frontend with Nginx and proxies `/compare` and `/render-page` to
  the server container. The Nginx upload limit is set to `22m` for the two-PDF requests.

Run both images with Docker Compose, replacing the image repository and version with the values you published:

```sh
GHCR_IMAGE=ghcr.io/OWNER/REPOSITORY IMAGE_VERSION=1.2.3 docker compose -f deploy/compose.yaml up -d
```

The web container binds to `127.0.0.1:8080` by default; point your host Nginx TLS virtual host at that address and set
`client_max_body_size 22m` there as well. The API container is only reachable on the Compose network. Set `WEB_PORT` to
change the local web port, or `WEB_BIND_ADDRESS=0.0.0.0` if you intentionally want to expose it directly. Make the GHCR
packages public in GitHub package settings if unauthenticated server pulls are required.

For manual deployments without pulling images from GHCR, each `vX.Y.Z` tag also attaches
`pdf-compare-vX.Y.Z-deployment.tar.gz` to its GitHub Release. The archive contains both container images, a Compose file,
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

- Add one PDF to **Before PDF** and one to **After PDF** by dropping each file into its upload zone or browsing for it.
- Select **Compare PDFs** to upload both documents and run the server-side comparison.
- Review results in side-by-side, overlay, text-diff, or PDF.js view. Navigate pages, zoom, fit, and pan around the pages.
- The PDF.js view renders the selected pages in the browser from the chosen local files. It loads PDF.js `6.5.438` and its
  matching worker from jsDelivr, so a network connection to that CDN is needed when PDF.js is first used. The PDFs are still
  uploaded to the configured comparison server when you compare them.
- The server uses 72 DPI for initial page previews and visual comparison. It renders the selected page pair on demand at
  up to 144 DPI for sharper inspection; the actual DPI is reduced when needed to stay within the render dimension and
  pixel limits. This server-rendered enhancement is separate from the PDF.js view.

## PDF comparison API

The server accepts two PDF files as multipart fields named `before` and `after` at `POST /compare`:

```sh
curl -X POST http://localhost:8091/compare \
  -F "before=@server/test/resources/sample-pdfs/reference.pdf" \
  -F "after=@server/test/resources/sample-pdfs/text-changed.pdf"
```

The JSON response reports text equality after whitespace normalization, visual equality, per-page text changes and
concise semantic `changes` summaries, pixel-difference percentages, and a Base64-encoded PNG difference image
(`differencePngBase64`). Changed pixels retain the underlying page content with a translucent red tint; matching pixels
retain their original appearance. A pixel counts as changed when any RGB channel differs by more than 16, while a page is
marked visually changed only when at least 0.001% of its pixels differ. Each upload is limited to 10 MiB; PDFs are limited
to 30 pages and 2048-point page dimensions. Example PDFs and comparison scenarios are in
[`server/test/resources/sample-pdfs`](./server/test/resources/sample-pdfs/README.md).

The `POST /render-page` endpoint accepts the same `before` and `after` multipart PDF fields plus a `pageNumber` field.
The browser uses it to fetch higher-resolution page images on demand in non-PDF.js viewer modes.

## Testing

Run the Kotlin tests with `./kotlin test`, or `./kotlin test -m <module>` for a single module. Run the frontend API tests with `npm test --prefix app/jsApp` (Node.js 22+).

## License

This project is licensed under the [MIT License](./LICENSE).
