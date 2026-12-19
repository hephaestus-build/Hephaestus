import assert from "node:assert/strict";
import { spawnSync, type SpawnSyncReturns } from "node:child_process";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { parseDocument } from "yaml";

import { isRecord, parseJson } from "./lib/json.ts";

/** The manifest of a snapshot that is this many days old. */
const manifest = (days: number) =>
	JSON.stringify({
		annotations: {
			"org.opencontainers.image.created": new Date(Date.now() - days * 86_400_000)
				.toISOString()
				.replace(/\.\d+Z$/u, "Z"),
		},
	});

void test(
	"prepares Java metadata only when requested and fails if it cannot be prepared",
	{
		skip: process.platform === "win32",
	},
	async (context) => {
		const action = parseDocument(
			await readFile(".github/actions/download-trivy-db/action.yml", "utf8"),
		);
		const script: unknown = action.getIn(["runs", "steps", 2, "run"]);
		if (typeof script !== "string") {
			throw new TypeError("Database action has no executable step");
		}
		const directory = await mkdtemp(path.join(tmpdir(), "trivy-download-"));
		context.after(async () => rm(directory, { recursive: true, force: true }));
		await writeFile(
			path.join(directory, "trivy"),
			`#!/bin/sh
printf '%s\\n' "$*" >> "$SCAN_LOG"
case "$*" in *--download-java-db-only*) exit "$JAVA_EXIT" ;; esac
`,
			{ mode: 0o755 },
		);
		await writeFile(path.join(directory, "sleep"), "#!/bin/sh\nexit 0\n", { mode: 0o755 });
		const log = path.join(directory, "calls");
		for (const [javaDb, exit, expectedCalls] of [
			["false", "0", 1],
			["true", "0", 2],
			["true", "17", 4],
			["invalid", "0", 0],
		] as const) {
			await writeFile(log, "");
			const env = {
				...process.env,
				PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
				DATABASE: "newest",
				DATABASE_ARTIFACT: "registry",
				JAVA_DB: javaDb,
				JAVA_EXIT: exit,
				MAX_AGE_HOURS: "",
				METADATA_PATH: "",
				SCAN_LOG: log,
			};
			const expectedSuccess = exit === "0" && javaDb !== "invalid";
			const { status, stderr }: SpawnSyncReturns<string> = spawnSync("bash", ["-c", script], {
				encoding: "utf8",
				env,
			});
			assert.equal(status === 0, expectedSuccess, stderr);
			const logged = await readFile(log, "utf8");
			const calls = logged.trim().split("\n").filter(Boolean);
			assert.equal(calls.length, expectedCalls);
			if (expectedCalls > 0) {
				assert.match(calls[0] ?? "", /--download-db-only$/u);
			}
			for (const call of calls.slice(1)) {
				assert.match(call, /--download-java-db-only$/u);
			}
		}
	},
);

void test(
	"restored snapshots never fetch new advisories and still enforce freshness and Java preparation",
	{ skip: process.platform === "win32" },
	async (context) => {
		const action = parseDocument(
			await readFile(".github/actions/download-trivy-db/action.yml", "utf8"),
		);
		const validate: unknown = action.getIn(["runs", "steps", 0, "run"]);
		const prepare: unknown = action.getIn(["runs", "steps", 2, "run"]);
		assert.ok(typeof validate === "string");
		assert.ok(typeof prepare === "string");
		const directory = await mkdtemp(path.join(tmpdir(), "trivy-snapshot-"));
		context.after(async () => rm(directory, { recursive: true, force: true }));
		const db = path.join(directory, "db");
		await mkdir(db);
		const log = path.join(directory, "calls");
		await writeFile(
			path.join(directory, "trivy"),
			'#!/bin/sh\nprintf "%s\\n" "$*" >> "$SCAN_LOG"\n',
			{ mode: 0o755 },
		);
		for (const scenario of [
			{ id: "123", java: "false", age: 1, file: true, success: true },
			{ id: "123", java: "true", age: 1, file: true, success: true },
			{ id: "123", java: "false", age: 25, file: true, success: false },
			{ id: "123", java: "false", age: -1, file: true, success: false },
			{ id: "123", java: "false", age: 1, file: false, success: false },
			{ id: "", java: "false", age: 1, file: true, success: false },
			{ id: "0", java: "false", age: 1, file: true, success: false },
			{ id: "123,456", java: "false", age: 1, file: true, success: false },
			{ id: "123", java: "false", age: 25, file: true, success: true, maxAge: 48 },
			{ id: "123", java: "false", age: 49, file: true, success: false, maxAge: 48 },
		]) {
			await writeFile(log, "");
			const output = path.join(directory, "output");
			await writeFile(output, "");
			await writeFile(
				path.join(db, "metadata.json"),
				JSON.stringify({
					UpdatedAt: new Date(Date.now() - scenario.age * 3_600_000).toISOString(),
				}),
			);
			await (scenario.file
				? writeFile(path.join(db, "trivy.db"), "the immutable database")
				: rm(path.join(db, "trivy.db"), { force: true }));
			const result: SpawnSyncReturns<string> = spawnSync(
				"bash",
				["-e", "-c", `${validate}\n${prepare}`],
				{
					encoding: "utf8",
					env: {
						...process.env,
						PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
						TRIVY_CACHE_DIR: directory,
						DATABASE: "newest",
						DATABASE_ARTIFACT: scenario.id,
						JAVA_DB: scenario.java,
						MAX_AGE_HOURS: String(scenario.maxAge ?? 24),
						METADATA_PATH: "",
						GITHUB_OUTPUT: output,
						SCAN_LOG: log,
					},
				},
			);
			assert.equal(
				result.status === 0,
				scenario.success,
				`${JSON.stringify(scenario)}: ${result.stderr}`,
			);
			assert.equal(
				await readFile(output, "utf8"),
				scenario.id === "123" ? `directory=${db}\n` : "",
			);
			const calls = await readFile(log, "utf8");
			assert.doesNotMatch(calls, /--download-db-only/u);
			assert.equal(calls.includes("--download-java-db-only"), scenario.java === "true");
			if (scenario.file) {
				assert.equal(await readFile(path.join(db, "trivy.db"), "utf8"), "the immutable database");
			}
		}
		assert.equal(
			action.getIn(["runs", "steps", 1, "with", "artifact-ids"]),
			`\${{ inputs.database-artifact }}`,
		);
		assert.equal(
			action.getIn(["runs", "steps", 1, "with", "path"]),
			`\${{ steps.cache.outputs.directory }}`,
		);
		assert.equal(action.getIn(["runs", "steps", 1, "with", "merge-multiple"]), true);
		assert.equal(action.getIn(["runs", "steps", 1, "continue-on-error"]), undefined);
	},
);

void test(
	"a pinned read fetches exactly the committed snapshot and refuses a freshness bound",
	{ skip: process.platform === "win32" },
	async (context) => {
		const action = parseDocument(
			await readFile(".github/actions/download-trivy-db/action.yml", "utf8"),
		);
		const script: unknown = action.getIn(["runs", "steps", 2, "run"]);
		assert.ok(typeof script === "string");
		const directory = await mkdtemp(path.join(tmpdir(), "trivy-pinned-"));
		context.after(async () => rm(directory, { recursive: true, force: true }));
		await mkdir(path.join(directory, "security"));
		const db = path.join(directory, "db");
		await mkdir(db);
		await writeFile(
			path.join(db, "metadata.json"),
			JSON.stringify({ UpdatedAt: "2026-01-01T00:00:00Z" }),
		);
		const log = path.join(directory, "calls");
		await writeFile(
			path.join(directory, "trivy"),
			'#!/bin/sh\nprintf "%s %s\\n" "$TRIVY_DB_REPOSITORY" "$*" >> "$SCAN_LOG"\n',
			{ mode: 0o755 },
		);
		const digest = `sha256:${"a".repeat(64)}`;
		const committed = await readFile("security/advisory-database.json", "utf8");
		const newest = "ghcr.io/aquasecurity/trivy-db:2,public.ecr.aws/aquasecurity/trivy-db:2";
		for (const scenario of [
			{ database: "pinned", pin: committed, maxAge: "", read: "committed" },
			{
				database: "pinned",
				pin: { repository: "ghcr.io/aquasecurity/trivy-db", tag: "2", digest },
				maxAge: "",
				read: `ghcr.io/aquasecurity/trivy-db:2@${digest}`,
			},
			{ database: "newest", pin: committed, maxAge: "", read: newest },
			{ database: "pinned", pin: committed, maxAge: "48", read: undefined },
			{
				database: "pinned",
				pin: { repository: "ghcr.io/aquasecurity/trivy-db", tag: "2", digest: "sha256:abc" },
				maxAge: "",
				read: undefined,
			},
			{
				database: "pinned",
				pin: { repository: "public.ecr.aws/aquasecurity/trivy-db", tag: "2", digest },
				maxAge: "",
				read: undefined,
			},
			{ database: "pinned", pin: "{}", maxAge: "", read: undefined },
			{ database: "latest", pin: committed, maxAge: "", read: undefined },
		]) {
			await writeFile(log, "");
			await writeFile(
				path.join(directory, "security", "advisory-database.json"),
				typeof scenario.pin === "string" ? scenario.pin : JSON.stringify(scenario.pin),
			);
			const result: SpawnSyncReturns<string> = spawnSync("bash", ["-c", script], {
				encoding: "utf8",
				env: {
					...process.env,
					PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
					GITHUB_WORKSPACE: directory,
					TRIVY_CACHE_DIR: directory,
					TRIVY_DB_REPOSITORY: newest,
					DATABASE: scenario.database,
					DATABASE_ARTIFACT: "registry",
					JAVA_DB: "false",
					MAX_AGE_HOURS: scenario.maxAge,
					METADATA_PATH: "",
					SCAN_LOG: log,
				},
			});
			const logged = await readFile(log, "utf8");
			const calls = logged.trim().split("\n").filter(Boolean);
			if (scenario.read === undefined) {
				assert.notEqual(result.status, 0, JSON.stringify(scenario));
				assert.deepEqual(calls, [], JSON.stringify(scenario));
				continue;
			}
			assert.equal(result.status, 0, `${JSON.stringify(scenario)}: ${result.stderr}`);
			const pinned = parseJson(committed);
			assert.ok(isRecord(pinned));
			const expected =
				scenario.read === "committed"
					? `${String(pinned.repository)}:${String(pinned.tag)}@${String(pinned.digest)}`
					: scenario.read;
			assert.deepEqual(calls, [`${expected} image --timeout 90s --download-db-only`]);
		}
	},
);

void test(
	"the daily rescan fails on a snapshot that is 14 days old, or whose age it cannot read",
	{ skip: process.platform === "win32" },
	async (context) => {
		const workflow = parseDocument(await readFile(".github/workflows/rescan-images.yml", "utf8"));
		// A job that waits for a failed job is skipped, and a skipped job opens no issue.
		assert.equal(workflow.getIn(["jobs", "advisory-snapshot", "needs"]), undefined);
		for (const owner of [[], ["steps", 1]]) {
			for (const key of ["if", "continue-on-error"]) {
				assert.equal(
					workflow.getIn(["jobs", "advisory-snapshot", ...owner, key]),
					undefined,
					`${key} must not switch off the age check`,
				);
			}
		}
		const script: unknown = workflow.getIn(["jobs", "advisory-snapshot", "steps", 1, "run"]);
		if (typeof script !== "string") {
			throw new TypeError("The snapshot job has no executable step");
		}
		const directory = await mkdtemp(path.join(tmpdir(), "snapshot-age-"));
		context.after(async () => rm(directory, { recursive: true, force: true }));
		await writeFile(
			path.join(directory, "docker"),
			`#!/bin/sh
printf '%s' "$*" > "$CALLS"
printf '%s' "$MANIFEST"
exit "$INSPECT_EXIT"
`,
			{ mode: 0o755 },
		);
		const calls = path.join(directory, "calls");
		const pin = parseJson(await readFile("security/advisory-database.json", "utf8"));
		assert.ok(isRecord(pin));
		assert.ok(typeof pin.grype === "string");
		assert.match(pin.grype, /_\d{10}\.tar\.zst\?/u);
		await mkdir(path.join(directory, "security"));
		/** Writes the committed pin with a Grype archive that is this many days old. */
		const grypeAge = async (days: number) =>
			writeFile(
				path.join(directory, "security", "advisory-database.json"),
				JSON.stringify(pin).replace(
					/_\d{10}\.tar/u,
					`_${Math.floor(Date.now() / 1000 - days * 86_400)}.tar`,
				),
			);
		await grypeAge(1);
		const check = (answer: string, exit = "0"): SpawnSyncReturns<string> =>
			spawnSync("bash", ["-c", script], {
				cwd: directory,
				encoding: "utf8",
				env: {
					...process.env,
					PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
					CALLS: calls,
					INSPECT_EXIT: exit,
					MANIFEST: answer,
				},
			});
		assert.equal(check(manifest(13.9)).status, 0);
		assert.equal(
			await readFile(calls, "utf8"),
			`buildx imagetools inspect ${String(pin.repository)}@${String(pin.digest)} --raw`,
		);
		const old = check(manifest(14.1));
		assert.equal(old.status, 1);
		assert.match(old.stdout, /::error .*14 days old.*Renovate/u);
		assert.notEqual(check("{}").status, 0);
		assert.notEqual(check(manifest(1), "1").status, 0);
		await grypeAge(13.9);
		assert.equal(check(manifest(1)).status, 0);
		await grypeAge(14.1);
		assert.match(check(manifest(1)).stdout, /::error .*14 days old/u);
		await writeFile(
			path.join(directory, "security", "advisory-database.json"),
			JSON.stringify({ ...pin, grype: "https://grype.anchore.io/databases/v6/latest.json" }),
		);
		assert.notEqual(check(manifest(1)).status, 0);
	},
);
