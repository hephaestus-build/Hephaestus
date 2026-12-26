/**
 * Downloads the databases that an image scan reads beside Trivy's advisories: Grype's database, which
 * `ADVISORY_DATABASE` selects, and Trivy's Java index. The scan of the built images runs it in the background, so the
 * downloads overlap. `setup-release-security-tools` installs both tools first, with
 * `grype-database: separate`.
 */
import { appendFile } from "node:fs/promises";

import { requiredEnv } from "./lib/env.ts";
import { run } from "./lib/process.ts";
import { downloadGrypeDatabase } from "./setup-release-security-tools.ts";

/** Only a head start: a scan that needs the index and does not find it downloads it, or fails. */
async function downloadJavaIndex(): Promise<void> {
	try {
		await run("trivy", ["image", "--timeout", "5m", "--download-java-db-only", "--no-progress"]);
	} catch (error) {
		console.warn(
			`::warning::Trivy's Java index did not download early, so the scan downloads it: ${String(error)}`,
		);
		return;
	}
	// Only a read-only index can serve two platform scans at once.
	await appendFile(requiredEnv(process.env, "GITHUB_ENV"), "TRIVY_SKIP_JAVA_DB_UPDATE=true\n");
}

if (import.meta.main) {
	// Both end before this script does, so no download runs on beside the scans.
	const javaIndex = downloadJavaIndex();
	try {
		// A scan never downloads Grype's database, so a failure here fails the job.
		await downloadGrypeDatabase("grype", requiredEnv(process.env, "ADVISORY_DATABASE"));
	} finally {
		await javaIndex;
	}
}
