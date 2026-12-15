/**
 * Keeps one issue in step with what the deployed images are exposed to.
 *
 * The release policy blocks a fixable HIGH or CRITICAL finding at build and release time. For a running
 * host, three things need a person at once, whatever the fix state:
 *
 * - a CVE that CISA lists as known exploited (KEV),
 * - a CRITICAL finding,
 * - a finding the policy refuses.
 *
 * This reads every Trivy report and policy result that `scan-deployed-images.ts` and
 * `rescan-release-images.ts` wrote and intersects the CVEs with the KEV catalog. It writes each
 * finding, with the image and the report that found it, to a SARIF file for code scanning, which only
 * maintainers read. The public issue that it creates, edits or closes gives only counts and the
 * earliest due date, so it names no deployment with an open finding. The issue carries a fingerprint
 * of the finding set, so an unchanged set notifies nobody, as `report-vulnerability-drift.ts` does.
 */
import { createHash } from "node:crypto";
import { glob, readFile, writeFile } from "node:fs/promises";
import path from "node:path";

import { isSet, requiredEnv } from "./lib/env.ts";
import { asArray, asRecord, asString, isRecord, parseJson } from "./lib/json.ts";
import { fetchKev, type KevCatalog } from "./lib/kev.ts";
import { output, run } from "./lib/process.ts";
import {
	applyPlan,
	type IssuePlan,
	markerFingerprint,
	parsePolicyResult,
	type TrackingIssue,
	workflowIssues,
} from "./report-vulnerability-drift.ts";

// The earlier marker named an issue whose body listed each image and finding. A new marker leaves that
// issue as it is: an edit keeps the earlier body in the issue history.
export const EXPOSURE_MARKER = "hephaestus:deployed-image-exposure-summary";
export const EXPOSURE_TITLE =
	"A deployed image has an exploited, critical or refused vulnerability";
/** The tool name that the code scanning alerts carry, and that the issue's link filters on. */
export const SARIF_TOOL = "Hephaestus deployed image rescan";

export interface Exposure {
	/** `repository@digest` of the scanned platform manifest. */
	readonly subject: string;
	/** The reports that found it, by path under the reports directory: the channel or release, then the image. */
	readonly sources: readonly string[];
	readonly vulnerability: string;
	readonly package: string;
	readonly installedVersion: string;
	readonly severity: string;
	readonly fixedVersion?: string;
	/** Why the finding is listed. */
	readonly reasons: readonly ("kev" | "critical" | "refused")[];
	/** The KEV due date, when CISA lists it. */
	readonly kevDueDate?: string;
}

interface Finding {
	readonly subject: string;
	readonly source: string;
	readonly vulnerability: string;
	readonly package: string;
	readonly installedVersion: string;
	readonly severity: string;
	readonly fixedVersion?: string;
}

/** The findings of one Trivy report, the appended JVM result included. */
export function reportFindings(value: unknown, source: string): Finding[] {
	const report = asRecord(value, "Trivy report");
	const subject = asString(report.ArtifactName, "Trivy report ArtifactName");
	const results = report.Results === undefined ? [] : asArray(report.Results, "Trivy results");
	return results.flatMap((result, index) => {
		const record = asRecord(result, `Trivy results[${index}]`);
		const vulnerabilities =
			record.Vulnerabilities == null ? [] : asArray(record.Vulnerabilities, "Vulnerabilities");
		return vulnerabilities.map((item) => {
			const finding = asRecord(item, "Trivy vulnerability");
			return {
				subject,
				source,
				vulnerability: asString(finding.VulnerabilityID, "VulnerabilityID"),
				package: asString(finding.PkgName, "PkgName"),
				installedVersion: asString(finding.InstalledVersion, "InstalledVersion"),
				severity: asString(finding.Severity, "Severity"),
				...(typeof finding.FixedVersion === "string" && finding.FixedVersion !== ""
					? { fixedVersion: finding.FixedVersion }
					: {}),
			};
		});
	});
}

/**
 * The findings that need a response. `refused` holds the policy's rejected fingerprints,
 * `image|vulnerability|package|installed`, by the platform digest they were judged on.
 */
export function exposures(
	findings: readonly Finding[],
	kev: KevCatalog,
	refused: ReadonlyMap<string, ReadonlySet<string>>,
): Exposure[] {
	const listed = new Map<string, Exposure>();
	for (const finding of findings) {
		const entry = kev.entries.get(finding.vulnerability);
		const rejected = refused.get(finding.subject.slice(finding.subject.indexOf("@") + 1));
		const reasons: Exposure["reasons"][number][] = [];
		if (entry !== undefined) {
			reasons.push("kev");
		}
		if (finding.severity === "CRITICAL") {
			reasons.push("critical");
		}
		if (
			rejected !== undefined &&
			[...rejected].some((fingerprint) =>
				fingerprint.endsWith(
					`|${finding.vulnerability}|${finding.package}|${finding.installedVersion}`,
				),
			)
		) {
			reasons.push("refused");
		}
		if (reasons.length === 0) {
			continue;
		}
		const key = `${finding.subject}|${finding.vulnerability}|${finding.package}|${finding.installedVersion}`;
		const { source, ...rest } = finding;
		const sources = [...(listed.get(key)?.sources ?? []), source];
		listed.set(key, {
			...rest,
			sources: [...new Set(sources)].toSorted(),
			reasons,
			...(entry === undefined ? {} : { kevDueDate: entry.dueDate }),
		});
	}
	return [...listed.values()].toSorted((left, right) =>
		`${left.subject}|${left.vulnerability}|${left.package}`.localeCompare(
			`${right.subject}|${right.vulnerability}|${right.package}`,
		),
	);
}

export function exposureFingerprint(listed: readonly Exposure[]): string {
	return createHash("sha256").update(JSON.stringify(listed)).digest("hex").slice(0, 16);
}

export interface ExposureContext {
	/** The code scanning alerts that hold each finding. */
	readonly detailsUrl: string;
	readonly kevVersion: string;
	readonly runUrl: string;
	readonly scannedAt: string;
	readonly targets: string;
}

const SEVERITIES = ["CRITICAL", "HIGH", "MEDIUM", "LOW", "UNKNOWN"] as const;

/** Distinct vulnerabilities by severity. A finding on two platforms or two hosts counts once. */
export function severityCounts(listed: readonly Exposure[]): Map<string, number> {
	const seen = new Map<string, Set<string>>();
	for (const item of listed) {
		const severity = (SEVERITIES as readonly string[]).includes(item.severity)
			? item.severity
			: "UNKNOWN";
		seen.set(
			severity,
			(seen.get(severity) ?? new Set()).add(`${item.vulnerability}|${item.package}`),
		);
	}
	return new Map(
		SEVERITIES.filter((severity) => seen.has(severity)).map((severity) => [
			severity,
			seen.get(severity)?.size ?? 0,
		]),
	);
}

// The issue is public. It says that a response is due and how soon, and it names no image, host or
// finding: the code scanning alerts that `exposureSarif` feeds hold those, and only maintainers read them.
export function renderExposureBody(listed: readonly Exposure[], context: ExposureContext): string {
	const due = listed
		.flatMap((item) => (item.kevDueDate === undefined ? [] : [item.kevDueDate]))
		.toSorted()[0];
	const count = (reason: Exposure["reasons"][number]) =>
		new Set(
			listed
				.filter((item) => item.reasons.includes(reason))
				.map((item) => `${item.vulnerability}|${item.package}`),
		).size;
	const lines = [
		`<!-- ${EXPOSURE_MARKER} ${exposureFingerprint(listed)} -->`,
		"",
		"@hephaestus-build/maintainer: the deployed images have findings that need a response.",
		"",
		"| Severity | Vulnerabilities |",
		"| --- | --- |",
		...[...severityCounts(listed)].map(([severity, total]) => `| ${severity} | ${total} |`),
		"",
		`Listed by CISA as known exploited: ${count("kev")}. Refused by the vulnerability policy: ${count("refused")}.`,
		due === undefined
			? "Earliest due date: none, because CISA lists none of them."
			: `Earliest due date: ${due}, from the CISA KEV catalog.`,
		"",
		`Maintainers read each finding, with its image and what runs it, in [code scanning](${context.detailsUrl}). Record a mitigation there, not here.`,
		"",
		`Scanned ${context.targets} on ${context.scannedAt}, against CISA KEV catalog ${context.kevVersion}. Findings last changed by [this run](${context.runUrl}).`,
		"",
		"Maintained by the `deployed` job of `.github/workflows/rescan-images.yml` (docs/contributor/vulnerability-remediation.mdx § Deployed image rescans). It edits this issue when the finding set changes and closes it when the set is empty. Keep the HTML comment on the first line.",
		"",
	];
	return lines.join("\n");
}

const SECURITY_SEVERITY: Readonly<Record<string, string>> = {
	CRITICAL: "9.5",
	HIGH: "8.0",
	MEDIUM: "5.5",
	LOW: "2.0",
};

/**
 * One code scanning result per finding and report. A report path is not a repository file, so the alert
 * shows it without source. An upload replaces the category's earlier results, so a finding that no
 * deployed image carries any more closes its alert.
 */
export function exposureSarif(listed: readonly Exposure[], context: ExposureContext) {
	const rules = new Map<string, Exposure>();
	for (const item of listed) {
		if (!rules.has(item.vulnerability)) {
			rules.set(item.vulnerability, item);
		}
	}
	return {
		$schema: "https://json.schemastore.org/sarif-2.1.0.json",
		version: "2.1.0",
		runs: [
			{
				automationDetails: { id: "deployed-images/" },
				tool: {
					driver: {
						name: SARIF_TOOL,
						rules: [...rules.values()].map((item) => ({
							id: item.vulnerability,
							shortDescription: { text: `${item.vulnerability} in ${item.package}` },
							properties: {
								"security-severity": SECURITY_SEVERITY[item.severity] ?? "0.0",
								tags: ["security", "deployed-image"],
							},
						})),
					},
				},
				results: listed.flatMap((item) =>
					item.sources.map((source) => ({
						ruleId: item.vulnerability,
						level: item.severity === "CRITICAL" || item.severity === "HIGH" ? "error" : "warning",
						message: {
							text: [
								`${item.subject} (${source}) has ${item.package} ${item.installedVersion}, ${item.severity}.`,
								`Fixed in ${item.fixedVersion ?? "no release yet"}.`,
								`Listed because: ${item.reasons.join(", ")}.`,
								...(item.kevDueDate === undefined
									? []
									: [`CISA KEV due date: ${item.kevDueDate}.`]),
								`Scanned on ${context.scannedAt} by ${context.runUrl}.`,
							].join(" "),
						},
						locations: [
							{
								physicalLocation: {
									artifactLocation: { uri: `deployed/${source}` },
									region: { startLine: 1 },
								},
							},
						],
						partialFingerprints: {
							primaryLocationLineHash: createHash("sha256")
								.update(`${source}|${item.vulnerability}|${item.package}|${item.installedVersion}`)
								.digest("hex")
								.slice(0, 32),
						},
					})),
				),
			},
		],
	};
}

export function planExposureIssue(
	open: readonly TrackingIssue[],
	listed: readonly Exposure[],
	context: ExposureContext,
): IssuePlan {
	const tracked = open
		.filter((issue) => markerFingerprint(issue.body, EXPOSURE_MARKER) !== undefined)
		.toSorted((left, right) => left.number - right.number);
	if (listed.length === 0) {
		return tracked.length === 0
			? { kind: "none" }
			: {
					comment: `No deployed image has a KEV-listed, CRITICAL or refused finding as of ${context.scannedAt}. Closed by [this run](${context.runUrl}).`,
					issues: tracked.map((issue) => issue.number),
					kind: "close",
				};
	}
	const body = renderExposureBody(listed, context);
	const [current] = tracked;
	if (current === undefined) {
		return { body, kind: "create", title: EXPOSURE_TITLE };
	}
	if (markerFingerprint(current.body, EXPOSURE_MARKER) === exposureFingerprint(listed)) {
		return { issue: current.number, kind: "unchanged" };
	}
	return {
		body,
		comment: `@hephaestus-build/maintainer: the deployed finding set changed as of ${context.scannedAt}; the description lists what [this run](${context.runUrl}) found.`,
		issue: current.number,
		kind: "update",
	};
}

/** Every Trivy report and policy result under the given directories. */
async function readReports(directories: readonly string[]) {
	const findings: Finding[] = [];
	const refused = new Map<string, Set<string>>();
	for (const directory of directories) {
		for await (const file of glob(path.join(directory, "**", "*.json"))) {
			const source = path.relative(directory, file).replace(/\.json$/u, "");
			const value = parseJson(await readFile(file, "utf8"));
			if (file.endsWith(".policy.json")) {
				const result = parsePolicyResult(value, file);
				refused.set(
					result.digest,
					new Set([...(refused.get(result.digest) ?? []), ...result.rejected]),
				);
				continue;
			}
			if (isRecord(value) && value.SchemaVersion === 2 && typeof value.ArtifactName === "string") {
				findings.push(...reportFindings(value, source));
			}
		}
	}
	return { findings, refused };
}

if (import.meta.main) {
	const [flag, sarifPath, ...directories] = process.argv.slice(2);
	if (flag !== "--sarif" || sarifPath === undefined || directories.length === 0) {
		throw new Error("usage: report-deployed-exposure --sarif <file> <reports>...");
	}
	const repository = requiredEnv(process.env, "GITHUB_REPOSITORY");
	const server = process.env.GITHUB_SERVER_URL ?? "https://github.com";
	const kev = await fetchKev();
	const { findings, refused } = await readReports(directories);
	if (findings.length === 0 && refused.size === 0) {
		throw new Error(`no scan reports under ${directories.join(", ")}`);
	}
	const listed = exposures(findings, kev, refused);
	const context: ExposureContext = {
		detailsUrl: `${server}/${repository}/security/code-scanning?query=${encodeURIComponent(`is:open tool:"${SARIF_TOOL}"`)}`,
		kevVersion: kev.catalogVersion,
		runUrl: `${server}/${repository}/actions/runs/${process.env.GITHUB_RUN_ID ?? ""}`,
		scannedAt: new Date().toISOString().replace(/\.\d+Z$/u, "Z"),
		targets: process.env.DEPLOYED_TARGETS ?? "the deployed images",
	};
	// Written before the issue, so a failed issue call still leaves the details for the upload.
	await writeFile(sarifPath, `${JSON.stringify(exposureSarif(listed, context), null, 2)}\n`);
	const open = workflowIssues(
		parseJson(
			await output("gh", [
				"issue",
				"list",
				"--repo",
				repository,
				"--state",
				"open",
				"--json",
				"author,body,number",
				"--limit",
				"500",
			]),
		),
	);
	const summary = await applyPlan(planExposureIssue(open, listed, context), async (args) =>
		run("gh", [...args, "--repo", repository]),
	);
	process.stdout.write(`${summary}\n`);
	const summaryPath = process.env.GITHUB_STEP_SUMMARY;
	if (isSet(summaryPath)) {
		await writeFile(summaryPath, `### Deployed image exposure\n\n${summary}\n`, { flag: "a" });
	}
}
