import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { isRecord, parseJson } from "./lib/json.ts";
import { downloadGrypeDatabase, grypeDatabaseArguments } from "./setup-release-security-tools.ts";

const snapshot = await readFile("security/advisory-database.json", "utf8");

void test(
	"only a successful Java index download lets both platforms read it together",
	{ skip: process.platform === "win32" },
	async (context) => {
		const directory = await mkdtemp(path.join(tmpdir(), "scan-databases-"));
		context.after(async () => rm(directory, { recursive: true, force: true }));
		const env = path.join(directory, "env");
		await writeFile(path.join(directory, "grype"), "#!/bin/sh\nexit 0\n", { mode: 0o755 });
		await writeFile(path.join(directory, "trivy"), '#!/bin/sh\nexit "$INDEX_STATUS"\n', {
			mode: 0o755,
		});
		for (const status of ["0", "1"]) {
			await writeFile(env, "");
			const result = spawnSync(process.execPath, ["scripts/download-scan-databases.ts"], {
				encoding: "utf8",
				env: {
					...process.env,
					PATH: directory,
					GITHUB_ENV: env,
					ADVISORY_DATABASE: "newest",
					INDEX_STATUS: status,
				},
			});
			assert.equal(result.status, 0, result.stderr);
			assert.equal(
				await readFile(env, "utf8"),
				status === "0" ? "TRIVY_SKIP_JAVA_DB_UPDATE=true\n" : "",
			);
		}
	},
);

void test(
	"a pinned read imports exactly the committed Grype archive, and only it turns off the age check",
	{ skip: process.platform === "win32" },
	async (context) => {
		const committed = parseJson(snapshot);
		assert.ok(isRecord(committed));
		const directory = await mkdtemp(path.join(tmpdir(), "grype-database-"));
		const before = process.env.GITHUB_ENV;
		context.after(async () => {
			process.env.GITHUB_ENV = before;
			if (before === undefined) {
				delete process.env.GITHUB_ENV;
			}
			await rm(directory, { recursive: true, force: true });
		});
		const grype = path.join(directory, "grype");
		const calls = path.join(directory, "calls");
		await writeFile(grype, `#!/bin/sh\nprintf '%s' "$*" > '${calls}'\n`, { mode: 0o755 });
		process.env.GITHUB_ENV = path.join(directory, "env");
		for (const [database, call, environment] of [
			["newest", "db update", ""],
			["pinned", `db import ${String(committed.grype)}`, "GRYPE_DB_VALIDATE_AGE=false\n"],
		] as const) {
			await writeFile(process.env.GITHUB_ENV, "");
			await downloadGrypeDatabase(grype, database);
			assert.equal(await readFile(calls, "utf8"), call);
			assert.equal(await readFile(process.env.GITHUB_ENV, "utf8"), environment);
		}
	},
);

void test("a pin without a checksum, or from another host, is refused", () => {
	const archive = "vulnerability-db_v6.1.11_2026-12-18T00:18:29Z_1797574806.tar.zst";
	const checksum = `?checksum=sha256:${"a".repeat(64)}`;
	const root = "https://grype.anchore.io/databases/v6/";
	assert.doesNotThrow(() =>
		grypeDatabaseArguments("pinned", JSON.stringify({ grype: `${root}${archive}${checksum}` })),
	);
	for (const grype of [
		undefined,
		`${root}${archive}`,
		`${root}${archive}?checksum=sha256:abc`,
		`${root}${archive}${checksum}&checksum=false`,
		`${root}latest.json${checksum}`,
		`https://grype.anchore.io/databases/v5/${archive}${checksum}`,
		`https://example.org/databases/v6/${archive}${checksum}`,
	]) {
		assert.throws(() => grypeDatabaseArguments("pinned", JSON.stringify({ grype })), /SHA-256/u);
	}
	assert.throws(() => grypeDatabaseArguments("latest", snapshot), /newest or pinned/u);
});
