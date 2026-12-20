# Manual container deployment

This package contains the server and web container images in `images.tar` and a Compose file configured to use those local images.

1. Extract the release archive.
2. Load the images: `docker load --input images.tar`.
3. Start the application from the extracted directory: `IMAGE_VERSION=1.2.3 docker compose --file compose.yaml up --detach`, replacing `1.2.3` with the release version. The default web binding is `127.0.0.1:8080`.

The API is private to the Compose network. Point a host Nginx TLS virtual host at `127.0.0.1:8080` and set `client_max_body_size 22m` for PDF uploads. Set `WEB_PORT` to change the local web port, or `WEB_BIND_ADDRESS=0.0.0.0` only if you intend to expose it directly. The server provides `/health/live`, `/health/ready`, and Prometheus-format `/metrics` on port `8091`; scrape from a trusted container on the Compose network and keep metrics private. Metric state is per-process and resets on restart. Request logs include a response-echoed `X-Request-ID`, route, status, duration, upload bytes, and outcome, but not filenames or PDF contents.

Stop the deployment with `IMAGE_VERSION=1.2.3 docker compose --file compose.yaml down`.