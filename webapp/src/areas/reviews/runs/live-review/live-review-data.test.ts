import { expect, it } from "vitest";
import type { Problem, RunEvent, RunSummary } from "@/api/types.gen";
import { reviewDetail } from "@/areas/reviews/runs/admin/fixtures";
import {
	findStep,
	firstFailure,
	longestWait,
	reviewCost,
	shownState,
	uncheckedPractices,
	type Check,
	type RunStep,
	type Selection,
	type WorkflowRun,
} from "./live-review";
import {
	liveReview,
	selectedEvents,
	selectionAddress,
	selectionAt,
	workComments,
	type RunFeed,
} from "./live-review-data";

const at = (second: number) => new Date(Date.UTC(2026, 2, 21, 8, 20, second));
const event = (rest: Partial<RunEvent>): RunEvent => ({
	position: 0,
	kind: "progress",
	path: [],
	ids: [],
	sourcePath: [],
	attempts: [],
	...rest,
});
const call = {
	id: "call",
	attempt: 1,
	call: "judge",
	inputTokens: 900,
	outputTokens: 100,
	startedAt: at(12),
	dispatchedAt: at(12),
	endedAt: at(20),
};
const mine = ["targets", "1", "mine"];
const events = [
	event({ node: "source", operation: "read", path: ["source", "1"], state: "running", at: at(0) }),
	event({
		node: "source",
		operation: "read",
		path: ["source", "1"],
		state: "finished",
		at: at(10),
		detailId: "read",
	}),
	event({ kind: "expected", path: ["targets", "1"], ids: ["mine", "other"] }),
	event({ node: "judge", path: [...mine, "judge", "1"], state: "running", at: at(11) }),
	event({
		node: "judge",
		operation: "agent",
		path: [...mine, "judge", "1"],
		state: "finished",
		at: at(21),
		attempts: [call],
		detailId: "answer",
	}),
	event({
		node: "judge",
		path: ["targets", "1", "other", "judge", "1"],
		state: "running",
		at: at(11),
	}),
].map((item, index) => ({ ...item, position: index + 1 }));
const graph = {
	name: "Default",
	sequence: [
		{ kind: "read" as const, id: "source", label: "source", body: [] },
		{
			kind: "each" as const,
			id: "targets",
			label: "targets",
			body: [{ kind: "agent" as const, id: "judge", label: "Check the practice", body: [] }],
		},
		{ kind: "agent" as const, id: "feedback", label: "Write the feedback", body: [] },
	],
};
const summary: RunSummary = {
	run: "run",
	kind: "review",
	state: "running",
	queuedAt: at(0),
	startedAt: at(0),
	lastProgressAt: at(21),
	workflow: "default",
	version: "v7",
};
const target = { run: "run", practiceId: 1, practiceVersionId: 1 };
const review = reviewDetail({
	runs: [summary],
	outcomes: [
		{
			...target,
			target: "mine",
			practiceName: "Handle missing values",
			state: "check",
			verdict: "NOT_MET",
			checkId: "check",
		},
		{
			...target,
			practiceId: 2,
			target: "other",
			practiceName: "Keep tests independent",
			state: "open",
		},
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
const whole: RunFeed = { summary, events, graph, version: 7 };
const build = (costs = true, feed = whole) =>
	liveReview({ review, feeds: [feed], checks: checksById, costs });
const stepOf = (run: WorkflowRun | undefined, id: string) => findStep(run?.steps ?? [], id);
const stateOf = (status: string, stopping: boolean) =>
	liveReview({
		review: { ...review, live: { status, stopping, practices: [] } },
		feeds: [{ summary, events, graph }],
		checks: checksById,
		costs: false,
	}).data.state;
const recordsOf = ({ data, histories }: ReturnType<typeof build>, selected: Selection) =>
	selectedEvents(histories, data, selected)?.events.flatMap((item) => item.detailId ?? []);

it("puts each check under the step that holds the checks, with its own steps", () => {
	const [run] = build().data.runs;
	expect(run).toMatchObject({ id: "run", name: "Default", version: 7, state: "running" });
	expect(run?.steps.map((step) => [step.id, step.name, step.kind, step.state])).toStrictEqual([
		["source", "Read sources", "read", "finished"],
		["targets", "Check practices", "parallel", "running"],
		["feedback", "Write the feedback", "model", "queued"],
	]);
	const checks = stepOf(run, "targets");
	expect(checks?.note).toBe("1 of 2");
	expect(checks?.span).toStrictEqual({ start: at(11).getTime(), end: undefined });
	expect(checks?.steps?.map((step) => [step.id, step.name, step.state])).toStrictEqual([
		["mine", "Handle missing values", "finished"],
		["other", "Keep tests independent", "running"],
	]);
	expect(stepOf(run, "mine/judge")).toMatchObject({
		name: "Check the practice",
		kind: "model",
		state: "finished",
		span: { model: [{ start: at(12).getTime(), end: at(20).getTime() }] },
	});
});

it("gives a check its outcome, and its problems with their place", () => {
	const { checks } = build().data;
	expect(checks).toMatchObject([
		{
			id: "run/mine",
			practice: "1",
			outcome: "NOT_MET",
			state: "finished",
			summary: "No arrival time is handled.",
			step: "mine",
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
});

it("keeps a missing price apart from a price of zero, and hides cost from a reader without it", () => {
	expect(build().data.runs[0]?.cost).toBeNull();
	expect(build().data.cost).toBeNull();
	const priced = { summary: { ...summary, costUsd: 0.12 }, events, graph, version: 7 };
	expect(build(true, priced).data.cost).toBe(0.12);
	const free = { summary: { ...summary, costUsd: 0 }, events, graph, version: 7 };
	expect(build(true, free).data.runs[0]?.cost).toBe(0);
	expect(build(true, free).data.cost).toBe(0);
	const quiet = { summary, events: events.slice(0, 2), graph, version: 7 };
	expect(build(true, quiet).data.runs[0]?.cost).toBeUndefined();
	expect(build(false, priced).data.cost).toBeUndefined();
	expect(build().data.tokens).toBe(1000);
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

it("names the steps of a run by the journal when the reader has no workflow", () => {
	const [run] = build(true, {
		summary: { ...summary, state: "finished" },
		events,
		graph: undefined,
	}).data.runs;
	expect(run?.name).toBe("default");
	expect(run?.steps.map((step) => [step.id, step.name, step.kind])).toStrictEqual([
		["source", "Read sources", "read"],
		["targets", "Check practices", "parallel"],
	]);
	expect(stepOf(run, "mine/judge")?.name).toBe("Check the practice");
});

it("keeps the open check, step or run in the address", () => {
	const built = build();
	const { data } = built;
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

	expect(recordsOf(built, { kind: "check", id: "run/mine" })).toStrictEqual(["answer"]);
	expect(recordsOf(built, { kind: "step", run: "run", id: "mine/judge" })).toStrictEqual([
		"answer",
	]);
	expect(recordsOf(built, { kind: "step", run: "run", id: "source" })).toStrictEqual(["read"]);
	expect(recordsOf(built, { kind: "run", id: "run" })).toBeUndefined();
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
		const { data } = liveReview({
			review: { ...reviewDetail(), itemVersion: key },
			feeds: [],
			checks: new Map(),
			costs: true,
		});
		expect(data.version).toBe(shown);
	},
);

it("puts the problems of one unconfirmed comment together, and leaves out a state it does not know", () => {
	const entry = { state: "SAYING", unsure: true, sendKey: "w-1" } as const;
	const checks = [
		{
			problems: [
				{ id: "p1", summary: "First." },
				{ id: "p2", summary: "Second." },
			],
		},
	];
	const decidedAt = at(1);
	const plain = { answered: undefined, removal: undefined, removalKey: undefined };
	expect(
		workComments(
			{
				n: 4,
				canDecide: true,
				entries: [
					{ ...entry, problemId: "p1", person: 7 },
					{ ...entry, problemId: "p2", person: 7 },
					{ problemId: "p3", state: "SAID", unsure: false, decidedBy: "Lena", decidedAt },
					{ problemId: "p1", person: 8, state: "PLANNED", unsure: false },
					// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- A later server can send a new state.
					{ problemId: "p4", state: "LATER" as "SAID", unsure: false },
				],
			},
			checks,
		),
	).toStrictEqual([
		{ id: "w-1", state: "unconfirmed", problems: ["First.", "Second."], ...plain },
		{ id: "p3/", state: "sent", problems: [], ...plain, answered: { by: "Lena", at: decidedAt } },
		{ id: "p1/8", state: "waiting", problems: ["First."], ...plain },
	]);
});

it("joins the problems of one comment that its author can have removed", () => {
	const said = { state: "SAID", unsure: false, commentKey: "c-1" } as const;
	expect(
		workComments(
			{
				n: 4,
				canDecide: true,
				entries: [
					{ ...said, problemId: "p1", removal: "HELD" },
					{ ...said, problemId: "p2", removal: "HELD" },
					// An admin sees what became of the request, and has no key for one.
					{ ...said, problemId: "p3", commentKey: undefined, removal: "REMOVED" },
					{ problemId: "p4", state: "SAYING", unsure: false, removal: "REMOVED" },
					{ problemId: "p5", state: "SAYING", unsure: true, removal: "REMOVED" },
				],
			},
			[],
		).map(({ id, state, removal, removalKey }) => ({ id, state, removal, removalKey })),
	).toStrictEqual([
		{ id: "c-1", state: "sent", removal: "held", removalKey: "c-1" },
		{ id: "p3/", state: "removed", removal: undefined, removalKey: undefined },
		{ id: "p4/", state: "removed", removal: undefined, removalKey: undefined },
		{ id: "p5/", state: "removed", removal: undefined, removalKey: undefined },
	]);
});

it.each([
	{ now: "waits in an open run", state: "running", expected: "queued" },
	{ now: "was skipped by an ended run", state: "canceled", expected: "skipped" },
])("shows the checks once, before the journal names them: a check $now", ({ state, expected }) => {
	const open = review.outcomes.map(({ run, target: id, practiceId, practiceVersionId }) => ({
		run,
		target: id,
		practiceId,
		practiceVersionId,
		practiceName: `Practice ${practiceId}`,
		state: "open",
	}));
	const [run] = liveReview({
		review: { ...review, outcomes: open },
		feeds: [{ summary: { ...summary, state }, events: events.slice(0, 2), graph }],
		checks: checksById,
		costs: true,
	}).data.runs;
	expect(run?.steps.map((step) => [step.id, step.state])).toStrictEqual([
		["source", "finished"],
		["targets", expected],
		["feedback", expected],
	]);
	const targets = stepOf(run, "targets");
	expect(targets).toMatchObject({ name: "Check practices", note: "0 of 2", span: undefined });
	expect(targets?.steps?.map((step) => [step.id, step.state])).toStrictEqual([
		["mine", expected],
		["other", expected],
	]);
});

it.each([
	[{ failed: 2 }, "3 parts · 2 without an answer"],
	[{ failed: 0 }, "3 parts"],
	[{}, "3 parts"],
])("counts the parts of a check, and the parts that gave no answer: %o", (counts, note) => {
	const parts = [...mine, "parts", "1"];
	const list = [
		...events,
		event({ kind: "expected", path: parts, ids: ["1", "2", "3"] }),
		event({ path: parts, counts }),
	];
	const [run] = build(true, { ...whole, events: list }).data.runs;
	expect(stepOf(run, "mine")?.note).toBe(note);
});

it("says that a step was tried again, and why it failed", () => {
	const failed = event({
		node: "source",
		operation: "read",
		path: ["source", "2"],
		state: "failed",
		at: at(12),
		attempt: 2,
		reason: "A later code",
	});
	const [run] = build(true, { ...whole, events: [...events, failed] }).data.runs;
	expect(stepOf(run, "source")).toMatchObject({
		state: "failed",
		note: "Attempt 2",
		reason: "The reason is unavailable.",
	});
});

it.each([
	{ named: "only the file without a line", patch: { startLine: null }, place: "src/overnight.ts" },
	{ named: "no place without a file", patch: { path: null }, place: undefined },
])("names $named for a problem", ({ patch, place }) => {
	const citations = problem.citations.map((citation) => ({ ...citation, ...patch }));
	const { data } = liveReview({
		review,
		feeds: [whole],
		checks: new Map([["check", { summary: null, problems: [{ ...problem, citations }] }]]),
		costs: true,
	});
	expect(data.checks[0]?.problems).toHaveLength(1);
	expect(data.checks[0]?.problems[0]?.place).toBe(place);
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
