// Checks each recording in test-fixtures/ against Figma's REST API for the same fixture file (src/rest-oracle.ts).
// FIGMA_TOKEN is a personal access token with the file_content:read scope; FIGMA_FIXTURE_FILE_KEY names the fixture
// file. test-fixtures/README.md defines the recordings and the fixture file.
import path from "node:path";

import { FIGMA_API, runOracle } from "./src/rest-oracle.ts";

process.exitCode = await runOracle({
	env: process.env,
	fixtures: path.join(import.meta.dirname, "test-fixtures"),
	api: FIGMA_API,
	log: (line) => {
		console.log(line);
	},
});
