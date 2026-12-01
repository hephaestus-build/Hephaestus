/**
 * The dependency gate's verdict (ADR 0174). Trivy has already filtered both reports to fixable HIGH
 * and CRITICAL findings that `security/trivy-dependency-ignore.yaml` does not except.
 *
 * With only the head report, every finding fails: the Version PR, the version-bump push that the
 * release is cut from, and a manual run judge the whole tree. With the base report too, a finding fails when the change introduced it, or when its
 * advisory is older than the bound. A finding that the base already had, under a newer advisory, is
 * reported and passes, so an advisory against `main` does not stop changes that cannot remove it.
 */
import { appendFile, readFile } from "node:fs/promises";

import { isSet } from "./lib/env.ts";
import { asArray, asRecord, asString, parseJson } from "./lib/json.ts";

export const BOUND_DAYS = 7;

export interface Finding {
	advisory: string;
	packageName: string;
	target: string;
	installedVersion: string;
	published: number | undefined;
}

export interface Verdict {
	introduced: Finding[];
	expired: Finding[];
	reported: Finding[];
}

/** The version is not part of the key: moving an affected package to another affected version adds no exposure. */
const key = (finding: Finding): string =>
	`${finding.advisory}\u0000${finding.packageName}\u0000${finding.target}`;

export function findings(reportValue: unknown): Finding[] {
	const report = asRecord(reportValue, "Trivy report");
	const result: Finding[] = [];
	for (const item of asArray(report.Results ?? [], "Trivy Results")) {
		const entry = asRecord(item, "Trivy result");
		const target = asString(entry.Target, "Trivy result Target");
		for (const value of asArray(entry.Vulnerabilities ?? [], "Trivy Vulnerabilities")) {
			const vulnerability = asRecord(value, "Trivy vulnerability");
			const published =
				typeof vulnerability.PublishedDate === "string"
					? Date.parse(vulnerability.PublishedDate)
					: Number.NaN;
			result.push({
				advisory: asString(vulnerability.VulnerabilityID, "VulnerabilityID"),
				packageName: asString(vulnerability.PkgName, "PkgName"),
				target,
				installedVersion: asString(vulnerability.InstalledVersion, "InstalledVersion"),
				published: Number.isFinite(published) ? published : undefined,
			});
		}
	}
	return result;
}

/**
 * Without a base, every finding is a failure. An advisory without a publication date counts as
 * older than the bound, so a gap in the advisory data cannot turn a failure into a report.
 */
export function judge(head: Finding[], base: Finding[] | undefined, now: number): Verdict {
	const verdict: Verdict = { introduced: [], expired: [], reported: [] };
	const before = new Set((base ?? []).map(key));
	const bound = now - BOUND_DAYS * 86_400_000;
	const seen = new Set<string>();
	for (const finding of head) {
		if (seen.has(key(finding))) {
			continue;
		}
		seen.add(key(finding));
		if (base === undefined || !before.has(key(finding))) {
			verdict.introduced.push(finding);
		} else if (finding.published === undefined || finding.published <= bound) {
			verdict.expired.push(finding);
		} else {
			verdict.reported.push(finding);
		}
	}
	return verdict;
}

const line = (finding: Finding): string =>
	`- ${finding.advisory} in ${finding.packageName} ${finding.installedVersion} (${finding.target})${
		finding.published === undefined
			? ", no publication date"
			: `, published ${new Date(finding.published).toISOString().slice(0, 10)}`
	}`;

export function summarize(verdict: Verdict, compared: boolean): string {
	const sections: string[] = [];
	if (verdict.introduced.length > 0) {
		sections.push(
			`${compared ? "Introduced by this change" : "In the tree"}: these fail the check.\n\n${verdict.introduced.map(line).join("\n")}`,
		);
	}
	if (verdict.expired.length > 0) {
		sections.push(
			`Already on the base, with an advisory older than ${BOUND_DAYS} days: these fail every change until a fix or an exception lands.\n\n${verdict.expired.map(line).join("\n")}`,
		);
	}
	if (verdict.reported.length > 0) {
		sections.push(
			`Already on the base, with an advisory from the last ${BOUND_DAYS} days: reported, not failed. The release fails on them.\n\n${verdict.reported.map(line).join("\n")}`,
		);
	}
	if (sections.length === 0) {
		sections.push("No fixable HIGH or CRITICAL finding.");
	}
	return `## Dependency vulnerability policy\n\n${sections.join("\n\n")}\n`;
}

async function readReport(file: string): Promise<Finding[]> {
	return findings(parseJson(await readFile(file, "utf8")));
}

async function main() {
	const [headFile, baseFile] = process.argv.slice(2);
	if (!isSet(headFile)) {
		throw new Error("usage: check-dependency-findings.ts <head report> [<base report>]");
	}
	const base = isSet(baseFile) ? await readReport(baseFile) : undefined;
	const verdict = judge(await readReport(headFile), base, Date.now());
	const summary = summarize(verdict, base !== undefined);
	process.stdout.write(summary);
	for (const finding of verdict.reported) {
		process.stdout.write(
			`::warning title=Advisory on the base::${finding.advisory} in ${finding.packageName} (${finding.target})\n`,
		);
	}
	const stepSummary = process.env.GITHUB_STEP_SUMMARY;
	if (isSet(stepSummary)) {
		await appendFile(stepSummary, summary);
	}
	if (verdict.introduced.length > 0 || verdict.expired.length > 0) {
		process.exitCode = 1;
	}
}

if (import.meta.main) {
	await main();
}
