import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { after, test } from "node:test";

import { evidencePatterns, judgeArchivedRelease } from "./check-policy-against-release.ts";

const release = "v1.0.0-rc.29";
const digest = `sha256:${"a".repeat(64)}`;
const repository = "ghcr.io/hephaestus-build/webapp";
const now = new Date("2026-12-18T00:00:00Z");
const finding = {
	FixedVersion: "2",
	InstalledVersion: "1",
	PkgName: "lib",
	Severity: "HIGH",
	VulnerabilityID: "CVE-1",
};
const exception = {
	digest,
	evidence: "https://github.com/example/project/issues/1",
	expires: "2027-01-15T00:00:00Z",
	image: "webapp",
	installedVersion: "1",
	justification: "not reachable in the deployed configuration",
	justificationCategory: "vulnerable_code_not_in_execute_path",
	owner: "@security",
	package: "lib",
	platform: "linux/amd64",
	status: "not_affected",
	vulnerability: "CVE-1",
};
const policy = (exceptions: unknown[]) => ({
	componentInventories: [],
	exceptions,
	goAdvisories: [],
	schemaVersion: 3,
});

/** A release bundle with one image on both platforms, its checksums real and its signature check stubbed. */
async function bundle(unsigned: string[] = []) {
	const directory = await mkdtemp(path.join(tmpdir(), "policy-against-release-"));
	after(async () => rm(directory, { recursive: true, force: true }));
	const evidence = path.join(directory, "evidence");
	const bin = path.join(directory, "bin");
	await mkdir(evidence);
	await mkdir(bin);
	const all: Record<string, unknown> = {
		"manifest.json": {
			schemaVersion: 1,
			release,
			commit: "b".repeat(40),
			subjects: ["linux/amd64", "linux/arm64"].map((platform) => ({
				image: "webapp",
				repository,
				provenance: "first-party",
				indexDigest: digest,
				platform,
				digest,
			})),
		},
		"release-images.json": { schemaVersion: 1, images: ["webapp"], upstream: [] },
		"webapp-linux-amd64.trivy.json": {
			SchemaVersion: 2,
			ArtifactName: `${repository}@${digest}`,
			Results: [{ Vulnerabilities: [finding] }],
		},
		"webapp-linux-arm64.trivy.json": {
			SchemaVersion: 2,
			ArtifactName: `${repository}@${digest}`,
			Results: [],
		},
	};
	const sums: string[] = [];
	for (const [name, value] of Object.entries(all)) {
		const bytes = JSON.stringify(value);
		await writeFile(path.join(evidence, name), bytes);
		if (!unsigned.includes(name)) {
			sums.push(`${createHash("sha256").update(bytes).digest("hex")}  ${name}`);
		}
	}
	await writeFile(path.join(evidence, "SHA256SUMS"), `${sums.join("\n")}\n`);
	await writeFile(path.join(evidence, "SHA256SUMS.sigstore.json"), "{}");
	await writeFile(path.join(bin, "cosign"), "#!/bin/sh\nexit 0\n", { mode: 0o755 });
	return { evidence, bin };
}

async function judge(evidence: string, bin: string, value: unknown, selected = release) {
	const pathBefore = process.env.PATH;
	process.env.PATH = `${bin}${path.delimiter}${pathBefore ?? ""}`;
	try {
		return await judgeArchivedRelease(evidence, selected, value, now, () => {
			throw new Error("no advisory is fetched");
		});
	} finally {
		process.env.PATH = pathBefore;
	}
}

const posixOnly = { skip: process.platform === "win32" };

void test(
	"a policy that keeps the release's exception accepts its archived report",
	posixOnly,
	async () => {
		const { evidence, bin } = await bundle();
		assert.deepEqual(await judge(evidence, bin, policy([exception])), {
			release,
			subjects: 2,
			errors: [],
			refusals: [],
		});
	},
);

void test(
	"a policy that drops an exception the release still needs refuses it",
	posixOnly,
	async () => {
		// #4778 removed exceptions that matched no pin of main, but the supported release still ran them.
		const { evidence, bin } = await bundle();
		const result = await judge(evidence, bin, policy([]));
		assert.deepEqual(result.refusals, ["linux/amd64 webapp|CVE-1|lib|1"]);
		const lapsed = await judge(
			evidence,
			bin,
			policy([{ ...exception, expires: "2026-12-01T00:00:00Z" }]),
		);
		assert.deepEqual(lapsed.refusals, ["linux/amd64 webapp|CVE-1|lib|1"]);
		assert.notDeepEqual(lapsed.errors, []);
	},
);

void test(
	"an archived report that its signed checksum does not match is not judged",
	posixOnly,
	async () => {
		const { evidence, bin } = await bundle();
		await writeFile(
			path.join(evidence, "webapp-linux-amd64.trivy.json"),
			JSON.stringify({ SchemaVersion: 2, ArtifactName: `${repository}@${digest}`, Results: [] }),
		);
		await assert.rejects(judge(evidence, bin, policy([])), /sha256sum failed/u);
	},
);

void test("a report that the signed checksums do not cover is not judged", posixOnly, async () => {
	const { evidence, bin } = await bundle(["webapp-linux-amd64.trivy.json"]);
	await assert.rejects(
		judge(evidence, bin, policy([])),
		/SHA256SUMS does not cover webapp-linux-amd64\.trivy\.json/u,
	);
});

void test("the download adds a Syft inventory only for an image that a component exception binds", () => {
	const patterns = evidencePatterns(
		policy([exception, { ...exception, image: "server", componentInventory: "server-go" }]),
	);
	assert.ok(patterns.includes("*.trivy.json"));
	assert.ok(patterns.includes("server-linux-*.syft.json"));
	assert.ok(
		!patterns.some((pattern) => pattern.startsWith("webapp-") && pattern.endsWith(".syft.json")),
	);
});

void test(
	"a bundle whose manifest names another release than the one selected is refused",
	posixOnly,
	async () => {
		const { evidence, bin } = await bundle();
		await assert.rejects(
			judge(evidence, bin, policy([exception]), "v1.0.0-rc.28"),
			/the release manifest does not evidence v1\.0\.0-rc\.28/u,
		);
	},
);
