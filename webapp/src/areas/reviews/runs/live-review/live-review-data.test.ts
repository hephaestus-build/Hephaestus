import { expect, it } from "vitest";
import type { Problem } from "@/api/types.gen";
import { reviewDetail } from "@/mocks/fixtures/review-records";
import type { Check, RecordedRun, RunStep, WorkflowRun } from "./live-review";
import { liveReview, reviewCost, selectionAddress, selectionAt } from "./live-review-data";
import { shownState, uncheckedPractices } from "./review-tally";
import { firstFailure, longestWait } from "./run-times";

const target = { run: "run", practiceVersionId: 1 };
const review = reviewDetail({
	outcomes: [
		{
			...target,
			practiceId: 1,
			target: "mine",
			state: "check",
			verdict: "NOT_MET",
			checkId: "check",
		},
		{ ...target, practiceId: 2, target: "other", state: "open" },
	],
	live: { status: "RUNNING", stopping: false, practices: [] },
});
const problem: Problem = {
	id: "problem",
	findingId: "finding",
	checkId: "check",
	position: 0,
	severity: "MAJOR",
	summary: "A trip with no arrival time counts as an overnight trip.",
	explanation: null,
	nextStep: "Return false when the arrival is missing.",
	key: null,
	basis: null,
	citations: [
		{
			sourceKind: "diff",
			hidden: null,
			path: "src/overnight.ts",
			startLine: 43,
			endLine: 43,
			side: "NEW",
			commit: null,
			quote: null,
			sourcePath: null,
			piece: null,
			verification: null,
		},
	],
};
const checksById = new Map([
	["check", { summary: "No arrival time is handled.", problems: [problem] }],
]);
const recordedRun: RecordedRun = {
	run: {
		id: "run",
		name: "Default",
		state: "running",
		cost: 0.12,
		tokens: 1000,
		steps: [{ id: "source", name: "Read sources", kind: "read", state: "finished" }],
	},
	checks: new Map([
		["mine", { name: "Handle missing values", state: "finished", outcome: "NOT_MET" }],
		["other", { name: "Keep tests independent", state: "running" }],
	]),
};
const build = (run = recordedRun) => liveReview({ review, runs: [run], checks: checksById });
const stateOf = (status: string, stopping: boolean) =>
	liveReview({
		review: { ...review, live: { status, stopping, practices: [] } },
		runs: [recordedRun],
		checks: checksById,
	}).state;

it("gives a check its outcome, and its problems with their place", () => {
	const { checks, cost, tokens } = build();
	expect(checks).toMatchObject([
		{
			id: "run/mine",
			practice: "1",
			practiceName: "Handle missing values",
			outcome: "NOT_MET",
			state: "finished",
			summary: "No arrival time is handled.",
			step: "mine",
			checkId: "check",
			problems: [
				{
					summary: problem.summary,
					nextStep: problem.nextStep,
					place: "src/overnight.ts:43",
				},
			],
		},
		{ id: "run/other", practice: "2", state: "running", problems: [] },
	]);
	expect(checks[1]?.outcome).toBeUndefined();
	expect({ cost, tokens }).toStrictEqual({ cost: 0.12, tokens: 1000 });
});

it("leaves out a check without an outcome when the history of its run was not read", () => {
	const { checks } = build({ ...recordedRun, unread: true });
	expect(checks.map(({ id }) => id)).toStrictEqual(["run/mine"]);
});

it("adds the known prices and counts the workflows without one", () => {
	expect(reviewCost([{ cost: 0.31 }, { cost: null }])).toStrictEqual({ cost: 0.31, unpriced: 1 });
	// Nothing is known to have cost anything, so the review is not "Free".
	expect(reviewCost([{ cost: 0 }, { cost: null }])).toStrictEqual({ cost: null, unpriced: 1 });
	expect(reviewCost([{ cost: 0 }])).toStrictEqual({ cost: 0, unpriced: 0 });
	expect(reviewCost([{}, {}])).toStrictEqual({});
});

const check = (practice: string, patch: Partial<Check>): Check => ({
	id: `default/${practice}`,
	run: "default",
	practice,
	practiceName: practice,
	state: "finished",
	problems: [],
	...patch,
});

it("shows a review that ran to its end as partial when a practice has no result", () => {
	const met = check("tests", { outcome: "MET" });
	const lost = check("privacy", { state: "failed" });
	expect(shownState({ state: "finished", checks: [met] })).toBe("finished");
	expect(shownState({ state: "finished", checks: [met, lost] })).toBe("partial");
	// Two workflows that lose the same practice lose one practice.
	expect(uncheckedPractices([met, lost, { ...lost, id: "tests/privacy", run: "tests" }])).toBe(1);
	// A check that still runs is not lost, and a canceled review stays canceled.
	expect(shownState({ state: "running", checks: [check("privacy", { state: "running" })] })).toBe(
		"running",
	);
	expect(shownState({ state: "stopped", checks: [met, lost] })).toBe("stopped");
});

it("says that a review is being canceled only while it is open", () => {
	expect(stateOf("RUNNING", true)).toBe("stopping");
	expect(stateOf("CANCELLED", true)).toBe("stopped");
	expect(stateOf("PARTIAL", false)).toBe("partial");
	expect(stateOf("LATER_VALUE", false)).toBe("running");
});

it("keeps the open check, step or run in the address", () => {
	const data = build();
	for (const selected of [
		{ kind: "check", id: "run/mine" },
		{ kind: "run", id: "run" },
		{ kind: "step", run: "run", id: "source" },
		{ kind: "step", run: "run", id: "mine/judge" },
	] as const) {
		expect(selectionAt(data, selectionAddress(selected))).toStrictEqual(selected);
	}
	expect(selectionAt(data, { step: "gone/1" })).toBeUndefined();
	expect(selectionAddress(undefined)).toStrictEqual({});
});

it.each([
	[`change:v1:${"a".repeat(40)}:${"b".repeat(40)}:${"c".repeat(64)}`, "Reviewed version bbbbbbb"],
	["d".repeat(40), "Reviewed version ddddddd"],
	["4", "Reviewed version 4"],
	[`scm.content:v1:${"e".repeat(64)}`, undefined],
	["f".repeat(64), undefined],
])(
	"names the reviewed version of %s by its short commit, and no key of the server",
	(key, shown) => {
		const data = liveReview({
			review: { ...reviewDetail(), itemVersion: key },
			runs: [],
			checks: new Map(),
		});
		expect(data.version).toBe(shown);
	},
);

it.each([
	{ named: "only the file without a line", patch: { startLine: null }, place: "src/overnight.ts" },
	{ named: "no place without a file", patch: { path: null }, place: undefined },
])("names $named for a problem", ({ patch, place }) => {
	const citations = problem.citations.map((citation) => ({ ...citation, ...patch }));
	const { checks } = liveReview({
		review,
		runs: [recordedRun],
		checks: new Map([["check", { summary: null, problems: [{ ...problem, citations }] }]]),
	});
	expect(checks[0]?.problems).toHaveLength(1);
	expect(checks[0]?.problems[0]?.place).toBe(place);
});

const step = (id: string, patch: Partial<RunStep>): RunStep => ({
	id,
	name: id,
	kind: "step",
	state: "finished",
	...patch,
});
const runOf = (id: string, steps: RunStep[]): WorkflowRun => ({
	id,
	name: id,
	state: "finished",
	steps,
});

it("names the failed step that ended first, and the inner step when it ended with the step that holds it", () => {
	const inner = step("judge", { state: "failed", span: { start: 10, end: 40 } });
	const outer = step("check", { state: "failed", span: { start: 5, end: 40 }, steps: [inner] });
	const later = step("write", { state: "failed", span: { start: 41, end: 50 } });
	const second = runOf("b", [outer]);
	expect(firstFailure([runOf("a", [later]), second])).toStrictEqual({
		run: second,
		step: inner,
		inside: outer,
		at: 40,
	});
});

it("names no failure when no step failed or the failed step has no recorded end", () => {
	const open = step("read", { state: "failed", span: { start: 1 } });
	expect(
		firstFailure([runOf("a", [step("ok", { span: { start: 1, end: 2 } }), open])]),
	).toBeUndefined();
});

it("names the longest wait, counts an open wait up to now, and leaves out a wait that stopped without an end", () => {
	const short = step("gate", { kind: "wait", span: { start: 0, end: 4000 } });
	const waiting = step("pipeline", { kind: "wait", state: "waiting", span: { start: 1000 } });
	const stopped = step("reply", { kind: "wait", state: "stopped", span: { start: 0 } });
	const long = step("model", { kind: "model", span: { start: 0, end: 90_000 } });
	const run = runOf("a", [short, waiting, stopped, long]);
	expect(longestWait([run], 3000)).toMatchObject({ step: short, seconds: 4, open: false });
	expect(longestWait([run], 31_000)).toMatchObject({ step: waiting, seconds: 30, open: true });
});

it("names no wait when no step waited for a second", () => {
	const quick = step("gate", { kind: "wait", span: { start: 0, end: 400 } });
	expect(
		longestWait([runOf("a", [quick, step("read", { span: { start: 0, end: 9000 } })])], 0),
	).toBeUndefined();
});
