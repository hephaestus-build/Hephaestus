import { appendFileSync, readFileSync, rmSync } from "node:fs";

import { XMLParser } from "fast-xml-parser";
import { SyntaxValidator } from "fast-xml-validator";

import { isSet } from "./lib/env.ts";
import { asArray, asRecord, asString } from "./lib/json.ts";

const REPORT_PATH = "webapp/chromatic-report.xml";

function buildUrl(value: string | undefined) {
	const url = URL.parse(value ?? "");
	return url?.protocol === "https:" &&
		url.hostname === "www.chromatic.com" &&
		url.username === "" &&
		url.password === "" &&
		url.pathname === "/build" &&
		url.searchParams.has("appId") &&
		url.searchParams.has("number")
		? url
		: undefined;
}

function property(owner: Record<string, unknown>, name: string): string {
	const matches = asArray(asRecord(owner.properties, "properties").property, "property")
		.map((entry) => asRecord(entry, "property"))
		.filter((entry) => entry["@_name"] === name);
	if (matches.length !== 1) {
		throw new Error("Missing or duplicate report property");
	}
	return asString(asRecord(matches[0], "property")["@_value"], name);
}

export function verifyTerminalReport(
	xml: string,
	expectedUrl: string | undefined,
): string | undefined {
	try {
		SyntaxValidator.validate(xml);
		const parsed: unknown = new XMLParser({
			ignoreAttributes: false,
			isArray: (name) => ["testsuite", "testcase", "property"].includes(name),
		}).parse(xml);
		const suites = asArray(
			asRecord(asRecord(parsed, "XML").testsuites, "testsuites").testsuite,
			"suites",
		);
		if (suites.length !== 1) {
			return "Expected one returned Chromatic build report.";
		}
		const suite = asRecord(suites[0], "suite");
		const expected = buildUrl(expectedUrl);
		const reported = buildUrl(property(suite, "buildUrl"));
		if (
			!expected ||
			!reported ||
			expected.href !== reported.href ||
			reported.searchParams.get("number") !== property(suite, "buildNumber")
		) {
			return "Report does not identify the returned Chromatic build.";
		}
		const status = property(suite, "buildStatus");
		if (!["PASSED", "ACCEPTED"].includes(status)) {
			const label = ["IN_PROGRESS", "PENDING", "BROKEN", "FAILED", "CANCELLED", "DENIED"].includes(
				status,
			)
				? status
				: "unrecognized";
			return `Visual coverage not verified: returned build status is ${label}. Publish-only and unfinished builds are not visual approval.`;
		}
		const cases = asArray(suite.testcase, "testcases");
		if (
			cases.length === 0 ||
			count(asString(suite["@_tests"], "tests")) !== cases.length ||
			count(asString(suite["@_errors"], "errors")) !== 0 ||
			count(asString(suite["@_failures"], "failures")) !== 0
		) {
			return "Report has missing test cases, inconsistent totals, or failures.";
		}
		for (const entry of cases) {
			const testCase = asRecord(entry, "testcase");
			// Chromatic labels this property 'result' but writes the upstream test status.
			if (
				!["PASSED", "ACCEPTED"].includes(property(testCase, "result")) ||
				"failure" in testCase ||
				"error" in testCase
			) {
				return "Visual coverage not verified: a reported test is unfinished or unsuccessful.";
			}
		}
		return undefined;
	} catch {
		return "Missing or invalid structured Chromatic report evidence.";
	}
}

function count(value: string | undefined): number | undefined {
	if (value === undefined || !/^\d+$/u.test(value)) {
		return undefined;
	}
	const parsed = Number(value);
	return Number.isSafeInteger(parsed) ? parsed : undefined;
}

function result(state: string, pass: boolean, message: string) {
	return { state, pass, message };
}

type Verdict = ReturnType<typeof result>;

/**
 * Only a build with errors fails the job. A visual change to review, an account limit, a
 * policy skip and an unfinished build stay notices: none of them says that the code is wrong.
 */
export function failsJob(verdict: Verdict): boolean {
	return verdict.state === "errors";
}

function errorsVerdict(message: string): Verdict {
	return result("errors", false, message);
}

function changesPendingVerdict(): Verdict {
	return result(
		"changes-pending",
		false,
		"The Chromatic build has visual changes that a reviewer must look at in Chromatic. This is not visual approval.",
	);
}

/** A run the policy skipped on purpose, which passes without approving anything. */
function skippedVerdict(env: NodeJS.ProcessEnv): Verdict | undefined {
	if (env.CHROMATIC_OUTCOME !== "skipped") {
		return undefined;
	}
	if (env.CHROMATIC_POLICY_SKIP === "true") {
		return result(
			"policy-skipped",
			true,
			"Not tested: fork or dependency-bot policy. This is not visual approval.",
		);
	}
	return undefined;
}

/** What the action's exit code and outcome say before any count is read. */
function runVerdict(env: NodeJS.ProcessEnv, code: number | undefined): Verdict | undefined {
	if (code === 5 || code === 11 || code === 12) {
		return result(
			"quota-skipped",
			false,
			"Coverage blocked by an account limit. Account owner: resolve the limit, then follow baseline recovery.",
		);
	}
	// Chromatic CLI exit codes: 2 = component errors, 23 = Storybook or a story does not load, 1 = visual
	// changes. 3 (Chromatic's system error), 4 (no stories), 6 (cancelled) and 254 (invalid options) say
	// nothing about the stories, so they stay notices below.
	if (code === 2) {
		return errorsVerdict("The Chromatic build has component or interaction errors. Fix them.");
	}
	if (code === 23) {
		return errorsVerdict(
			"Chromatic could not load the Storybook or one of its stories. Fix the story.",
		);
	}
	if (code === 1) {
		// A build with both changes and errors exits 1 only if its errors do not decide its status.
		if ((count(env.CHROMATIC_ERRORS) ?? 0) > 0 || (count(env.CHROMATIC_INTERACTIONS) ?? 0) > 0) {
			return errorsVerdict("The Chromatic build has component or interaction errors. Fix them.");
		}
		return changesPendingVerdict();
	}
	if (env.CHROMATIC_OUTCOME !== "success" || code !== 0) {
		return result(
			"unavailable",
			false,
			"Chromatic did not complete successfully. Check action logs, credentials and service status before retrying.",
		);
	}
	return undefined;
}

interface Counts {
	captured: number | undefined;
	inherited: number | undefined;
	tests: number | undefined;
	errors: number | undefined;
	changes: number | undefined;
	interactions: number | undefined;
}

interface Coverage {
	captured: number;
	inherited: number;
	changes: number;
}

/** The counts a passing build is described by, or the verdict that stops before that. */
function coverageVerdict(counts: Counts): Verdict | Coverage {
	const { captured, inherited, tests, errors, changes, interactions } = counts;
	if ((errors ?? 0) > 0 || (interactions ?? 0) > 0) {
		return errorsVerdict(
			"The Chromatic build reports component or interaction errors, although the action exited successfully. Fix them.",
		);
	}
	if (
		captured === undefined ||
		inherited === undefined ||
		tests === undefined ||
		tests === 0 ||
		errors !== 0 ||
		changes === undefined ||
		interactions !== 0 ||
		captured + inherited === 0
	) {
		return result(
			"unavailable",
			false,
			"No usable visual coverage evidence. Check account limits, project testing settings and action outputs.",
		);
	}
	return { captured, inherited, changes };
}

export function visualVerdict(env: NodeJS.ProcessEnv, report?: string) {
	const code = count(env.CHROMATIC_CODE);
	const counts: Counts = {
		captured: count(env.CHROMATIC_CAPTURED),
		inherited: count(env.CHROMATIC_INHERITED),
		tests: count(env.CHROMATIC_TESTS),
		errors: count(env.CHROMATIC_ERRORS),
		changes: count(env.CHROMATIC_CHANGES),
		interactions: count(env.CHROMATIC_INTERACTIONS),
	};
	const coverage = skippedVerdict(env) ?? runVerdict(env, code) ?? coverageVerdict(counts);
	if ("state" in coverage) {
		return coverage;
	}
	const reportError =
		report === undefined
			? "Missing structured Chromatic report evidence."
			: verifyTerminalReport(report, env.CHROMATIC_BUILD_URL);
	if (reportError !== undefined) {
		return result("unavailable", false, reportError);
	}
	const { captured, inherited, changes } = coverage;
	return captured > 0
		? result(
				"tested-build",
				true,
				`Returned build: ${captured} captured snapshots, ${inherited} inherited, ${changes} visual changes; passed without errors. Approved builds may be reused: these counts do not prove new captures in this CI run.`,
			)
		: result(
				"inherited",
				true,
				`Returned build: ${inherited} inherited snapshots, no new captures. Reused coverage, not a newly tested baseline.`,
			);
}

/**
 * The `Preview / Storybook` commit status for a verdict. It reads green only when the build holds
 * visual evidence, so a check list never shows a green visual check beside a build that captured
 * nothing. GitHub cuts a status description at 140 characters.
 */
export function commitStatus(verdict: Verdict): {
	state: "success" | "error";
	description: string;
} {
	// A policy skip passes the job but holds no snapshots, so only these two states are evidence.
	if (verdict.state === "tested-build" || verdict.state === "inherited") {
		return {
			state: "success",
			description:
				verdict.state === "tested-build"
					? "Visual snapshots captured. Details opens the Chromatic build of this commit"
					: "Visual snapshots inherited, none new. Details opens the Chromatic build",
		};
	}
	const causes: Record<string, string> = {
		"quota-skipped": "No visual snapshots: Chromatic account limit",
		errors: "Visual or interaction errors in the Chromatic build",
		"changes-pending": "Visual changes to review in Chromatic",
		"policy-skipped": "No visual snapshots: fork or dependency-bot policy",
	};
	// `unavailable` also covers an unfinished run or a missing report, where the build may hold snapshots.
	return {
		state: "error",
		description: `${causes[verdict.state] ?? "Visual coverage unverified"}. Not visual approval`,
	};
}

export function coverageSummary(env: NodeJS.ProcessEnv, report?: string) {
	const verdict = visualVerdict(env, report);
	let link = "";
	const url = buildUrl(env.CHROMATIC_BUILD_URL);
	if (url) {
		link = `\n[Open Chromatic build](${url.href.replaceAll("(", "%28").replaceAll(")", "%29")})\n`;
	}

	return `## Chromatic visual coverage: ${verdict.state}\n\n${verdict.message}\n${link}\nRecovery: [contributor guide](https://github.com/hephaestus-build/Hephaestus/blob/main/docs/contributor/ci-cd.mdx#chromatic-visual-coverage).\n`;
}

if (import.meta.main) {
	if (process.argv[2] === "--clear") {
		rmSync(REPORT_PATH, { force: true });
	} else {
		let report: string | undefined;
		try {
			report = readFileSync(REPORT_PATH, "utf8");
		} catch {
			/* Missing evidence is an unverified verdict, not a script crash. */
		}
		const verdict = visualVerdict(process.env, report);
		const summary = coverageSummary(process.env, report);
		const stepSummary = process.env.GITHUB_STEP_SUMMARY;
		if (isSet(stepSummary)) {
			appendFileSync(stepSummary, summary);
		}
		const output = process.env.GITHUB_OUTPUT;
		if (isSet(output)) {
			const status = commitStatus(verdict);
			appendFileSync(
				output,
				`status-state=${status.state}\nstatus-description=${status.description}\nfails-job=${failsJob(verdict)}\n`,
			);
		}
		console.log(summary);
		// Only a build with errors fails the job. The Evaluate step reads `fails-job` to decide.
		if (failsJob(verdict)) {
			console.log(`::error::${verdict.message}`);
		} else if (!verdict.pass || verdict.state === "policy-skipped") {
			console.log(`::warning::${verdict.message}`);
		}
	}
}
