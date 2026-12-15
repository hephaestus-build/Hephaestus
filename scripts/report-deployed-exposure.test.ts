import assert from "node:assert/strict";
import { test } from "node:test";

import { parseKev } from "./lib/kev.ts";
import {
	EXPOSURE_MARKER,
	EXPOSURE_TITLE,
	exposureFingerprint,
	exposures,
	exposureSarif,
	planExposureIssue,
	renderExposureBody,
	reportFindings,
	SARIF_TOOL,
} from "./report-deployed-exposure.ts";

const digest = `sha256:${"b".repeat(64)}`;
const subject = `ghcr.io/hephaestus-build/server@${digest}`;
const report = {
	SchemaVersion: 2,
	ArtifactName: subject,
	Results: [
		{
			Target: "layers/paketo-buildpacks_bellsoft-liberica/jre/release",
			Type: "jvm",
			Vulnerabilities: [
				{
					VulnerabilityID: "CVE-2026-114938",
					PkgName: "openjdk",
					InstalledVersion: "25.0.5.0.3+5-LTS",
					Severity: "MEDIUM",
				},
				{
					VulnerabilityID: "CVE-2026-2",
					PkgName: "openjdk",
					InstalledVersion: "25.0.5.0.3+5-LTS",
					Severity: "CRITICAL",
				},
			],
		},
		{
			Target: "Java",
			Type: "jar",
			Vulnerabilities: [
				{
					VulnerabilityID: "CVE-2026-3",
					PkgName: "guava",
					InstalledVersion: "32.1.2-jre",
					FixedVersion: "33.7.2",
					Severity: "HIGH",
				},
				{
					VulnerabilityID: "CVE-2026-4",
					PkgName: "guava",
					InstalledVersion: "32.1.2-jre",
					Severity: "LOW",
				},
			],
		},
		{ Target: "ubuntu", Type: "ubuntu" },
	],
};
const kev = parseKev({
	catalogVersion: "2026.11.17",
	vulnerabilities: [
		{
			cveID: "CVE-2026-114938",
			vulnerabilityName: "OpenJDK Base64 decoder",
			dateAdded: "2026-11-17",
			dueDate: "2026-12-08",
			knownRansomwareCampaignUse: "Unknown",
		},
	],
});
const source = "staging/server-linux-amd64";
const context = {
	detailsUrl: "https://github.com/o/r/security/code-scanning?query=tool",
	kevVersion: "2026.11.17",
	runUrl: "https://github.com/o/r/actions/runs/1",
	scannedAt: "2026-11-18T04:37:00Z",
	targets: "the deployed images",
};

void test("a KEV listing, a CRITICAL finding and a policy refusal each need a response", () => {
	const listed = exposures(
		reportFindings(report, source),
		kev,
		new Map([[digest, new Set(["server|CVE-2026-3|guava|32.1.2-jre"])]]),
	);
	assert.deepEqual(
		listed.map((item) => [item.vulnerability, item.reasons, item.kevDueDate]),
		[
			["CVE-2026-114938", ["kev"], "2026-12-08"],
			["CVE-2026-2", ["critical"], undefined],
			["CVE-2026-3", ["refused"], undefined],
		],
	);
	// A MEDIUM finding that KEV lists is urgent although no gate blocks it.
	assert.equal(listed[0]?.severity, "MEDIUM");
});

void test("the issue opens on a finding, stays quiet while the set is unchanged and closes when it clears", () => {
	const listed = exposures(reportFindings(report, source), kev, new Map());
	const body = renderExposureBody(listed, context);
	assert.deepEqual(planExposureIssue([], listed, context), {
		body,
		kind: "create",
		title: EXPOSURE_TITLE,
	});
	assert.ok(body.startsWith(`<!-- ${EXPOSURE_MARKER} ${exposureFingerprint(listed)} -->`));
	assert.deepEqual(planExposureIssue([{ number: 7, body }], listed, context), {
		issue: 7,
		kind: "unchanged",
	});
	assert.equal(planExposureIssue([{ number: 7, body }], listed.slice(1), context).kind, "update");
	assert.deepEqual(planExposureIssue([{ number: 7, body }], [], context), {
		comment:
			"No deployed image has a KEV-listed, CRITICAL or refused finding as of 2026-11-18T04:37:00Z. Closed by [this run](https://github.com/o/r/actions/runs/1).",
		issues: [7],
		kind: "close",
	});
	assert.deepEqual(planExposureIssue([{ number: 8, body: "unrelated" }], [], context), {
		kind: "none",
	});
});

void test("the public issue gives counts and the earliest due date, and names no image, host or finding", () => {
	const listed = exposures(reportFindings(report, source), kev, new Map());
	const body = renderExposureBody(listed, context);
	assert.match(body, /\| CRITICAL \| 1 \|\n\| MEDIUM \| 1 \|/u);
	assert.match(body, /known exploited: 1\. Refused by the vulnerability policy: 0\./u);
	assert.match(body, /Earliest due date: 2026-12-08, from the CISA KEV catalog\./u);
	assert.ok(body.includes(`[code scanning](${context.detailsUrl})`));
	for (const secret of [digest, "ghcr.io", "staging", "CVE-", "openjdk", "25.0.5"]) {
		assert.ok(!body.includes(secret), secret);
	}
	const unlisted = renderExposureBody(listed.slice(1), context);
	assert.match(unlisted, /Earliest due date: none, because CISA lists none of them\./u);
});

void test("the issue tracked under the earlier marker is left alone", () => {
	const listed = exposures(reportFindings(report, source), kev, new Map());
	const earlier = {
		number: 4,
		body: "<!-- hephaestus:deployed-image-exposure 0123456789abcdef -->",
	};
	assert.equal(planExposureIssue([earlier], listed, context).kind, "create");
	assert.deepEqual(planExposureIssue([earlier], [], context), { kind: "none" });
});

void test("code scanning gets each finding once per report, and a finding on two hosts counts once", () => {
	const listed = exposures(
		[...reportFindings(report, source), ...reportFindings(report, "production/server-linux-amd64")],
		kev,
		new Map(),
	);
	assert.deepEqual(listed[0]?.sources, ["production/server-linux-amd64", source]);
	assert.match(renderExposureBody(listed, context), /\| CRITICAL \| 1 \|/u);
	const sarif = exposureSarif(listed, context);
	const run = sarif.runs.at(0);
	assert.ok(run !== undefined);
	assert.equal(run.tool.driver.name, SARIF_TOOL);
	assert.equal(run.automationDetails.id, "deployed-images/");
	assert.deepEqual(
		run.tool.driver.rules.map((rule) => rule.id),
		["CVE-2026-114938", "CVE-2026-2"],
	);
	assert.deepEqual(
		run.results.map((result) => [
			result.ruleId,
			result.level,
			result.locations[0]?.physicalLocation.artifactLocation.uri,
		]),
		[
			["CVE-2026-114938", "warning", "deployed/production/server-linux-amd64"],
			["CVE-2026-114938", "warning", `deployed/${source}`],
			["CVE-2026-2", "error", "deployed/production/server-linux-amd64"],
			["CVE-2026-2", "error", `deployed/${source}`],
		],
	);
	assert.match(run.results[1]?.message.text ?? "", new RegExp(`${subject} \\(${source}\\)`, "u"));
	const fingerprints = run.results.map(
		(result) => result.partialFingerprints.primaryLocationLineHash,
	);
	assert.equal(new Set(fingerprints).size, 4);
	assert.deepEqual(exposureSarif([], context).runs[0]?.results, []);
});
