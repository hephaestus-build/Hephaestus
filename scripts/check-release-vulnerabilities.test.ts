import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import { existsSync } from "node:fs";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import nodePath from "node:path";
import { test } from "node:test";
import {
	advisoryFile,
	evaluate,
	fetchGoAdvisory,
	renderSummary,
} from "./check-release-vulnerabilities.ts";

import { isRecord } from "./lib/json.ts";
import { webAppArtifact } from "./lib/web-app-scan.ts";

const finding = {
	FixedVersion: "2",
	InstalledVersion: "1",
	PkgName: "lib",
	Severity: "HIGH",
	VulnerabilityID: "CVE-1",
};
const report = { Results: [{ Vulnerabilities: [finding] }] };
const policy = { componentInventories: [], exceptions: [], goAdvisories: [], schemaVersion: 3 };
const digest = `sha256:${"a".repeat(64)}`;
const subject = { digest, platform: "linux/amd64", reference: `registry.example/server@${digest}` };
const now = new Date("2026-09-01T00:00:00Z");

await test("rejects a high vulnerability without a disposition", () => {
	assert.deepEqual(evaluate("server", report, policy).rejected, ["server|CVE-1|lib|1"]);
});

await test("reports but does not reject a high vulnerability with no upstream fix", () => {
	for (const unfixable of [
		{ ...finding, FixedVersion: "" },
		{ ...finding, FixedVersion: "   " },
		Object.fromEntries(Object.entries(finding).filter(([field]) => field !== "FixedVersion")),
	]) {
		const result = evaluate("server", { Results: [{ Vulnerabilities: [unfixable] }] }, policy);
		assert.deepEqual(result.rejected, []);
		assert.deepEqual(result.highCritical, ["server|CVE-1|lib|1"]);
		assert.deepEqual(result.errors, []);
	}
	const mixed = evaluate(
		"server",
		{
			Results: [
				{
					Vulnerabilities: [
						finding,
						{ ...finding, PkgName: "other", VulnerabilityID: "CVE-2", FixedVersion: "" },
						{ ...finding, PkgName: "third", VulnerabilityID: "CVE-3", Severity: "CRITICAL" },
					],
				},
			],
		},
		policy,
	);
	assert.deepEqual(mixed.rejected, ["server|CVE-1|lib|1", "server|CVE-3|third|1"]);
	assert.deepEqual(mixed.highCritical, [
		"server|CVE-1|lib|1",
		"server|CVE-2|other|1",
		"server|CVE-3|third|1",
	]);
});

await test("rejects a report whose fixed version is not a string", () => {
	assert.throws(
		() =>
			evaluate(
				"server",
				{ Results: [{ Vulnerabilities: [{ ...finding, FixedVersion: 2 }] }] },
				policy,
			),
		/FixedVersion must be a string/u,
	);
});

await test("accepts an owned, justified, unexpired exception", () => {
	const exceptions = [
		{
			digest,
			evidence: "https://github.com/example/project/issues/1",
			expires: "2026-10-01T00:00:00Z",
			image: "server",
			installedVersion: "1",
			justification: "not reachable in the deployed configuration",
			justificationCategory: "vulnerable_code_not_in_execute_path",
			owner: "@security",
			package: "lib",
			platform: "linux/amd64",
			status: "not_affected",
			vulnerability: "CVE-1",
		},
	];
	assert.deepEqual(
		evaluate(
			"server",
			{ ...report, ArtifactName: subject.reference },
			{ ...policy, exceptions },
			now,
			subject,
		).rejected,
		[],
	);
	assert.deepEqual(
		evaluate(
			"server",
			{ ...report, ArtifactName: subject.reference },
			{ ...policy, exceptions: [{ ...exceptions[0], installedVersion: "0" }] },
			now,
			subject,
		).rejected,
		["server|CVE-1|lib|1"],
	);
});

await test("matches an exception only on the exact platform manifest it names, and every other field", () => {
	const exception = {
		digest,
		evidence: "https://github.com/example/project/issues/1",
		expires: "2026-10-01T00:00:00Z",
		image: "server",
		installedVersion: "1",
		justification: "not reachable in the deployed configuration",
		justificationCategory: "vulnerable_code_not_in_execute_path",
		owner: "@security",
		package: "lib",
		platform: "linux/amd64",
		status: "not_affected",
		vulnerability: "CVE-1",
	};
	const rejectedWith = (override: Partial<typeof exception>): string[] =>
		evaluate(
			"server",
			{ ...report, ArtifactName: subject.reference },
			{ ...policy, exceptions: [{ ...exception, ...override }] },
			now,
			subject,
		).rejected;
	assert.deepEqual(rejectedWith({}), []);
	// A rebuilt image is a different manifest: the same package versions do not carry the review over.
	assert.deepEqual(rejectedWith({ digest: `sha256:${"b".repeat(64)}` }), ["server|CVE-1|lib|1"]);
	assert.deepEqual(
		evaluate("server", report, { ...policy, exceptions: [exception] }, now).rejected,
		["server|CVE-1|lib|1"],
		"without a subject no exception can be bound",
	);
	for (const override of [
		{ image: "other" },
		{ platform: "linux/arm64" },
		{ package: "other" },
		{ installedVersion: "0" },
		{ vulnerability: "CVE-2" },
	] satisfies Partial<typeof exception>[]) {
		assert.deepEqual(rejectedWith(override), ["server|CVE-1|lib|1"], JSON.stringify(override));
	}
	// Two supported digests of one image each keep their own reviewed row, and each scan passes with its own.
	const subjectAt = (hex: string) => {
		const at = `sha256:${hex.repeat(64)}`;
		return { ...subject, digest: at, reference: `registry.example/server@${at}` };
	};
	const older = subjectAt("b");
	const both = { ...policy, exceptions: [exception, { ...exception, digest: older.digest }] };
	for (const scanned of [subject, older]) {
		const result = evaluate(
			"server",
			{ ...report, ArtifactName: scanned.reference },
			both,
			now,
			scanned,
		);
		assert.deepEqual(result.errors, [], scanned.digest);
		assert.deepEqual(result.rejected, [], scanned.digest);
	}
	// An unreviewed third digest is refused, and an exact duplicate row is still an error.
	const third = subjectAt("c");
	assert.deepEqual(
		evaluate("server", { ...report, ArtifactName: third.reference }, both, now, third).rejected,
		["server|CVE-1|lib|1"],
	);
	assert.match(
		evaluate(
			"server",
			{ ...report, ArtifactName: subject.reference },
			{ ...policy, exceptions: [exception, { ...exception }] },
			now,
			subject,
		).errors.join("\n"),
		/duplicate exception: server\|linux\/amd64\|CVE-1\|lib\|1\|sha256:a{64}/u,
	);
});

await test("rejects expired and malformed exceptions", () => {
	const exceptions = [
		{
			digest,
			evidence: "https://github.com/example/project/issues/1",
			expires: "2020-01-01T00:00:00Z",
			image: "server",
			installedVersion: "1",
			justification: "reviewed",
			owner: "@security",
			package: "lib",
			platform: "linux/amd64",
			status: "affected",
			vulnerability: "CVE-1",
		},
	];
	assert.match(
		evaluate("server", report, { ...policy, exceptions }, new Date("2021-01-01")).errors[0] ?? "",
		/expired/u,
	);
	assert.throws(() => evaluate("server", {}, policy), /malformed Trivy report/u);
	assert.throws(
		() => evaluate("server", { SchemaVersion: 2, ArtifactName: "x", Results: {} }, policy),
		/malformed Trivy report/u,
	);
	assert.throws(
		() =>
			evaluate(
				"server",
				{ SchemaVersion: 2, ArtifactName: "x", Metadata: { OS: { Family: "debian" } } },
				policy,
			),
		/malformed Trivy report/u,
	);
	// Trivy writes no Results for an image without a package it can analyze.
	assert.deepEqual(
		evaluate("server", { SchemaVersion: 2, ArtifactName: "x" }, policy).rejected,
		[],
	);
	assert.throws(
		() => evaluate("server", { Results: [{ Vulnerabilities: [{ Severity: "HIGH" }] }] }, policy),
		/InstalledVersion must be a string/u,
	);
	assert.match(
		evaluate("server", report, {
			...policy,
			exceptions: [exceptions[0], exceptions[0]],
		}).errors.join("\n"),
		/duplicate exception/u,
	);
	assert.match(
		evaluate(
			"server",
			report,
			{
				...policy,
				exceptions: [{ ...exceptions[0], expires: "2027-01-01T00:00:00Z" }],
			},
			now,
		).errors.join("\n"),
		/90-day limit/u,
	);
	assert.match(
		evaluate(
			"server",
			{ ...report, ArtifactName: "registry.example/server@sha256:wrong" },
			policy,
			new Date(),
			subject,
		).errors.join("\n"),
		/Trivy report is for/u,
	);
});

await test("a web app report names the image that it came from, never a scratch directory", () => {
	const webApp = { ...subject, reference: webAppArtifact(subject.reference) };
	assert.deepEqual(
		evaluate("server", { ...report, ArtifactName: webApp.reference }, policy, new Date(), webApp)
			.errors,
		[],
	);
	for (const artifact of [subject.reference, "/tmp/web-app-x/web-app"]) {
		assert.match(
			evaluate(
				"server",
				{ ...report, ArtifactName: artifact },
				policy,
				new Date(),
				webApp,
			).errors.join("\n"),
			/Trivy report is for/u,
		);
	}
});

await test("holds a not_affected exception to one of CISA's five justifications", () => {
	const exception = {
		digest,
		evidence: "https://github.com/example/project/issues/1",
		expires: "2026-10-01T00:00:00Z",
		image: "server",
		installedVersion: "1",
		justification: "the vulnerable parser is never handed untrusted input",
		justificationCategory: "vulnerable_code_cannot_be_controlled_by_adversary",
		owner: "@security",
		package: "lib",
		platform: "linux/amd64",
		status: "not_affected",
		vulnerability: "CVE-1",
	};
	const errorsWith = (override: Partial<typeof exception>): string =>
		evaluate(
			"server",
			report,
			{ ...policy, exceptions: [{ ...exception, ...override }] },
			now,
		).errors.join("\n");

	for (const category of [
		"component_not_present",
		"vulnerable_code_not_present",
		"vulnerable_code_not_in_execute_path",
		"vulnerable_code_cannot_be_controlled_by_adversary",
		"inline_mitigations_already_exist",
	]) {
		assert.equal(errorsWith({ justificationCategory: category }), "", category);
	}

	assert.throws(
		() => errorsWith({ justificationCategory: "not_reachable" }),
		/malformed vulnerability policy/u,
	);
	const { justificationCategory: _omitted, ...uncategorised } = exception;
	assert.match(
		evaluate("server", report, { ...policy, exceptions: [uncategorised] }, now).errors.join("\n"),
		/not_affected exception must name a justification category: CVE-1/u,
	);
	assert.match(
		errorsWith({ status: "affected" }),
		/affected exception must not name a justification category: CVE-1/u,
	);
	assert.equal(
		evaluate(
			"server",
			report,
			{ ...policy, exceptions: [{ ...uncategorised, status: "affected" }] },
			now,
		).errors.join("\n"),
		"",
	);
});

await test("refuses an exception whose justification is blank", () => {
	const exception = {
		digest,
		evidence: "https://github.com/example/project/issues/1",
		expires: "2026-10-01T00:00:00Z",
		image: "server",
		installedVersion: "1",
		justification: "risk accepted pending an upgrade",
		owner: "@security",
		package: "lib",
		platform: "linux/amd64",
		status: "affected",
		vulnerability: "CVE-1",
	};
	const errorsWith = (justification: string): string =>
		evaluate(
			"server",
			report,
			{ ...policy, exceptions: [{ ...exception, justification }] },
			now,
		).errors.join("\n");

	assert.equal(errorsWith(exception.justification), "");
	for (const blank of ["", " \n\t"]) {
		assert.match(errorsWith(blank), /exception is missing .*justification/u, JSON.stringify(blank));
	}
});

await test("names the rejected findings in the run summary", () => {
	const rendered = renderSummary(
		{ digest, image: "server", platform: "linux/amd64" },
		evaluate(
			"server",
			{
				Results: [
					{
						Vulnerabilities: [finding, { ...finding, VulnerabilityID: "CVE-2", FixedVersion: "" }],
					},
				],
			},
			policy,
		),
	);
	assert.match(rendered, /server \(linux\/amd64\): fail/u);
	assert.match(rendered, /2 HIGH\/CRITICAL, 1 rejected/u);
	assert.match(rendered, /\| CVE-1 \| lib \| 1 \|/u);
	assert.doesNotMatch(rendered, /\| CVE-2 \|/u);

	const clean = renderSummary(
		{ digest, image: "server", platform: "linux/amd64" },
		evaluate("server", { Results: [] }, policy),
	);
	assert.match(clean, /server \(linux\/amd64\): pass/u);
	assert.doesNotMatch(clean, /\| Vulnerability \|/u);
});

await test("rejects malformed severities rather than treating them as below HIGH", () => {
	for (const severity of ["high", "CRITCAL", " ", 4, null]) {
		assert.throws(
			() =>
				evaluate(
					"server",
					{ Results: [{ Vulnerabilities: [{ ...finding, Severity: severity }] }] },
					policy,
				),
			/Severity/u,
		);
	}
	for (const severity of ["UNKNOWN", "LOW", "MEDIUM", "HIGH", "CRITICAL"]) {
		const result = evaluate(
			"server",
			{ Results: [{ Vulnerabilities: [{ ...finding, Severity: severity }] }] },
			policy,
		);
		assert.equal(result.rejected.length, ["HIGH", "CRITICAL"].includes(severity) ? 1 : 0);
	}
});

const HELPER = "/usr/local/bin/helper";
const LAUNCHER = "/usr/local/bin/launcher";
const rebuilt = `sha256:${"c".repeat(64)}`;
const rebuiltSubject = {
	digest: rebuilt,
	platform: "linux/amd64",
	reference: `registry.example/server@${rebuilt}`,
};
const goFinding = {
	...finding,
	PkgName: "stdlib",
	InstalledVersion: "1.25.0",
	VulnerabilityID: "CVE-9",
};
const goResults = [
	{ Target: "usr/local/bin/helper", Type: "gobinary", Vulnerabilities: [goFinding] },
	{ Target: "usr/local/bin/launcher", Type: "gobinary" },
	{ Target: "app/server.jar", Type: "jar" },
];
/** The reviewed manifest the inventory was captured from; the rebuilt subject is another one. */
const inventory = {
	id: "server-amd64-go",
	image: "server",
	platform: "linux/amd64",
	captureDigest: digest,
	files: [
		{ path: HELPER, sha256: "1".repeat(64) },
		{ path: LAUNCHER, sha256: "2".repeat(64) },
	],
};
const ADVISORY = "GO-2026-0001";
/** Published advisory bytes as served, hashed before anything parses them. */
const advisoryText = (document: Record<string, unknown>) => Buffer.from(JSON.stringify(document));
const advisoryRaw = advisoryText({
	id: ADVISORY,
	aliases: ["CVE-9"],
	affected: [{ package: { name: "stdlib", ecosystem: "Go" } }],
});
const sha256 = (bytes: Uint8Array) => createHash("sha256").update(bytes).digest("hex");
const absence = {
	componentInventory: inventory.id,
	digest,
	goAdvisory: ADVISORY,
	evidence: "https://github.com/example/project/issues/9",
	expires: "2026-10-01T00:00:00Z",
	image: "server",
	installedVersion: "1.25.0",
	justification: "the vulnerable function is not linked into either binary",
	justificationCategory: "vulnerable_code_not_present",
	owner: "@security",
	package: "stdlib",
	platform: "linux/amd64",
	status: "not_affected",
	vulnerability: "CVE-9",
};
const goEvidence = {
	digest: rebuilt,
	platform: "linux/amd64",
	goBinaries: new Set([HELPER, LAUNCHER]),
	sha256: new Map<string, string | null>([
		[HELPER, "1".repeat(64)],
		[LAUNCHER, "2".repeat(64)],
		// The JAR beside them changed with the rebuild; it is not Go and not part of the identity.
		["/app/server.jar", "9".repeat(64)],
	]),
};

function componentRejected(
	change: {
		results?: unknown[];
		evidence?: typeof goEvidence | undefined;
		exception?: Record<string, unknown>;
		subject?: typeof rebuiltSubject;
		advisory?: Uint8Array | undefined;
		reviewedSha256?: string;
	} = {},
): string[] {
	const subjectUsed = change.subject ?? rebuiltSubject;
	const raw = "advisory" in change ? change.advisory : advisoryRaw;
	return evaluate(
		"server",
		{ ArtifactName: subjectUsed.reference, Results: change.results ?? goResults },
		{
			...policy,
			componentInventories: [inventory],
			goAdvisories: [{ id: ADVISORY, sha256: change.reviewedSha256 ?? sha256(advisoryRaw) }],
			exceptions: [{ ...absence, ...change.exception }],
		},
		now,
		subjectUsed,
		{
			evidence: "evidence" in change ? change.evidence : goEvidence,
			advisories: raw === undefined ? new Map() : new Map([[ADVISORY, raw]]),
		},
	).rejected;
}

await test("lets a reviewed code-absence claim follow byte-identical Go binaries into a rebuilt image", () => {
	assert.deepEqual(componentRejected(), []);
});

await test("lets a reviewed unreached-code claim follow only byte-identical Go binaries", () => {
	const exception = { justificationCategory: "vulnerable_code_not_in_execute_path" };
	assert.deepEqual(componentRejected({ exception }), []);
	const changed = {
		...goEvidence,
		sha256: new Map(goEvidence.sha256).set(LAUNCHER, "3".repeat(64)),
	};
	assert.notDeepEqual(componentRejected({ exception, evidence: changed }), []);
	// Without the inventory the claim binds to its reviewed manifest, which a rebuild never matches.
	assert.notDeepEqual(
		componentRejected({
			exception: { ...exception, componentInventory: undefined, goAdvisory: undefined },
		}),
		[],
	);
});

await test("withholds component reuse unless every Go binary is the reviewed one", () => {
	const blocked = ["server|CVE-9|stdlib|1.25.0"];
	const withHash = (path: string, hash: string | null) => ({
		...goEvidence,
		sha256: new Map([...goEvidence.sha256, [path, hash]]),
	});
	const cases: [string, Parameters<typeof componentRejected>[0]][] = [
		["no Syft evidence", { evidence: undefined }],
		["evidence of another manifest", { evidence: { ...goEvidence, digest } }],
		["changed bytes under the same compiler", { evidence: withHash(HELPER, "3".repeat(64)) }],
		["a file digest Syft did not record", { evidence: withHash(LAUNCHER, null) }],
		[
			"a missing file digest",
			{
				evidence: {
					...goEvidence,
					sha256: new Map([...goEvidence.sha256].filter(([path]) => path !== LAUNCHER)),
				},
			},
		],
		[
			"a new Go binary without findings",
			{ results: [...goResults, { Target: "usr/bin/extra", Type: "gobinary" }] },
		],
		[
			"a new Go binary only Syft catalogued",
			{ evidence: { ...goEvidence, goBinaries: new Set([HELPER, LAUNCHER, "/usr/bin/extra"]) } },
		],
		[
			"a removed Go binary",
			{
				results: goResults.filter((result) => result.Target !== "usr/local/bin/launcher"),
				evidence: { ...goEvidence, goBinaries: new Set([HELPER]) },
			},
		],
		[
			"an ambiguous Go target path",
			{ results: [...goResults, { Target: "usr/local/bin/../bin/helper", Type: "gobinary" }] },
		],
		[
			"the same finding outside a Go target",
			{ results: [{ Target: "alpine 3.22", Type: "alpine", Vulnerabilities: [goFinding] }] },
		],
		[
			"another platform",
			{
				subject: { ...rebuiltSubject, platform: "linux/arm64" },
				evidence: { ...goEvidence, platform: "linux/arm64" },
				exception: { platform: "linux/arm64" },
			},
		],
	];
	for (const [name, change] of cases) {
		assert.deepEqual(componentRejected(change), blocked, name);
	}
	// A claim reviewed on one manifest cannot name an inventory captured from another.
	assert.deepEqual(componentRejected({ exception: { digest: rebuilt } }), blocked);
	// Reuse covers only the reviewed advisory: another finding in the same binary still blocks.
	assert.deepEqual(
		componentRejected({
			results: [
				{
					...goResults[0],
					Vulnerabilities: [goFinding, { ...goFinding, VulnerabilityID: "CVE-10" }],
				},
				...goResults.slice(1),
			],
		}),
		["server|CVE-10|stdlib|1.25.0"],
	);
});

// Each opposite is hashed as reviewed, so only its identity can refuse it.
const reviewed = (raw: Uint8Array) => ({ advisory: raw, reviewedSha256: sha256(raw) });

await test("withholds component reuse unless the published Go advisory is the reviewed one and names the finding", () => {
	const blocked = ["server|CVE-9|stdlib|1.25.0"];
	const document = {
		id: ADVISORY,
		aliases: ["CVE-9"],
		affected: [{ package: { name: "stdlib", ecosystem: "Go" } }],
	};
	const cases: [string, Parameters<typeof componentRejected>[0]][] = [
		["no advisory bytes", { advisory: undefined }],
		["bytes other than the reviewed ones", { advisory: Buffer.from(` ${advisoryRaw.toString()}`) }],
		["another advisory at the root", reviewed(advisoryText({ ...document, id: "GO-2026-0002" }))],
		[
			"an advisory that does not alias the finding",
			reviewed(advisoryText({ ...document, aliases: ["CVE-8"] })),
		],
		[
			"an advisory for another package",
			reviewed(
				advisoryText({
					...document,
					affected: [{ package: { name: "golang.org/x/net", ecosystem: "Go" } }],
				}),
			),
		],
		[
			"an advisory outside the Go ecosystem",
			reviewed(
				advisoryText({
					...document,
					affected: [{ package: { name: "stdlib", ecosystem: "npm" } }],
				}),
			),
		],
		["malformed JSON", reviewed(Buffer.from('{"id":'))],
		["bytes that are not UTF-8", reviewed(Buffer.from([0xff, 0xfe, 0x7b]))],
	];
	for (const [name, change] of cases) {
		assert.deepEqual(componentRejected(change), blocked, name);
	}
	// The finding may carry the advisory's own id rather than an alias.
	assert.deepEqual(
		componentRejected({
			results: [
				{ ...goResults[0], Vulnerabilities: [{ ...goFinding, VulnerabilityID: ADVISORY }] },
				...goResults.slice(1),
			],
			exception: { vulnerability: ADVISORY },
		}),
		[],
	);
});

await test("holds component inventories and their exceptions to one reviewed shape", () => {
	const errorsWith = (
		exceptions: Record<string, unknown>[],
		inventories: Record<string, unknown>[] = [inventory],
		advisories: Record<string, unknown>[] = [{ id: ADVISORY, sha256: "f".repeat(64) }],
	): string =>
		evaluate(
			"server",
			{ Results: [] },
			{ ...policy, componentInventories: inventories, goAdvisories: advisories, exceptions },
			now,
		).errors.join("\n");
	assert.equal(errorsWith([absence]), "");
	const { componentInventory: _inventory, ...noInventory } = absence;
	assert.match(errorsWith([noInventory]), /componentInventory and goAdvisory are named together/u);
	const { goAdvisory: _advisory, ...noAdvisory } = absence;
	assert.match(errorsWith([noAdvisory]), /componentInventory and goAdvisory are named together/u);
	const { digest: _digest, ...noDigest } = absence;
	assert.throws(() => errorsWith([noDigest]), /malformed vulnerability policy/u);
	assert.match(errorsWith([{ ...absence, digest: rebuilt }]), /was not reviewed on the manifest/u);
	assert.match(errorsWith([{ ...absence, goAdvisory: "GO-2026-0002" }]), /unreviewed Go advisory/u);
	for (const advisory of [
		{ id: "CVE-2026-0001", sha256: "f".repeat(64) },
		{ id: ADVISORY, sha256: "F".repeat(64) },
	]) {
		assert.match(errorsWith([absence], [inventory], [advisory]), /Go advisory/u);
	}
	assert.match(
		errorsWith(
			[absence],
			[inventory],
			[
				{ id: ADVISORY, sha256: "f".repeat(64) },
				{ id: ADVISORY, sha256: "e".repeat(64) },
			],
		),
		/malformed or repeated/u,
	);
	assert.match(
		errorsWith([absence], [{ ...inventory, captureDigest: "sha256:short" }]),
		/malformed capture digest/u,
	);
	const unreached = { ...absence, justificationCategory: "vulnerable_code_not_in_execute_path" };
	assert.equal(errorsWith([unreached]), "");
	for (const justificationCategory of [
		"component_not_present",
		"vulnerable_code_cannot_be_controlled_by_adversary",
		"inline_mitigations_already_exist",
	]) {
		assert.match(
			errorsWith([{ ...absence, justificationCategory }]),
			/only for not_affected vulnerable_code_not_present or vulnerable_code_not_in_execute_path/u,
			justificationCategory,
		);
	}
	// A reachability claim needs the same binding as an absence claim: it is refused without either half.
	const { componentInventory: _unbound, ...unreachedNoInventory } = unreached;
	const { goAdvisory: _unadvised, ...unreachedNoAdvisory } = unreached;
	for (const partial of [unreachedNoInventory, unreachedNoAdvisory]) {
		assert.match(errorsWith([partial]), /componentInventory and goAdvisory are named together/u);
	}
	assert.match(
		errorsWith([{ ...unreached, digest: rebuilt }]),
		/was not reviewed on the manifest/u,
	);
	const { justificationCategory: _category, ...accepted } = absence;
	assert.match(
		errorsWith([{ ...accepted, status: "affected" }]),
		/only for not_affected vulnerable_code_not_present/u,
	);
	assert.match(
		errorsWith([{ ...absence, componentInventory: "other" }]),
		/unknown component inventory/u,
	);
	assert.match(errorsWith([{ ...absence, image: "webapp" }]), /another image or platform/u);
	assert.match(
		errorsWith([absence], [inventory, { ...inventory, id: "second" }]),
		/one component inventory per image/u,
	);
	for (const path of ["usr/local/bin/helper", "/a/../b", HELPER.replace("/bin", "//bin")]) {
		assert.match(
			errorsWith([absence], [{ ...inventory, files: [{ path, sha256: "1".repeat(64) }] }]),
			/malformed or repeated path/u,
			path,
		);
	}
	assert.match(
		errorsWith([absence], [{ ...inventory, files: [...inventory.files, inventory.files[0]] }]),
		/malformed or repeated path/u,
	);
	assert.match(
		errorsWith([absence], [{ ...inventory, files: [{ path: HELPER, sha256: "XYZ" }] }]),
		/malformed SHA-256/u,
	);
	assert.match(errorsWith([absence], [{ ...inventory, files: [] }]), /names no files/u);
});

const goModule = (binary: string) => ({
	name: "example.com/helper",
	version: "v1.0.0",
	type: "go-module",
	foundBy: "go-module-binary-cataloger",
	locations: [{ path: binary, annotations: { evidence: "primary" } }],
});

await test(
	"the gate runs Syft on the exact subject only when a component-bound exception applies",
	{ skip: process.platform === "win32" && "Linux image scans use POSIX executable stubs" },
	async (t) => {
		const directory = await mkdtemp(nodePath.join(tmpdir(), "vulnerability-gate-"));
		t.after(async () => rm(directory, { recursive: true, force: true }));
		const repository = "registry.example/server";
		const fixture = nodePath.join(directory, "native.syft.json");

		await writeFile(
			fixture,
			JSON.stringify({
				descriptor: {
					configuration: {
						catalogers: {
							used: [
								"go-module-binary-cataloger",
								"file-metadata-cataloger",
								"file-digest-cataloger",
							],
						},
						search: { scope: "squashed" },
					},
				},
				source: {
					type: "image",
					name: repository,
					metadata: {
						manifestDigest: rebuilt,
						mediaType: "application/vnd.oci.image.manifest.v1+json",
						os: "linux",
						architecture: "amd64",
						repoDigests: [`${repository}@${rebuilt}`],
					},
				},
				artifacts: [goModule(HELPER), goModule(LAUNCHER)],
				files: inventory.files.map((file) => ({
					location: { path: file.path },
					digests: [{ algorithm: "sha256", value: file.sha256 }],
				})),
			}),
		);
		const preload = nodePath.join(directory, "fetch.mjs");
		await writeFile(
			preload,
			`globalThis.fetch = async () => new Response(Buffer.from(${JSON.stringify(advisoryRaw.toString())}));`,
		);
		const bin = nodePath.join(directory, "bin");
		await mkdir(bin);
		// The vendor boundary: record the arguments and write the native document where `-o` asks.
		await writeFile(
			nodePath.join(bin, "syft"),
			[
				"#!/bin/sh",
				`printf '%s\\n' "$@" > "${directory}/syft-arguments"`,
				`for argument; do case "$argument" in syft-json=*) cp "${fixture}" "\${argument#syft-json=}" ;; esac; done`,
				"",
			].join("\n"),
			{ mode: 0o755 },
		);
		const reportPath = nodePath.join(directory, "server-linux-amd64.json");
		await writeFile(
			reportPath,
			JSON.stringify({ ArtifactName: rebuiltSubject.reference, Results: goResults }),
		);
		let runs = 0;
		const gate = async (exceptions: unknown[]) => {
			runs += 1;
			const policyPath = nodePath.join(directory, `policy-${runs}.json`);
			await writeFile(
				policyPath,
				JSON.stringify({
					...policy,
					componentInventories: [inventory],
					goAdvisories: [{ id: ADVISORY, sha256: sha256(advisoryRaw) }],
					exceptions,
				}),
			);
			const resultPath = nodePath.join(directory, `result-${runs}.json`);
			const child = spawnSync(
				process.execPath,
				[
					"--import",
					preload,
					nodePath.join(import.meta.dirname, "check-release-vulnerabilities.ts"),
					"server",
					"linux/amd64",
					rebuilt,
					repository,
					reportPath,
					policyPath,
					resultPath,
				],
				{
					encoding: "utf8",
					env: {
						...process.env,
						GITHUB_STEP_SUMMARY: "",
						PATH: `${bin}:${process.env.PATH ?? ""}`,
					},
				},
			);
			const result: unknown = JSON.parse(await readFile(resultPath, "utf8"));
			assert.ok(isRecord(result));
			assert.equal(typeof result.status, "string");
			return { child, result };
		};

		// The CLI judges expiry against the real clock.
		const expires = new Date(Date.now() + 86_400_000).toISOString().replace(/\.\d{3}Z$/u, "Z");

		// An exception bound to the reviewed manifest needs no component evidence, so Syft never runs.
		const exact = await gate([
			{
				...absence,
				expires,
				componentInventory: undefined,
				goAdvisory: undefined,
				digest: rebuilt,
			},
		]);
		assert.equal(exact.result.status, "pass", exact.child.stderr);
		assert.equal(existsSync(nodePath.join(directory, "syft-arguments")), false);

		const component = await gate([{ ...absence, expires }]);
		assert.equal(component.result.status, "pass", component.child.stderr);
		const argumentText = await readFile(nodePath.join(directory, "syft-arguments"), "utf8");
		const argumentsSent = argumentText.split("\n");
		for (const expected of [
			["--from", "registry"],
			[`${repository}@${rebuilt}`, "--platform"],
			["linux/amd64", "--scope"],
			["squashed", "--config"],
			["--override-default-catalogers", "go-module-binary-cataloger"],
		]) {
			const at = argumentsSent.indexOf(expected[0] ?? "");
			assert.notEqual(at, -1, expected.join(" "));
			assert.equal(argumentsSent[at + 1], expected[1], expected.join(" "));
		}
		assert.ok(
			argumentsSent.some((argument) => argument.endsWith(nodePath.join("security", "syft.yaml"))),
		);
		assert.ok(
			existsSync(nodePath.join(directory, "server-linux-amd64.syft.json")),
			"the native document stays beside the report",
		);
		assert.deepEqual(
			await readFile(nodePath.join(directory, `server-linux-amd64.${ADVISORY}.json`)),
			advisoryRaw,
		);

		// A scan that fails grants nothing: the gate stops without a result.
		await writeFile(nodePath.join(bin, "syft"), "#!/bin/sh\nexit 3\n", { mode: 0o755 });
		await assert.rejects(gate([{ ...absence, expires }]), /ENOENT/u);
	},
);

await test("reads a schema 2 policy only to verify a stored bundle, bound to each exception's digest", () => {
	const exception = {
		digest,
		evidence: "https://github.com/example/project/issues/1",
		expires: "2026-10-01T00:00:00Z",
		image: "server",
		installedVersion: "1",
		justification: "not reachable in the deployed configuration",
		justificationCategory: "vulnerable_code_not_in_execute_path",
		owner: "@security",
		package: "lib",
		platform: "linux/amd64",
		status: "not_affected",
		vulnerability: "CVE-1",
	};
	const stored = { schemaVersion: 2, exceptions: [exception] };
	const reported = { ...report, ArtifactName: subject.reference };
	assert.throws(
		() => evaluate("server", reported, stored, now, subject),
		/malformed vulnerability policy/u,
	);
	assert.deepEqual(
		evaluate("server", reported, stored, now, subject, { historical: true }).rejected,
		[],
	);
	const rebuiltReport = { ...report, ArtifactName: rebuiltSubject.reference };
	assert.deepEqual(
		evaluate("server", rebuiltReport, stored, now, rebuiltSubject, { historical: true }).rejected,
		["server|CVE-1|lib|1"],
		"a stored pass that relied on another manifest no longer verifies",
	);
	assert.throws(
		() =>
			evaluate(
				"server",
				reported,
				{ schemaVersion: 2, exceptions: [{ ...exception, componentInventory: "x" }] },
				now,
				subject,
				{ historical: true },
			),
		/malformed vulnerability policy/u,
	);
});

await test("rejects an exception expiry that JavaScript rolls into another month", () => {
	const exception = {
		digest,
		evidence: "https://github.com/example/project/issues/1",
		expires: "2026-02-30T00:00:00Z",
		image: "server",
		installedVersion: "1",
		justification: "risk accepted pending an upgrade",
		owner: "@security",
		package: "lib",
		platform: "linux/amd64",
		status: "affected",
		vulnerability: "CVE-1",
	};
	assert.match(
		evaluate(
			"server",
			report,
			{ ...policy, exceptions: [exception] },
			new Date("2026-02-01T00:00:00Z"),
		).errors.join("\n"),
		/invalid or expired exception/u,
	);
});

await test("official advisory acquisition is bounded and retains raw bytes", async (context) => {
	const requests: string[] = [];
	const fetchMock = context.mock.method(
		globalThis,
		"fetch",
		async (url: string, options: RequestInit) => {
			requests.push(url);
			// A redirect is refused, not followed.
			assert.equal(options.redirect, "manual");
			assert.ok(options.signal instanceof AbortSignal);
			return new Response(advisoryRaw);
		},
	);
	assert.deepEqual(Buffer.from(await fetchGoAdvisory(ADVISORY)), advisoryRaw);
	assert.deepEqual(requests, [`https://vuln.go.dev/ID/${ADVISORY}.json`]);
	assert.equal(advisoryFile(ADVISORY), `advisory-${ADVISORY}.json`);
	await assert.rejects(fetchGoAdvisory("../secret"), /malformed Go advisory/u);
	assert.equal(requests.length, 1);
	fetchMock.mock.mockImplementation(async () => new Response("missing", { status: 404 }));
	await assert.rejects(fetchGoAdvisory(ADVISORY), /answered 404/u);
	fetchMock.mock.mockImplementation(async () => new Response(new Uint8Array(1024 * 1024 + 1)));
	await assert.rejects(fetchGoAdvisory(ADVISORY), /exceeds/u);
	fetchMock.mock.mockImplementation(async () => {
		throw new Error("native network failure");
	});
	await assert.rejects(fetchGoAdvisory(ADVISORY), /native network failure/u);
	fetchMock.mock.mockImplementation(
		async () =>
			new Response(null, { status: 302, headers: { location: "https://example.invalid/" } }),
	);
	await assert.rejects(fetchGoAdvisory(ADVISORY), /Invalid artifact redirect/u);
});

await test("an official advisory is fetched again after a transient failure, and a lasting one stops the gate", async (context) => {
	const answers = [
		() => new Response("busy", { status: 503 }),
		() => {
			throw new TypeError("fetch failed");
		},
		() => new Response(advisoryRaw),
	];
	let calls = 0;
	const fetchMock = context.mock.method(globalThis, "fetch", async () => {
		const answer = answers[calls] ?? answers.at(-1);
		calls += 1;
		return answer?.();
	});
	assert.deepEqual(
		Buffer.from(await fetchGoAdvisory(ADVISORY, { attempts: 4, delayMs: 0 })),
		advisoryRaw,
	);
	assert.equal(calls, 3);
	calls = 0;
	fetchMock.mock.mockImplementation(async () => {
		calls += 1;
		return new Response("busy", { status: 504 });
	});
	await assert.rejects(fetchGoAdvisory(ADVISORY, { attempts: 4, delayMs: 0 }), /answered 504/u);
	assert.equal(calls, 4);
});

await test("a jar inventory follows a byte-identical archive and its enforcing test into a rebuilt image", async () => {
	const shaded = {
		FixedVersion: "33.7.2",
		InstalledVersion: "32.1.2-jre",
		PkgName: "com.google.guava:guava",
		Severity: "HIGH",
		VulnerabilityID: "CVE-2",
	};
	const archive = "/workspace/lib/graphql-java-25.0.jar";
	const jarReport = (vulnerabilities: object[]) => ({
		ArtifactName: subject.reference,
		Results: [{ Target: "Java", Type: "jar", Vulnerabilities: vulnerabilities }],
	});
	const everyCopy = jarReport([
		{ ...shaded, PkgPath: archive.slice(1) },
		{ ...shaded, PkgPath: "layers/spring-boot/runner.jar/BOOT-INF/lib/graphql-java-25.0.jar" },
		// A record of the buildpack's SBOM names no archive.
		shaded,
	]);
	const captured = `sha256:${"b".repeat(64)}`;
	const jarInventory = {
		captureDigest: captured,
		enforcedBy:
			"server/application/src/test/java/de/tum/cit/aet/hephaestus/architecture/JavaDeserializationArchTest.java#noJavaDeserialization",
		files: [{ path: archive, sha256: "c".repeat(64) }],
		id: "server-linux-amd64-jvm",
		image: "server",
		platform: "linux/amd64",
	};
	const exception = {
		digest: captured,
		evidence: "https://github.com/google/guava/commit/b931fe9d6d5cf00bc55714ad3308d086f71850fe",
		expires: "2026-10-01T00:00:00Z",
		image: "server",
		installedVersion: "32.1.2-jre",
		jarInventory: jarInventory.id,
		justification: "reachable only through Java deserialization, which the enforcing test forbids",
		justificationCategory: "vulnerable_code_not_in_execute_path",
		owner: "@security",
		package: "com.google.guava:guava",
		platform: "linux/amd64",
		status: "not_affected",
		vulnerability: "CVE-2",
	};
	const evidence = (hash: string) => ({
		digest,
		goBinaries: new Set<string>(),
		platform: "linux/amd64",
		sha256: new Map([[archive, hash]]),
	});
	const judge = (
		scan: object,
		overrides: { exception?: object; inventoryOverride?: object; sha256?: string } = {},
	) =>
		evaluate(
			"server",
			scan,
			{
				...policy,
				exceptions: [{ ...exception, ...overrides.exception }],
				jarInventories: [{ ...jarInventory, ...overrides.inventoryOverride }],
			},
			now,
			subject,
			{ evidence: evidence(overrides.sha256 ?? "c".repeat(64)) },
		);

	const passed = judge(everyCopy);
	assert.deepEqual(passed.errors, []);
	assert.deepEqual(passed.rejected, [], "the archive, its nested copy and the SBOM record");

	assert.equal(judge(everyCopy, { sha256: "d".repeat(64) }).rejected.length, 3, "another archive");
	const expired = judge(everyCopy, { exception: { expires: "2026-08-01T00:00:00Z" } });
	assert.equal(expired.rejected.length, 3);
	assert.match(expired.errors.join("\n"), /invalid or expired exception: CVE-2/u);
	assert.match(
		judge(everyCopy, { inventoryOverride: { enforcedBy: "" } }).errors.join("\n"),
		/names no enforcing test/u,
	);
	assert.match(
		judge(everyCopy, {
			exception: { justificationCategory: "vulnerable_code_not_present" },
		}).errors.join("\n"),
		/jarInventory is only for not_affected vulnerable_code_not_in_execute_path/u,
	);
	assert.deepEqual(
		judge({
			ArtifactName: subject.reference,
			Results: [{ Target: "server (alpine 3.24)", Type: "alpine", Vulnerabilities: [shaded] }],
		}).rejected,
		["server|CVE-2|com.google.guava:guava|32.1.2-jre"],
		"an OS package is not an inventoried archive",
	);
	assert.deepEqual(
		judge(jarReport([{ ...shaded, PkgPath: "workspace/lib/other-1.0.jar" }, shaded])).rejected,
		[
			"server|CVE-2|com.google.guava:guava|32.1.2-jre",
			"server|CVE-2|com.google.guava:guava|32.1.2-jre",
		],
		"another archive, and the SBOM record that may describe it",
	);
});

await test("each jar inventory of the policy names a test that exists", async () => {
	const current: unknown = JSON.parse(
		await readFile(
			nodePath.join(import.meta.dirname, "../security/vulnerability-policy.json"),
			"utf8",
		),
	);
	assert.ok(isRecord(current) && Array.isArray(current.jarInventories));
	for (const entry of current.jarInventories) {
		assert.ok(isRecord(entry) && typeof entry.enforcedBy === "string");
		const [file = "", method = ""] = entry.enforcedBy.split("#");
		const source = await readFile(nodePath.join(import.meta.dirname, "..", file), "utf8");
		assert.match(source, new RegExp(`@Test\\s+void ${method}\\(`, "u"), entry.enforcedBy);
	}
});

const openjdk = (id: string, severity: string, fixedVersion?: string) => ({
	VulnerabilityID: id,
	PkgName: "openjdk",
	InstalledVersion: "25.0.5.0.3+5-LTS",
	...(fixedVersion === undefined ? {} : { FixedVersion: fixedVersion }),
	Severity: severity,
});

void test("a JVM finding blocks under the same rule as any other finding", () => {
	const evaluation = evaluate(
		"server",
		{
			SchemaVersion: 2,
			ArtifactName: "ghcr.io/hephaestus-build/server@sha256:".padEnd(103, "0"),
			Results: [
				{
					Target: "layers/paketo-buildpacks_bellsoft-liberica/jre/release",
					Class: "lang-pkgs",
					Type: "jvm",
					Vulnerabilities: [
						openjdk("CVE-2026-1", "CRITICAL"),
						openjdk("CVE-2026-2", "HIGH", "25.0.5.1"),
					],
				},
			],
		},
		{
			schemaVersion: 3,
			componentInventories: [],
			goAdvisories: [],
			jarInventories: [],
			exceptions: [],
		},
	);
	// The fixed HIGH blocks; the unfixed CRITICAL is recorded, as for every other component.
	assert.deepEqual(evaluation.rejected, ["server|CVE-2026-2|openjdk|25.0.5.0.3+5-LTS"]);
	assert.equal(evaluation.highCritical.length, 2);
	assert.deepEqual(evaluation.errors, []);
});

await test("a private run leaves its findings out of the log and the step summary", async (t) => {
	const directory = await mkdtemp(nodePath.join(tmpdir(), "private-findings-"));
	t.after(async () => rm(directory, { recursive: true, force: true }));
	const reportPath = nodePath.join(directory, "report.json");
	const policyPath = nodePath.join(directory, "policy.json");
	await writeFile(reportPath, JSON.stringify({ ArtifactName: subject.reference, ...report }));
	await writeFile(policyPath, JSON.stringify(policy));
	const gate = async (findingsPrivate: boolean) => {
		const summaryPath = nodePath.join(directory, `summary-${String(findingsPrivate)}.md`);
		const resultPath = nodePath.join(directory, `result-${String(findingsPrivate)}.json`);
		const child = spawnSync(
			process.execPath,
			[
				nodePath.join(import.meta.dirname, "check-release-vulnerabilities.ts"),
				"server",
				"linux/amd64",
				digest,
				"registry.example/server",
				reportPath,
				policyPath,
				resultPath,
			],
			{
				encoding: "utf8",
				env: {
					...process.env,
					GITHUB_STEP_SUMMARY: summaryPath,
					VULNERABILITY_FINDINGS_PRIVATE: findingsPrivate ? "true" : "",
				},
			},
		);
		return {
			child,
			result: await readFile(resultPath, "utf8"),
			summary: existsSync(summaryPath) ? await readFile(summaryPath, "utf8") : undefined,
		};
	};
	const open = await gate(false);
	assert.equal(open.child.status, 1);
	assert.match(open.child.stderr, /undispositioned finding: server\|CVE-1\|lib\|1/u);
	assert.match(open.summary ?? "", /CVE-1/u);
	const closed = await gate(true);
	assert.equal(closed.child.status, 1);
	assert.match(closed.child.stderr, /0 evaluation errors and 1 undispositioned findings/u);
	assert.doesNotMatch(closed.child.stderr, /CVE-1|server/u);
	assert.equal(closed.summary, undefined);
	assert.match(closed.result, /server\|CVE-1\|lib\|1/u);
});
