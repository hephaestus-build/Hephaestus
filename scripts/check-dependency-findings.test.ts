import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { BOUND_DAYS, findings, judge } from "./check-dependency-findings.ts";

const now = Date.parse("2026-12-01T12:00:00Z");
const day = 86_400_000;

const vulnerability = (id: string, packageName: string, version: string, published?: string) => ({
	VulnerabilityID: id,
	PkgName: packageName,
	InstalledVersion: version,
	FixedVersion: "9.9.9",
	Severity: "CRITICAL",
	...(published === undefined ? {} : { PublishedDate: published }),
});

const report = (...results: { Target: string; Vulnerabilities?: unknown[] }[]) => ({
	SchemaVersion: 2,
	Results: results,
});

const fresh = new Date(now - 2 * day).toISOString();
const old = new Date(now - (BOUND_DAYS + 1) * day).toISOString();
const atBound = new Date(now - BOUND_DAYS * day).toISOString();

const crossSpawn = (version: string, published = fresh) => ({
	Target: "docker/agents/practice-scripts/pnpm-lock.yaml",
	Vulnerabilities: [vulnerability("CVE-2026-137199", "cross-spawn", version, published)],
});

const names = (list: { advisory: string; packageName: string }[]) =>
	list.map((finding) => `${finding.advisory} ${finding.packageName}`);

void test("without a base, every finding fails: the Version PR judges the whole tree", () => {
	const verdict = judge(findings(report(crossSpawn("7.0.6"))), undefined, now);
	assert.deepEqual(names(verdict.introduced), ["CVE-2026-137199 cross-spawn"]);
	assert.deepEqual(verdict.reported, []);
});

void test("a finding the base already has, under an advisory from the last seven days, is reported", () => {
	const head = findings(report(crossSpawn("7.0.6")));
	const verdict = judge(head, findings(report(crossSpawn("7.0.6"))), now);
	assert.deepEqual(verdict, { introduced: [], expired: [], reported: head });
});

void test("a finding the base already has fails once its advisory is older than the bound", () => {
	for (const published of [old, atBound]) {
		const head = findings(report(crossSpawn("7.0.6", published)));
		const verdict = judge(head, head, now);
		assert.deepEqual(names(verdict.expired), ["CVE-2026-137199 cross-spawn"], published);
		assert.deepEqual(verdict.reported, []);
	}
});

void test("an advisory without a publication date cannot become a report", () => {
	const head = findings(
		report({
			Target: "pnpm-lock.yaml",
			Vulnerabilities: [vulnerability("GHSA-xxxx", "left-pad", "1.0.0")],
		}),
	);
	assert.deepEqual(names(judge(head, head, now).expired), ["GHSA-xxxx left-pad"]);
});

void test("a change fails on a finding it introduces, however new the advisory", () => {
	const head = findings(
		report(crossSpawn("7.0.6"), {
			Target: "webapp/pnpm-lock.yaml",
			Vulnerabilities: [vulnerability("CVE-2026-1", "cross-spawn", "7.0.6", fresh)],
		}),
	);
	const verdict = judge(head, findings(report(crossSpawn("7.0.6"))), now);
	// The same package in another lockfile is new exposure.
	assert.deepEqual(names(verdict.introduced), ["CVE-2026-1 cross-spawn"]);
	assert.deepEqual(names(verdict.reported), ["CVE-2026-137199 cross-spawn"]);
});

void test("moving an affected package to another affected version introduces nothing", () => {
	const verdict = judge(
		findings(report(crossSpawn("7.0.5"))),
		findings(report(crossSpawn("7.0.6"))),
		now,
	);
	assert.deepEqual(verdict.introduced, []);
	assert.deepEqual(names(verdict.reported), ["CVE-2026-137199 cross-spawn"]);
});

void test("the fix passes, and a finding listed twice is judged once", () => {
	assert.deepEqual(judge([], findings(report(crossSpawn("7.0.6"))), now), {
		introduced: [],
		expired: [],
		reported: [],
	});
	const twice = findings(report(crossSpawn("7.0.6"), crossSpawn("7.0.6")));
	assert.equal(judge(twice, undefined, now).introduced.length, 1);
});

void test("a malformed report fails instead of passing empty", () => {
	for (const value of [null, { Results: "x" }, report({ Target: "a", Vulnerabilities: [{}] })]) {
		assert.throws(() => findings(value));
	}
	assert.deepEqual(findings(report({ Target: "clean.lock" })), []);
	assert.deepEqual(findings({ SchemaVersion: 2 }), []);
});

void test("the CLI exits on the verdict and writes the summary", async (t) => {
	const directory = await mkdtemp(path.join(tmpdir(), "dependency-findings-"));
	t.after(async () => rm(directory, { recursive: true, force: true }));
	const headFile = path.join(directory, "head.json");
	const baseFile = path.join(directory, "base.json");
	const summary = path.join(directory, "summary.md");
	const recent = new Date(Date.now() - day).toISOString();
	await writeFile(headFile, JSON.stringify(report(crossSpawn("7.0.6", recent))));
	await writeFile(baseFile, JSON.stringify(report(crossSpawn("7.0.6", recent))));
	const run = (...files: string[]) =>
		spawnSync(process.execPath, [path.resolve("scripts/check-dependency-findings.ts"), ...files], {
			encoding: "utf8",
			timeout: 10_000,
			env: { ...process.env, GITHUB_STEP_SUMMARY: summary },
		});
	const compared = run(headFile, baseFile);
	assert.equal(compared.status, 0, compared.stderr);
	assert.match(compared.stdout, /::warning title=Advisory on the base::CVE-2026-137199/u);
	assert.match(await readFile(summary, "utf8"), /reported, not failed/u);
	const strict = run(headFile);
	assert.equal(strict.status, 1, strict.stderr);
	assert.match(strict.stdout, /In the tree: these fail the check/u);
});
