# Sample PDFs

These small PDFs are synthetic fixtures for the server comparison endpoint. Use them as the `before` and `after` parts
of a `multipart/form-data` request to `POST /compare`:

| Before | After | Expected case |
| --- | --- | --- |
| `reference.pdf` | `reference.pdf` | Identical text and visual output |
| `reference.pdf` | `text-changed.pdf` | Text and visual changes |
| `reference.pdf` | `layout-changed.pdf` | Same extracted text, changed visual layout |
| `reference.pdf` | `extra-page.pdf` | Added page |

For example:

```sh
curl -X POST http://localhost:8091/compare \
  -F "before=@server/test/resources/sample-pdfs/reference.pdf" \
  -F "after=@server/test/resources/sample-pdfs/layout-changed.pdf"
```