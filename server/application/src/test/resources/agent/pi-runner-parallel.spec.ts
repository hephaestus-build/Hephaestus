import assert from "node:assert/strict";
import {
	existsSync,
	mkdtempSync,
	realpathSync,
	readFileSync,
	rmSync,
	writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import nodePath from "node:path";
import { test } from "node:test";

import { executionReportSchema } from "../../../../../../docker/agents/practice-scripts/lib/core/contract.ts";
import {
	capturedLines,
	recordProgram,
	SESSION_CANDIDATE,
	type SessionBehaviour,
	field,
	practiceIndexOf,
	readJsonFile,
	runRunner,
	stagePractices,
	stagedRequest,
} from "./program-host-runner.ts";

function resultsOf(cwd: string) {
	const body = stagedRequest(cwd);
	const results = field(body, "results");
	assert.ok(Array.isArray(results));
	return { body, results: results.map((result: unknown) => result) };
}

/** The clock of a run that ends at its budget: past the budget, and short of the watchdog 30 s after it. */
const TO_THE_BUDGET_END = 65_000;

const CITES_THE_CHANGE = {
	...SESSION_CANDIDATE,
	problems: SESSION_CANDIDATE.problems.map((problem) => ({
		...problem,
		citations: [
			{
				sourceKind: "scm.pull-request.diff",
				sourcePath: "evidence/change.json",
				path: "src/Auth.java",
				side: "NEW",
				startLine: 10,
				endLine: 10,
				quote: "+ insecure();",
			},
		],
	})),
};

void test("the next session waits for the content of the one before it, not for its early headers or its end", async () => {
	const cwd = realpathSync(mkdtempSync(nodePath.join(tmpdir(), "pi-opening-stagger-")));
	try {
		stagePractices(cwd, [
			{ slug: "leader" },
			{ slug: "follower" },
			// It declares the change alone, so its result cites the change and not the record.
			{
				slug: "other",
				readsSources: ["scm.pull-request.diff"],
				session: { submits: [CITES_THE_CHANGE] },
			},
		]);
		const exit = await runRunner(
			cwd,
			{},
			{
				PI_HOST_STREAM_DELAYS: JSON.stringify({ leader: 250 }),
				// `leader` runs until `other` has started. If the runner starts a session only after the one before it,
				// the hold times out first and the order below fails.
				PI_HOST_HOLD_UNTIL_STARTED: JSON.stringify({ leader: "other" }),
			},
		);
		assert.equal(exit.status, 0, exit.stderr);
		const events = capturedLines(cwd, "model-events");
		const position = (event: string, slug: string) => {
			const index = events.findIndex(
				(row) => field(row, "event") === event && field(row, "slug") === slug,
			);
			assert.ok(index !== -1, `${slug} must emit ${event}`);
			return index;
		};
		assert.ok(position("headers", "leader") < position("stream", "leader"));
		assert.ok(position("start", "follower") > position("stream", "leader"));
		assert.ok(position("start", "other") > position("stream", "leader"));
		assert.ok(position("start", "follower") < position("finish", "leader"));
		assert.ok(position("start", "other") < position("finish", "leader"));
		assert.equal(resultsOf(cwd).results.length, 3);
	} finally {
		rmSync(cwd, { recursive: true, force: true });
	}
});

void test("a session limit of one measures the practices one after another, in waves the pool can serve", async () => {
	const cwd = realpathSync(mkdtempSync(nodePath.join(tmpdir(), "pi-waves-")));
	try {
		stagePractices(cwd, [{ slug: "z-last" }, { slug: "a-first" }, { slug: "m-middle" }]);
		const exit = await runRunner(
			cwd,
			{},
			{
				PI_HOST_DELAYS: JSON.stringify({ "z-last": 100, "a-first": 100, "m-middle": 100 }),
				PI_SESSION_LIMIT: "1",
			},
		);
		assert.equal(exit.status, 0, exit.stderr);
		const starts = capturedLines(cwd, "model-start").map((row) => field(row, "at"));
		const finishes = capturedLines(cwd, "model-finish").map((row) => field(row, "at"));
		assert.equal(starts.length, 3);
		assert.ok(starts.every((at): at is number => typeof at === "number"));
		assert.ok(finishes.every((at): at is number => typeof at === "number"));
		const order = starts.toSorted((a, b) => a - b);
		const done = finishes.toSorted((a, b) => a - b);
		assert.ok(
			order.slice(1).every((start, index) => start >= (done[index] ?? Number.POSITIVE_INFINITY)),
			"each session starts after the one before it finished",
		);
		assert.match(exit.stderr, /review\.paced sessions_at_once=1 /u);
		assert.partialDeepStrictEqual(readJsonFile(cwd, "out/practice-coverage.json"), {
			evaluated: 3,
			eligible: 3,
		});
	} finally {
		rmSync(cwd, { recursive: true, force: true });
	}
});

void test("three isolated model sessions overlap, retain each candidate and receipt, and submit in practice order", async () => {
	const cwd = realpathSync(mkdtempSync(nodePath.join(tmpdir(), "pi-parallel-")));
	try {
		stagePractices(cwd, [{ slug: "z-last" }, { slug: "a-first" }, { slug: "m-middle" }]);
		const exit = await runRunner(
			cwd,
			{},
			{
				PI_HOST_HOLD_UNTIL_STARTED: JSON.stringify({
					"z-last": ["a-first", "m-middle"],
					"a-first": ["z-last", "m-middle"],
					"m-middle": ["z-last", "a-first"],
				}),
				// The delays only change the finish order once all three calls have started.
				PI_HOST_DELAYS: JSON.stringify({ "z-last": 10, "m-middle": 60, "a-first": 110 }),
			},
		);
		assert.equal(exit.status, 0, exit.stderr);
		const starts = capturedLines(cwd, "model-start").map((row) => field(row, "at"));
		const finishEvents = capturedLines(cwd, "model-finish");
		const finishes = finishEvents.map((row) => field(row, "at"));
		assert.equal(starts.length, 3);
		assert.equal(finishes.length, 3);
		assert.ok(starts.every((at): at is number => typeof at === "number"));
		assert.ok(finishes.every((at): at is number => typeof at === "number"));
		assert.ok(
			Math.max(...starts) < Math.min(...finishes),
			"all calls start before any call completes",
		);
		const practiceOrder = ["a-first", "m-middle", "z-last"];
		assert.notDeepEqual(
			finishEvents.map((row) => field(row, "slug")),
			practiceOrder,
			"calls must finish out of practice order",
		);
		const { body, results } = resultsOf(cwd);
		assert.deepEqual(
			results.map((result: unknown) => field(result, "practiceSlug")),
			practiceOrder,
		);
		assert.deepEqual(field(body, "nonResults"), []);
		for (const result of results) {
			const coverage = field(field(result, "candidate"), "coverage");
			assert.equal(field(coverage, "complete"), true);
			assert.equal(field(coverage, "reads"), 1);
		}
		assert.partialDeepStrictEqual(readJsonFile(cwd, "out/practice-coverage.json"), {
			evaluated: 3,
			eligible: 3,
		});
		assert.partialDeepStrictEqual(readJsonFile(cwd, "out/usage.json"), {
			totalCalls: 3,
			inputTokens: 3000,
			outputTokens: 300,
		});
		const notes = readFileSync(nodePath.join(cwd, "work/notes/review.md"), "utf8");
		assert.ok(notes.indexOf("a-first:") < notes.indexOf("m-middle:"));
		assert.ok(notes.indexOf("m-middle:") < notes.indexOf("z-last:"));
		assert.match(exit.stderr, /review\.paced sessions_at_once=\d+/u);
	} finally {
		rmSync(cwd, { recursive: true, force: true });
	}
});

type Ownership = "opening" | "native-read" | "sibling-only" | "claimed-only";

const CHANGE_SIBLING = recordProgram(`await from.evidence.record("change.json");`).replace(
	'consulted: ["scm.pull-request.core"]',
	'consulted: ["scm.pull-request.core", "scm.pull-request.diff"]',
);

/** A result that decides nothing, so it needs its own read of the change, whatever it says it consulted. */
function undecided(ownership: Ownership) {
	return {
		...SESSION_CANDIDATE,
		outcome: "DOES_NOT_APPLY",
		problems: undefined,
		citations: SESSION_CANDIDATE.problems[0]?.citations,
		evidence: {
			inapplicability: {
				consulted:
					ownership === "claimed-only"
						? ["scm.pull-request.core", "scm.pull-request.diff"]
						: ["scm.pull-request.core"],
				prerequisite: "user interface views",
				ruledOutBy: "The record names one changed Java file.",
			},
		},
	};
}

// A change that the opening shows, and a change too long for it. One sibling package reads the change in both.
const CHANGE_OWNERS: readonly Ownership[][] = [
	["opening"],
	["native-read", "sibling-only", "claimed-only"],
];
for (const natives of CHANGE_OWNERS) {
	void test(`swapped completion orders preserve candidates and non-results with change evidence owned by ${natives.join(", ")}`, async (t) => {
		const admissions: unknown[] = [];
		for (const earlier of ["sibling", "native"] as const) {
			const cwd = realpathSync(mkdtempSync(nodePath.join(tmpdir(), "pi-parallel-evidence-")));
			try {
				stagePractices(cwd, [
					...natives.map((ownership) => ({
						slug: ownership,
						session: { submits: [undecided(ownership)] },
					})),
					{ slug: "z-sibling", program: CHANGE_SIBLING },
				]);
				if (!natives.includes("opening")) {
					writeFileSync(
						nodePath.join(cwd, "work/change/diff.patch"),
						readFileSync(nodePath.join(cwd, "work/change/diff.patch"), "utf8") +
							" diff context".repeat(6000),
					);
				}
				const behaviours: Record<string, SessionBehaviour> = { "native-read": "read-change" };
				const exit = await runRunner(cwd, behaviours, {
					PI_HOST_FIRST_COMPLETIONS: earlier === "sibling" ? "z-sibling" : natives.join(","),
				});
				assert.equal(exit.status, 0, exit.stderr);
				const { body, results } = resultsOf(cwd);
				const resultOf = (slug: string) =>
					results.find((result) => field(result, "practiceSlug") === slug);
				const captured = (name: string, slug: string) =>
					capturedLines(cwd, name).filter((row) => field(row, "slug") === slug);
				const practices = practiceIndexOf(cwd);
				const loggedAt = (line: string) => {
					const at = exit.stderr.indexOf(line);
					assert.ok(at !== -1, `${line} is logged`);
					return at;
				};
				for (const ownership of natives) {
					await t.test(`${ownership}, ${earlier} first`, () => {
						const accepted = ownership === "opening" || ownership === "native-read";
						assert.equal(resultOf(ownership) !== undefined, accepted);
						const nonResults = field(body, "nonResults");
						assert.ok(Array.isArray(nonResults));
						assert.deepEqual(
							nonResults.filter((row: unknown) => field(row, "practiceSlug") === ownership),
							accepted ? [] : [{ practiceSlug: ownership, reason: "EVIDENCE_NOT_READ" }],
						);
						assert.deepEqual(captured("reads", ownership), [
							{
								slug: ownership,
								path:
									ownership === "native-read" ? "work/change/diff.patch" : "evidence/metadata.json",
							},
						]);
						assert.equal(
							field(captured("prompts", ownership)[0], "changeSupplied"),
							ownership === "opening",
						);
						assert.equal(
							loggedAt("workflow.finished practices=1") <
								loggedAt(
									`practice.program_finished practice=${practices.indexOf(ownership)} program=built_in`,
								),
							earlier === "sibling",
						);
					});
				}
				assert.partialDeepStrictEqual(field(resultOf("z-sibling"), "readReceipts"), [
					{
						sourceKind: "scm.pull-request.diff",
						sourcePath: "evidence/change.json",
						status: "COMPLETE",
					},
				]);
				admissions.push({ results, nonResults: field(body, "nonResults") });
			} finally {
				rmSync(cwd, { recursive: true, force: true });
			}
		}
		assert.deepEqual(admissions[0], admissions[1]);
	});
}

void test("the deadline retains finished work, names the waiting session and ends running and queued practices", async () => {
	const cwd = realpathSync(mkdtempSync(nodePath.join(tmpdir(), "pi-parallel-deadline-")));
	try {
		stagePractices(
			cwd,
			["z-running", "a-finished", "y-waiting", "b-queued"].map((slug) => ({ slug })),
		);
		const exit = await runRunner(
			cwd,
			{ "z-running": "hang", "y-waiting": "hang" },
			{
				PI_HOST_COLD_LEADER: "y-waiting",
				PI_HOST_CLOCK: JSON.stringify({
					after: { staging: 1, prompts: 3 },
					to: TO_THE_BUDGET_END,
				}),
			},
		);
		assert.equal(exit.status, 78, exit.stderr);
		// The record as it lay on disk while the session waited: a runner that is stopped leaves only that.
		const [open] = capturedLines(cwd, "open-sessions");
		assert.ok(Array.isArray(open), exit.stderr);
		const waiting: unknown = open.find(
			(session: unknown) => field(session, "practice") === "y-waiting",
		);
		assert.equal(field(waiting, "phase"), "turn");
		assert.equal(typeof field(waiting, "turn"), "string");
		assert.equal(typeof field(waiting, "modelWaitMs"), "number");
		assert.equal(typeof field(waiting, "quietMs"), "number");
		assert.deepEqual(field(readJsonFile(cwd, "out/runner-debug.json"), "open"), []);
		const { results } = resultsOf(cwd);
		const body = readJsonFile(cwd, "out/result.json");
		assert.deepEqual(capturedLines(cwd, "admission"), []);
		assert.deepEqual(
			results.map((result: unknown) => field(result, "practiceSlug")),
			["a-finished"],
		);
		assert.deepEqual(field(body, "nonResults"), [
			{ practiceSlug: "b-queued", reason: "DEADLINE" },
			{ practiceSlug: "y-waiting", reason: "DEADLINE" },
			{ practiceSlug: "z-running", reason: "DEADLINE" },
		]);
		assert.deepEqual(
			capturedLines(cwd, "prompts")
				.map((row) => field(row, "slug"))
				.toSorted((a, b) => String(a).localeCompare(String(b))),
			["a-finished", "y-waiting", "z-running"],
		);
		const report = executionReportSchema.parse(readJsonFile(cwd, "out/practice-scripts.json"));
		assert.equal(
			report.practices.find((practice) => practice.practiceSlug === "b-queued")?.stopReason,
			"deadline",
		);
		assert.partialDeepStrictEqual(readJsonFile(cwd, "out/practice-coverage.json"), {
			evaluated: 1,
			eligible: 4,
		});
	} finally {
		rmSync(cwd, { recursive: true, force: true });
	}
});

void test("a session that stays busy and never stops is left behind, so the watchdog never ends the review", async () => {
	const cwd = realpathSync(mkdtempSync(nodePath.join(tmpdir(), "pi-parallel-unsettled-")));
	try {
		stagePractices(
			cwd,
			["a-finished", "z-busy"].map((slug) => ({ slug })),
		);
		// The busy session answers without a result. Asking it once more waits 30 s for it to go idle, and stopping it
		// waits 30 s more: past the watchdog at budget + 30 s, unless measuring returns without it.
		const exit = await runRunner(
			cwd,
			{ "z-busy": "silent" },
			{
				AGENT_BUDGET_MS: "30000",
				PI_HOST_COLD_LEADER: "z-busy",
				PI_HOST_BUSY: "z-busy",
				PI_HOST_UNSETTLED_STOP: "z-busy",
				// Measuring returns 20 s after the budget and the watchdog fires 30 s after it. The clock stops between
				// them, so the runner keeps real seconds to write its output.
				PI_HOST_CLOCK: JSON.stringify({ after: { "idle-waits": 1, staging: 1 }, to: 51_000 }),
			},
		);
		assert.ok(
			!existsSync(nodePath.join(cwd, "out/watchdog-killed.json")),
			"the watchdog ended the review",
		);
		assert.equal(exit.status, 78, exit.stderr);
		assert.match(exit.stderr, /measurement\.left_at_deadline sessions_left=1/u);
		assert.deepEqual(
			resultsOf(cwd).results.map((result: unknown) => field(result, "practiceSlug")),
			["a-finished"],
		);
		assert.deepEqual(field(readJsonFile(cwd, "out/result.json"), "nonResults"), [
			{ practiceSlug: "z-busy", reason: "DEADLINE" },
		]);
	} finally {
		rmSync(cwd, { recursive: true, force: true });
	}
});

void test("a call that no provider answers holds every other practice back and claims nothing", async () => {
	const cwd = realpathSync(mkdtempSync(nodePath.join(tmpdir(), "pi-parallel-waiting-")));
	try {
		stagePractices(
			cwd,
			["a-waiting", "b-queued", "c-queued"].map((slug) => ({ slug })),
		);
		const exit = await runRunner(
			cwd,
			{ "a-waiting": "hang" },
			{
				PI_HOST_COLD_LEADER: "a-waiting",
				PI_HOST_CLOCK: JSON.stringify({ after: { prompts: 1 }, to: TO_THE_BUDGET_END }),
			},
		);
		assert.equal(exit.status, 76, exit.stderr);
		assert.deepEqual(
			capturedLines(cwd, "prompts").map((row) => field(row, "slug")),
			["a-waiting"],
		);
		assert.deepEqual(capturedLines(cwd, "admission"), []);
	} finally {
		rmSync(cwd, { recursive: true, force: true });
	}
});

void test("a session stop failure preserves completed siblings for admission and starts no further practice", async () => {
	const cwd = realpathSync(mkdtempSync(nodePath.join(tmpdir(), "pi-parallel-stop-")));
	try {
		stagePractices(
			cwd,
			["a-finished", "z-stop", "y-running", "b-queued"].map((slug) => ({ slug })),
		);
		const exit = await runRunner(
			cwd,
			{ "y-running": "hang" },
			{
				PI_HOST_STOP_FAILURE: "z-stop",
				PI_HOST_COLD_LEADER: "y-running",
				PI_HOST_DELAYS: JSON.stringify({ "z-stop": 150 }),
			},
		);
		assert.equal(exit.status, 78, exit.stderr);
		assert.deepEqual(capturedLines(cwd, "admission"), []);
		assert.deepEqual(
			resultsOf(cwd).results.map((result: unknown) => field(result, "practiceSlug")),
			["a-finished"],
		);
		assert.ok(!capturedLines(cwd, "prompts").some((row) => field(row, "slug") === "b-queued"));
	} finally {
		rmSync(cwd, { recursive: true, force: true });
	}
});
