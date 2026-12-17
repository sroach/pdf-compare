# Standalone deployment

This bundle contains the executable server JAR, the standalone JavaScript web application, an Nginx server block, and a systemd unit. It requires a Linux host with Java 21 and Nginx; Docker and GHCR are not needed.

1. Extract the release archive and install the server and static files:

   ```sh
   sudo useradd --system --user-group --no-create-home --shell /usr/sbin/nologin pdf-compare
   sudo install -d -o pdf-compare -g pdf-compare /opt/pdf-compare
   sudo install -m 0644 server.jar /opt/pdf-compare/server.jar
   sudo install -d -o root -g root /var/www/pdf-compare/web
   sudo cp -R web/. /var/www/pdf-compare/web/
   ```

2. Install and start the server service:

   ```sh
   sudo install -m 0644 pdf-compare.service /etc/systemd/system/pdf-compare.service
   sudo systemctl daemon-reload
   sudo systemctl enable --now pdf-compare
   ```

3. Install `nginx.conf` in your distribution's Nginx site configuration directory, configure `server_name` and TLS for your domain, then validate and reload Nginx:

   ```sh
   sudo nginx -t
   sudo systemctl reload nginx
   ```

The provided Nginx configuration serves the web app from `/var/www/pdf-compare/web` and proxies `/compare` and `/render-page` to the server on `127.0.0.1:8091`. It allows `22m` request bodies for PDF uploads. Keep port `8091` private; expose the app through Nginx over HTTPS.

To inspect server logs, run `sudo journalctl -u pdf-compare`. To stop the service, run `sudo systemctl disable --now pdf-compare`.