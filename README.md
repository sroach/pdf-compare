# Kotlin Multiplatform project

This project is targeting Web (Wasm), Server (Ktor), built with
the [Kotlin Toolchain](https://kotlin-toolchain.org/latest/).

- [/app/shared](./app/shared) holds the code shared across your applications — Compose UI,
  business logic, and platform-specific implementations. [src](./app/shared/src) is for common code; the
  sibling `src@<platform>` folders (for example `src@android`) hold code compiled only for the platform named in the
  folder.
- [/app/webApp](./app/webApp) contains the web application, compiled to WebAssembly with Kotlin/Wasm.
- [/core](./core) holds the code shared across the project.
- [/server](./server) contains the Ktor server application.

The `kotlin` (macOS/Linux) and `kotlin.bat` (Windows) scripts in the project root are self-bootstrapping wrappers for
the Kotlin Toolchain: they download the pinned toolchain version on first use, so no separate installation is required.
Build the whole project with `./kotlin build`.

### Running

Run each module from the command line:

- Web app: `./kotlin run -m webApp`
- Server: `./kotlin run -m server`

The browser UI defaults to `http://localhost:8091/compare` for the comparison server. If the server is hosted elsewhere,
change the comparison server URL in the UI. The server allows cross-origin requests for the browser upload flow.

### PDF comparison

The server accepts two PDF files as multipart fields named `before` and `after` at `POST /compare`:

```sh
curl -X POST http://localhost:8091/compare \
  -F "before=@server/test/resources/sample-pdfs/reference.pdf" \
  -F "after=@server/test/resources/sample-pdfs/text-changed.pdf"
```

The JSON response reports text equality after whitespace normalization, visual equality, per-page text changes,
pixel-difference percentages, and a Base64-encoded PNG difference image (`differencePngBase64`, changed pixels in red
and matching pixels in white). A pixel counts as changed when any RGB channel differs by more than 16. Each upload is
limited to 10 MiB; PDFs are limited to 30 pages and 2048-point page dimensions. Example PDFs and comparison scenarios are in
[`server/test/resources/sample-pdfs`](./server/test/resources/sample-pdfs/README.md).

### Testing

Run the project's tests with `./kotlin test`, or `./kotlin test -m <module>` for a single module.

---

Learn more
about [Kotlin Multiplatform](https://www.jetbrains.com/help/kotlin-multiplatform-dev/get-started.html), [Kotlin Toolchain](https://kotlin-toolchain.org/latest/), [Compose Multiplatform](https://kotlinlang.org/compose-multiplatform/), [Kotlin/Wasm](https://kotl.in/wasm/), [Ktor](https://ktor.io/).
