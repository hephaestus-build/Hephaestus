import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import {
	commitStatus,
	coverageSummary,
	failsJob,
	verifyTerminalReport,
	visualVerdict,
} from "./report-chromatic.ts";

const buildUrl = "https://www.chromatic.com/build?appId=abc&number=123";
function terminalReport(status = "PASSED", testStatus = "PASSED", skipped = false) {
	return `<testsuites><testsuite tests="1" failures="0" errors="0" skipped="${skipped ? 1 : 0}"><properties><property name="buildNumber" value="123"/><property name="buildUrl" value="https://www.chromatic.com/build?appId=abc&amp;number=123"/><property name="buildStatus" value="${status}"/></properties><testcase><properties><property name="result" value="${testStatus}"/></properties>${skipped ? "<skipped/>" : ""}</testcase></testsuite></testsuites>`;
}

const tested = {
	CHROMATIC_BUILD_URL: buildUrl,
	CHROMATIC_OUTCOME: "success",
	CHROMATIC_CODE: "0",
	CHROMATIC_CAPTURED: "10",
	CHROMATIC_INHERITED: "20",
	CHROMATIC_TESTS: "30",
	CHROMATIC_ERRORS: "0",
	CHROMATIC_CHANGES: "0",
	CHROMATIC_INTERACTIONS: "0",
};

void test("distinguishes tested-build evidence, inherited and absent coverage", () => {
	assert.equal(visualVerdict(tested, terminalReport()).state, "tested-build");
	assert.match(
		coverageSummary(tested, terminalReport()),
		/do not prove new captures in this CI run/u,
	);
	assert.equal(
		visualVerdict(
			{ ...tested, CHROMATIC_CAPTURED: "0" },
			terminalReport("ACCEPTED", "PASSED", true),
		).state,
		"inherited",
	);
	assert.equal(
		visualVerdict({ ...tested, CHROMATIC_CAPTURED: "0", CHROMATIC_INHERITED: "0" }).pass,
		false,
	);
});

void test("the preview status is green only when the build holds visual evidence", () => {
	const cases = [
		["tested", visualVerdict(tested, terminalReport()), "success", /captured/u],
		[
			"inherited",
			visualVerdict(
				{ ...tested, CHROMATIC_CAPTURED: "0" },
				terminalReport("ACCEPTED", "PASSED", true),
			),
			"success",
			/inherited/u,
		],
		[
			"limited: nothing captured or inherited",
			visualVerdict(
				{ ...tested, CHROMATIC_CAPTURED: "0", CHROMATIC_INHERITED: "0" },
				terminalReport(),
			),
			"error",
			/Visual coverage unverified/u,
		],
		[
			"account limit",
			visualVerdict({ ...tested, CHROMATIC_CODE: "11" }),
			"error",
			/account limit/u,
		],
		[
			"errored",
			visualVerdict({ ...tested, CHROMATIC_ERRORS: "2" }, terminalReport()),
			"error",
			/errors/u,
		],
		[
			"pending change",
			visualVerdict({ ...tested, CHROMATIC_CODE: "1", CHROMATIC_CHANGES: "2" }),
			"error",
			/Visual changes to review in Chromatic/u,
		],
		[
			"skipped",
			visualVerdict({ CHROMATIC_OUTCOME: "skipped", CHROMATIC_POLICY_SKIP: "true" }),
			"error",
			/policy/u,
		],
	] as const;
	for (const [name, verdict, state, description] of cases) {
		const status = commitStatus(verdict);
		assert.equal(status.state, state, name);
		assert.match(status.description, description, name);
		assert.ok(status.description.length <= 140, name);
		if (state === "error") {
			assert.match(status.description, /Not visual approval$/u, name);
		}
	}
});

void test("classifies account limits independently from service errors", () => {
	for (const code of ["5", "11", "12"]) {
		assert.equal(visualVerdict({ ...tested, CHROMATIC_CODE: code }).state, "quota-skipped");
	}
	for (const code of ["3", "6", "201", "202", "220", "255", "999", ""]) {
		assert.equal(visualVerdict({ ...tested, CHROMATIC_CODE: code }).state, "unavailable");
	}
	assert.equal(
		visualVerdict({ ...tested, CHROMATIC_CODE: "201", CHROMATIC_ERRORS: "1" }).state,
		"unavailable",
	);
	assert.equal(visualVerdict({ ...tested, CHROMATIC_CODE: "2" }).state, "errors");
	assert.equal(visualVerdict({ ...tested, CHROMATIC_CODE: "1" }).state, "changes-pending");
});

void test("missing/malformed evidence and action failures never approve coverage", () => {
	for (const key of Object.keys(tested).filter((name) => name !== "CHROMATIC_OUTCOME")) {
		for (const value of [
			undefined,
			"",
			"undefined",
			"NaN",
			"-1",
			"1.5",
			"1e3",
			"9007199254740992",
		]) {
			assert.equal(
				visualVerdict({ ...tested, [key]: value }).pass,
				false,
				`${key}: ${String(value)}`,
			);
		}
	}
	for (const outcome of ["failure", "cancelled", "skipped", ""]) {
		assert.equal(visualVerdict({ ...tested, CHROMATIC_OUTCOME: outcome }).pass, false);
	}
	for (const key of ["CHROMATIC_ERRORS", "CHROMATIC_INTERACTIONS"]) {
		assert.equal(visualVerdict({ ...tested, [key]: "1" }).pass, false);
	}
	assert.equal(visualVerdict({ ...tested, CHROMATIC_TESTS: "0" }).pass, false);
});

void test("policy exemption applies only to an actually skipped action", () => {
	assert.equal(
		visualVerdict({ CHROMATIC_OUTCOME: "skipped", CHROMATIC_POLICY_SKIP: "true" }).state,
		"policy-skipped",
	);
	assert.equal(
		visualVerdict({ CHROMATIC_OUTCOME: "failure", CHROMATIC_POLICY_SKIP: "true" }).pass,
		false,
	);
});

void test("summary links only to a safe Chromatic build URL", () => {
	assert.match(
		coverageSummary({
			...tested,
			CHROMATIC_BUILD_URL: "https://www.chromatic.com/build?appId=abc&number=123",
		}),
		/Open Chromatic build/u,
	);
	for (const url of [
		"javascript:alert(1)",
		"https://evil.example/build",
		"https://www.chromatic.com.evil.example/build",
		"https://user:secret@www.chromatic.com/build",
		"undefined",
	]) {
		assert.doesNotMatch(
			coverageSummary({ ...tested, CHROMATIC_BUILD_URL: url }),
			/Open Chromatic build/u,
		);
	}
});

void test("CLI writes its summary and the job decision, and always exits zero", () => {
	const dir = mkdtempSync(path.join(tmpdir(), "chromatic-report-"));
	try {
		for (const [index, [env, state]] of (
			[
				[tested, "tested-build"],
				[{ ...tested, CHROMATIC_CODE: "2" }, "errors"],
				[{ ...tested, CHROMATIC_CODE: "1" }, "changes-pending"],
				[{ ...tested, CHROMATIC_CODE: "11" }, "quota-skipped"],
				[{ ...tested, CHROMATIC_OUTCOME: "failure", CHROMATIC_CODE: "201" }, "unavailable"],
				[{}, "unavailable"],
				[{ CHROMATIC_OUTCOME: "skipped", CHROMATIC_POLICY_SKIP: "true" }, "policy-skipped"],
			] as const
		).entries()) {
			const summary = path.join(dir, `${index}.md`);
			const output = path.join(dir, `${index}.out`);
			mkdirSync(path.join(dir, "webapp"), { recursive: true });
			writeFileSync(path.join(dir, "webapp/chromatic-report.xml"), terminalReport());
			const run = spawnSync(process.execPath, [path.resolve("scripts/report-chromatic.ts")], {
				cwd: dir,
				env: { ...env, GITHUB_STEP_SUMMARY: summary, GITHUB_OUTPUT: output },
				encoding: "utf8",
			});
			assert.equal(run.status, 0, run.stderr);
			assert.match(
				readFileSync(output, "utf8"),
				new RegExp(
					`^status-state=${state === "tested-build" ? "success" : "error"}\\nstatus-description=.+\\nfails-job=${state === "errors"}\\n$`,
					"u",
				),
			);
			assert.match(readFileSync(summary, "utf8"), new RegExp(`coverage: ${state}`, "u"));
			// Only an error fails the job, and the Evaluate step decides: the script itself exits zero.
			assert.equal(run.stdout.includes("::error::"), state === "errors");
			assert.equal(
				run.stdout.includes("::warning::"),
				state !== "tested-build" && state !== "errors",
			);
		}
	} finally {
		rmSync(dir, { recursive: true, force: true });
	}
});

void test("accepted/reused builds may retain a nonzero change count", () => {
	assert.equal(
		visualVerdict({ ...tested, CHROMATIC_CHANGES: "2" }, terminalReport("ACCEPTED")).state,
		"tested-build",
	);
	assert.equal(
		visualVerdict({ ...tested, CHROMATIC_CHANGES: "2", CHROMATIC_CODE: "1" }).state,
		"changes-pending",
	);
});

void test("only a build with errors fails the job", () => {
	const inherited = { ...tested, CHROMATIC_CAPTURED: "0" };
	const cases = [
		["error by code", { ...tested, CHROMATIC_CODE: "2" }, "errors", true],
		[
			"error by code from a failed action",
			{ ...tested, CHROMATIC_OUTCOME: "failure", CHROMATIC_CODE: "2" },
			"errors",
			true,
		],
		["story does not load", { ...tested, CHROMATIC_CODE: "23" }, "errors", true],
		[
			"changes with errors",
			{ ...tested, CHROMATIC_CODE: "1", CHROMATIC_CHANGES: "3", CHROMATIC_ERRORS: "1" },
			"errors",
			true,
		],
		["error by count", { ...tested, CHROMATIC_ERRORS: "2" }, "errors", true],
		["interaction failure", { ...tested, CHROMATIC_INTERACTIONS: "1" }, "errors", true],
		[
			"pending change",
			{ ...tested, CHROMATIC_CODE: "1", CHROMATIC_CHANGES: "3" },
			"changes-pending",
			false,
		],
		["account limit", { ...tested, CHROMATIC_CODE: "11" }, "quota-skipped", false],
		[
			"policy skip",
			{ CHROMATIC_OUTCOME: "skipped", CHROMATIC_POLICY_SKIP: "true" },
			"policy-skipped",
			false,
		],
		["service failure", { ...tested, CHROMATIC_CODE: "3" }, "unavailable", false],
		["no stories", { ...tested, CHROMATIC_CODE: "4" }, "unavailable", false],
		["unfinished build", tested, "unavailable", false, terminalReport("IN_PROGRESS")],
		["tested build", tested, "tested-build", false, terminalReport()],
		["inherited build", inherited, "inherited", false, terminalReport("ACCEPTED", "PASSED", true)],
	] as const;
	for (const [name, env, state, fails, report] of cases) {
		const verdict = visualVerdict(env, report ?? terminalReport());
		assert.equal(verdict.state, state, name);
		assert.equal(failsJob(verdict), fails, name);
	}
});

void test("publish-only builds cannot pass from positive counters and exit zero", () => {
	const cases = Array.from(
		{ length: 1926 },
		(_, index) =>
			`<testcase><properties><property name="result" value="${index < 266 ? "IN_PROGRESS" : "PASSED"}"/></properties>${index < 266 ? "" : "<skipped/>"}</testcase>`,
	).join("");
	const xml = `<testsuites><testsuite tests="1926" skipped="1660" errors="0" failures="0"><properties><property name="buildNumber" value="5185"/><property name="buildStatus" value="IN_PROGRESS"/><property name="buildUrl" value="https://www.chromatic.com/build?appId=abc&amp;number=5185"/></properties>${cases}</testsuite></testsuites>`;
	const env = {
		...tested,
		CHROMATIC_CAPTURED: "266",
		CHROMATIC_INHERITED: "0",
		CHROMATIC_TESTS: "1820",
		CHROMATIC_BUILD_URL: "https://www.chromatic.com/build?appId=abc&number=5185",
	};
	assert.equal(visualVerdict(env, xml).pass, false);
	assert.match(coverageSummary(env, xml), /IN_PROGRESS/u);
	assert.doesNotMatch(coverageSummary(env, xml), /passed without errors/u);
});

void test("terminal report and child outcomes are required, independently of counts", () => {
	for (const status of [
		"IN_PROGRESS",
		"PENDING",
		"BROKEN",
		"FAILED",
		"CANCELLED",
		"DENIED",
		"unknown",
	]) {
		assert.equal(visualVerdict(tested, terminalReport(status)).pass, false);
		assert.equal(visualVerdict(tested, terminalReport("PASSED", status)).pass, false);
	}
	assert.equal(visualVerdict(tested).pass, false);
	for (const xml of [
		"",
		"<testsuites>",
		"<testsuites/>",
		terminalReport().replace('tests="1"', 'tests="2"'),
		terminalReport().replace('errors="0"', 'errors="1"'),
		terminalReport().replace("</testcase>", "<error/></testcase>"),
	]) {
		assert.equal(visualVerdict(tested, xml).pass, false);
	}
	assert.match(
		verifyTerminalReport(
			terminalReport(),
			"https://www.chromatic.com/build?appId=other&number=123",
		) ?? "",
		/does not identify/u,
	);
});

void test("clear step keeps an old successful report from approving a skipped upload", () => {
	const dir = mkdtempSync(path.join(tmpdir(), "chromatic-stale-"));
	try {
		mkdirSync(path.join(dir, "webapp"));
		writeFileSync(path.join(dir, "webapp/chromatic-report.xml"), terminalReport());
		const script = path.resolve("scripts/report-chromatic.ts");
		assert.equal(spawnSync(process.execPath, [script, "--clear"], { cwd: dir }).status, 0);
		const result = spawnSync(process.execPath, [script], {
			cwd: dir,
			env: tested,
			encoding: "utf8",
		});
		// Informational: the step succeeds and says the coverage is unverified.
		assert.equal(result.status, 0);
		assert.match(result.stdout, /::warning::Missing structured Chromatic report evidence/u);
	} finally {
		rmSync(dir, { recursive: true, force: true });
	}
});
