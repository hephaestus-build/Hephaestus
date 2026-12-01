import { appendFile, mkdir, writeFile } from "node:fs/promises";

import { isSet } from "./lib/env.ts";
import { asArray, asRecord, asString, readJsonFile } from "./lib/json.ts";

/**
 * What a check's score is computed from: the repository as it stands, which the pushed commit
 * decides, or a window of recent commits, pull requests, releases or days, which it cannot.
 */
const SCORINGS = ["configuration", "history"] as const;

type Scoring = (typeof SCORINGS)[number];

export interface Verdict {
	failures: string[];
	reported: string[];
}

/**
 * OpenSSF's published assessment is a third-party answer: the API can be down, slow, or behind the
 * baseline. This is the one error that says so, as opposed to a regression or an invalid baseline.
 */
export class AssessmentUnavailableError extends Error {
	override name = "AssessmentUnavailableError";
}

function classifications(value: unknown): Map<string, Scoring> {
	const result = new Map<string, Scoring>();
	for (const item of asArray(value, "checks")) {
		const check = asRecord(item, "check");
		if (check.scoredOver === undefined && check.reason === undefined) {
			continue;
		}
		const name = asString(check.name, "check.name");
		const scoredOver = SCORINGS.find((scoring) => scoring === check.scoredOver);
		if (!scoredOver || !asString(check.reason, "check.reason").trim()) {
			throw new Error(`Invalid classification: ${name}`);
		}
		result.set(name, scoredOver);
	}
	return result;
}

function scores(value: unknown): Map<string, number> {
	const result = new Map<string, number>();
	for (const item of asArray(value, "checks")) {
		const check = asRecord(item, "check");
		const name = asString(check.name, "check.name");
		const { score } = check;
		if (
			!name ||
			result.has(name) ||
			typeof score !== "number" ||
			!Number.isInteger(score) ||
			score < -1 ||
			score > 10
		) {
			throw new Error(`Invalid or duplicate check: ${name}`);
		}
		result.set(name, score);
	}
	return result;
}

function publishedScores(
	value: unknown,
	repository: string,
	baselineDate: number,
	now: number,
): Map<string, number> {
	try {
		const assessment = asRecord(value, "assessment");
		if (asRecord(assessment.repo, "repo").name !== repository) {
			throw new Error("Assessment belongs to a different repository");
		}
		const date = Date.parse(asString(assessment.date, "assessment.date"));
		// The published assessment refreshes on each push to main; eight days tolerates a quiet week.
		if (!Number.isFinite(date) || date > now + 5 * 60_000 || now - date > 8 * 86_400_000) {
			throw new Error("Assessment is stale or has an invalid/future date");
		}
		if (date < baselineDate) {
			throw new Error("Assessment predates the baseline");
		}
		return scores(assessment.checks);
	} catch (error) {
		throw new AssessmentUnavailableError(error instanceof Error ? error.message : String(error));
	}
}

/**
 * A push is answerable only for the repository the commit it carries leaves behind. Any other event
 * asks the same question again later, by which time a score computed over a window of history has
 * had every chance to recover, so an unset event enforces everything.
 */
export function checkScorecard(
	baselineValue: unknown,
	assessmentValue: unknown,
	now = Date.now(),
	event?: string,
): Verdict {
	const baseline = asRecord(baselineValue, "baseline");
	const repository = asString(baseline.repository, "baseline.repository");
	const baselineDate = Date.parse(asString(baseline.date, "baseline.date"));
	if (!Number.isFinite(baselineDate)) {
		throw new Error("Invalid baseline date");
	}
	const expected = scores(baseline.checks);
	const actual = publishedScores(assessmentValue, repository, baselineDate, now);
	const excluded = asRecord(baseline.excluded, "baseline.excluded");
	for (const [name, reason] of Object.entries(excluded)) {
		if (!expected.has(name) || !asString(reason, `exclusion ${name}`).trim()) {
			throw new Error(`Invalid exclusion: ${name}`);
		}
	}
	const enforced = [...expected].filter(([name]) => !Object.hasOwn(excluded, name));
	if (enforced.length === 0 || enforced.some(([, minimum]) => minimum < 0)) {
		throw new Error("Baseline must enforce at least one check with nonnegative minimums");
	}
	const scoredOver = classifications(baseline.checks);
	const failures: string[] = [];
	const reported: string[] = [];
	for (const [name, minimum] of enforced) {
		const scoring = scoredOver.get(name);
		if (!scoring) {
			throw new Error(`Check without a scoring classification: ${name}`);
		}
		const current = actual.get(name);
		if (current !== undefined && current >= minimum) {
			continue;
		}
		const regression = `${name}: ${current ?? "missing"} (minimum ${minimum})`;
		(event === "push" && scoring === "history" ? reported : failures).push(regression);
	}
	return { failures, reported };
}

const bullets = (entries: string[]): string => entries.map((entry) => `- ${entry}`).join("\n");

function summarize({ failures, reported }: Verdict): string {
	const sections: string[] = [];
	if (failures.length > 0) {
		sections.push(bullets(failures));
	}
	if (reported.length > 0) {
		sections.push(
			`Scored over a window of history, which no single push can restore; the weekly run fails on it.\n\n${bullets(reported)}`,
		);
	}
	if (sections.length === 0) {
		sections.push("All enforced checks meet the committed baseline.");
	}
	return `## Scorecard ratchet\n\n${sections.join("\n\n")}\n`;
}

async function fetchAssessment(repository: string): Promise<unknown> {
	let response: Response;
	let body: unknown;
	try {
		response = await fetch(`https://api.scorecard.dev/projects/${repository}`, {
			signal: AbortSignal.timeout(30_000),
		});
		body = response.ok ? await response.json() : undefined;
	} catch (error) {
		throw new AssessmentUnavailableError(
			`Scorecard API gave no usable answer: ${error instanceof Error ? error.message : String(error)}`,
		);
	}
	if (!response.ok) {
		throw new AssessmentUnavailableError(`Scorecard API returned HTTP ${response.status}`);
	}
	await mkdir("tmp", { recursive: true });
	await writeFile("tmp/scorecard-assessment.json", `${JSON.stringify(body, null, 2)}\n`);
	return body;
}

/**
 * A push asks whether its commit regressed the repository. An outage of OpenSSF's API cannot answer
 * that either way, so a push reports it and the weekly run, which enforces everything, asks again.
 */
async function main() {
	const baseline = asRecord(await readJsonFile("security/scorecard-baseline.json"), "baseline");
	const repository = asString(baseline.repository, "baseline.repository");
	const event = process.env.GITHUB_EVENT_NAME;
	let summary: string;
	let failed: boolean;
	try {
		const verdict = checkScorecard(baseline, await fetchAssessment(repository), Date.now(), event);
		summary = summarize(verdict);
		failed = verdict.failures.length > 0;
	} catch (error) {
		if (!(error instanceof AssessmentUnavailableError) || event !== "push") {
			throw error;
		}
		process.stdout.write(`::warning title=Scorecard assessment unavailable::${error.message}\n`);
		summary = `## Scorecard ratchet\n\nThe published assessment is unavailable: ${error.message}. A push does not fail on it; the weekly run enforces the baseline.\n`;
		failed = false;
	}
	process.stdout.write(summary);
	const stepSummary = process.env.GITHUB_STEP_SUMMARY;
	if (isSet(stepSummary)) {
		await appendFile(stepSummary, summary);
	}
	if (failed) {
		process.exitCode = 1;
	}
}

if (import.meta.main) {
	await main();
}
