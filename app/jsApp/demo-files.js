const demoFileNames = [
    "contract_spec_v1_baseline.pdf",
    "contract_spec_v2_revised.pdf",
];

export async function loadDemoPdfs(fetchImpl = fetch) {
    return Promise.all(demoFileNames.map(async (fileName) => {
        let response;
        try {
            response = await fetchImpl(new URL(`./demo-assets/${fileName}`, import.meta.url));
        } catch {
            throw new Error("Could not load the sample PDFs. Check the web server and try again.");
        }
        if (!response.ok) {
            throw new Error(`Could not load sample PDF: ${fileName}`);
        }

        const blob = await response.blob();
        if (await blob.slice(0, 5).text() !== "%PDF-") {
            throw new Error(`The sample PDF is unavailable: ${fileName}`);
        }
        return new File([blob], fileName, { type: "application/pdf" });
    }));
}