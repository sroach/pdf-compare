# Manual container deployment

This package contains the server, web, and MCP container images in `images.tar` and a Compose file configured to use those local images.

1. Extract the release archive.
2. Load the images: `docker load --input images.tar`.
3. Start the application from the extracted directory: `IMAGE_VERSION=1.2.3 docker compose --file compose.yaml up --detach`, replacing `1.2.3` with the release version. The default web binding is `127.0.0.1:8080`.

The API is private to the Compose network. Point a host Nginx TLS virtual host at `127.0.0.1:8080` and set `client_max_body_size 22m` for PDF uploads. The MCP service is bound to `127.0.0.1:8082` by default; route the customer gateway's authenticated `/mcp` endpoint to it. Do not bind the MCP port to a public interface or bypass gateway authentication. Set `WEB_PORT` or `MCP_PORT` to change the local ports, and keep their bind addresses on loopback. The server provides `/health/live`, `/health/ready`, and Prometheus-format `/metrics` on port `8091`; scrape from a trusted container on the Compose network and keep metrics private. Metric state is per-process and resets on restart. The server request logs include a validated `X-Request-ID`, route, status, duration, upload bytes, and outcome. MCP logs include only a UUID request ID, HTTP method, status, and duration; neither service logs PDF contents or filenames.

Configure the customer API gateway to authenticate and authorize MCP clients before forwarding Streamable HTTP traffic to the host-local MCP endpoint. Preserve streaming responses and allow request bodies up to `28 MiB` for two Base64 PDFs. For a host Nginx reverse-proxy location behind the authenticated gateway, an example is:

```nginx
location = /mcp {
    client_max_body_size 28m;
    proxy_http_version 1.1;
    proxy_buffering off;
    proxy_read_timeout 300s;
    proxy_pass http://127.0.0.1:8082/mcp;
}
```

The MCP tool `compare_pdfs` accepts `beforePdfBase64` and `afterPdfBase64`, each raw standard Base64 for a PDF of at most `10 MiB` and `30` pages. It returns page counts, text/visual equality, bounded page summaries, change flags, and visual-difference percentages when available; it omits PNG payloads and full page text. Input and upstream API errors are returned as actionable MCP tool errors. See the [MCP consumer guide](../README.md#mcp-comparison-tool) for details.

Stop the deployment with `IMAGE_VERSION=1.2.3 docker compose --file compose.yaml down`.