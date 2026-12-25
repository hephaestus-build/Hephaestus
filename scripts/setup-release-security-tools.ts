import { execFileSync } from "node:child_process";
import { appendFile, chmod, mkdir, mkdtemp, readFile, rename, writeFile } from "node:fs/promises";
import path from "node:path";
import { setTimeout as sleep } from "node:timers/promises";

import { ciToolPin } from "./lib/ci-tool-catalog.ts";
import { resolveCiTool } from "./lib/ci-tool-resolver.ts";
import { requiredEnv } from "./lib/env.ts";
import { asRecord, parseJson } from "./lib/json.ts";
import { run } from "./lib/process.ts";

export async function installReleaseSecurityTools(): Promise<void> {
	const arch = process.env.RUNNER_ARCH;
	if (process.platform !== "linux" || (arch !== "X64" && arch !== "ARM64")) {
		throw new Error("Release security tools require a Linux X64 or ARM64 runner");
	}
	const onlyCosign = process.env.INSTALL_ONLY_COSIGN === "true";
	if (!onlyCosign && process.env.INSTALL_SYFT !== "true" && process.env.INSTALL_SYFT !== "false") {
		throw new Error("install-syft must be true or false");
	}
	const runnerTemp = requiredEnv(process.env, "RUNNER_TEMP");
	const githubPath = requiredEnv(process.env, "GITHUB_PATH");
	const directory = await mkdtemp(path.join(runnerTemp, "release-security-tools-"));
	const bin = path.join(directory, "bin");
	await mkdir(bin);
	const platform = `${process.platform}-${process.arch}`;
	const save = async (id: string, name: string, variant = platform) => {
		const pin = await ciToolPin(id, variant);
		const { bytes } = await resolveCiTool(pin);
		await writeFile(path.join(directory, name), bytes);
		return bytes;
	};
	await save("cosign-bootstrap", "cosign-bootstrap");
	const bootstrapPath = path.join(directory, "cosign-bootstrap");
	await chmod(bootstrapPath, 0o700);
	await save("cosign", "cosign-candidate");
	await save("cosign", "public.key", "key");
	await save("cosign", "keyless.sigstore.json", `${platform}-keyless`);
	await save("cosign", "kms.sigstore.json", `${platform}-kms`);
	const runTool = (program: string, args: string[]) =>
		execFileSync(program, args, { cwd: directory, stdio: "inherit" });
	runTool(bootstrapPath, [
		"verify-blob",
		"--certificate-identity=keyless@projectsigstore.iam.gserviceaccount.com",
		"--certificate-oidc-issuer=https://accounts.google.com",
		"--bundle",
		"keyless.sigstore.json",
		"cosign-candidate",
	]);
	runTool(bootstrapPath, [
		"verify-blob",
		"--key",
		"public.key",
		"--bundle",
		"kms.sigstore.json",
		"cosign-candidate",
	]);
	await chmod(path.join(directory, "cosign-candidate"), 0o700);
	await rename(path.join(directory, "cosign-candidate"), path.join(bin, "cosign"));
	runTool(path.join(bin, "cosign"), ["version"]);
	if (onlyCosign) {
		await appendFile(githubPath, `${bin}\n`);
		return;
	}
	// Grype matches the Java runtime that Syft catalogs (lib/jvm-runtime.ts), so it comes with Syft.
	for (const tool of ["syft", "grype", "trivy"] as const) {
		if (tool !== "trivy" && process.env.INSTALL_SYFT === "false") {
			continue;
		}
		// The resolver verifies the archive against its pinned SHA-256.
		const pin = await ciToolPin(tool);
		await save(tool, pin.name);
		runTool("tar", ["-xzf", path.join(directory, pin.name), "-C", bin, tool]);
		runTool(path.join(bin, tool), [tool === "trivy" ? "--version" : "version"]);
	}
	if (process.env.INSTALL_SYFT === "true") {
		const database = requiredEnv(process.env, "ADVISORY_DATABASE");
		// With "separate", the job downloads the database itself: download-scan-databases.ts.
		if (database !== "separate") {
			await downloadGrypeDatabase(path.join(bin, "grype"), database);
		}
	}
	await appendFile(githubPath, `${bin}\n`);
}

const GRYPE_ARCHIVE =
	/^https:\/\/grype\.anchore\.io\/databases\/v6\/vulnerability-db_[\w.:-]+\.tar\.zst\?checksum=sha256:[a-f\d]{64}$/u;

/** The Grype arguments that fetch the newest database, or the archive that the advisory snapshot pins. */
export function grypeDatabaseArguments(database: string, snapshot: string): string[] {
	if (database === "newest") {
		return ["db", "update"];
	}
	if (database !== "pinned") {
		throw new Error("grype-database must be newest or pinned");
	}
	const { grype } = asRecord(parseJson(snapshot), "advisory snapshot");
	// Grype checks the archive against the checksum in the URL only when the URL carries one.
	if (typeof grype !== "string" || !GRYPE_ARCHIVE.test(grype)) {
		throw new Error(
			"security/advisory-database.json must pin a Grype database archive with its SHA-256",
		);
	}
	return ["db", "import", grype];
}

/** One download per job, so concurrent scans never write the database at once. */
export async function downloadGrypeDatabase(grype: string, database: string): Promise<void> {
	const args = grypeDatabaseArguments(
		database,
		await readFile("security/advisory-database.json", "utf8"),
	);
	if (database === "pinned") {
		// A snapshot ages until its bump merges, so the scans of this job do not check its age.
		await appendFile(requiredEnv(process.env, "GITHUB_ENV"), "GRYPE_DB_VALIDATE_AGE=false\n");
	}
	for (let attempt = 1; ; attempt += 1) {
		try {
			await run(grype, args, { env: { GRYPE_CHECK_FOR_APP_UPDATE: "false" } });
			return;
		} catch (error) {
			if (attempt === 3) {
				throw error;
			}
			await sleep(attempt * 10_000);
		}
	}
}

if (import.meta.main) {
	await installReleaseSecurityTools();
}
