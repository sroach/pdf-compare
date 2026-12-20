# Web frontend deployment

This bundle contains the static JavaScript web application and an Nginx server block. It has no WebAssembly runtime or frontend build requirements. Use it when the API server is already installed and listening on `127.0.0.1:8091`.

1. Extract the release archive and install the static files:

   ```sh
   sudo install -d -o root -g root /var/www/pdf-compare/web
   sudo cp -R web/. /var/www/pdf-compare/web/
   ```

2. Install `nginx.conf` in your distribution's Nginx site configuration directory, configure `server_name` and TLS for your domain, then validate and reload Nginx:

   ```sh
   sudo nginx -t
   sudo systemctl reload nginx
   ```

The Nginx configuration serves the web app from `/var/www/pdf-compare/web` and proxies `/compare` and `/render-page` to the API server on `127.0.0.1:8091`. API version selection uses the `api-version` query parameter (for example, `/compare?api-version=1`), so the proxy paths do not need to change. It allows `22m` request bodies for PDF uploads. Keep the API port private and expose the app through Nginx over HTTPS.