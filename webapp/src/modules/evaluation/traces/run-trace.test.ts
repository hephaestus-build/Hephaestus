import { expect, it } from "vitest";
import type { RunEvent, RunSummary } from "@/api/types.gen";
import { reviewDetail } from "@/mocks/fixtures/review-records";
import {
	findStep,
	type Selection,
	type WorkflowRun,
} from "@/modules/reviews/runs/shared/live-review";
import { runTrace, selectedEvents, type RunFeed } from "./run-trace";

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
	reviewId: "review",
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
		},
		{
			...target,
			practiceId: 2,
			target: "other",
			practiceName: "Keep tests independent",
			state: "open",
		},
	],
	live: {
		status: "RUNNING",
		stopping: false,
		workflows: [{ key: "default", name: "Tests and failure paths", state: "OPEN" }],
		practices: [],
	},
});
const whole: RunFeed = { summary, events, graph, version: 7 };
const build = (costs = true, feed = whole) => runTrace(feed, review, costs);
const stepOf = (run: WorkflowRun, id: string) => findStep(run.steps, id);

it("puts each check under the step that holds the checks, with its own steps", () => {
	const { run } = build();
	expect(run).toMatchObject({ id: "run", name: "Default", version: 7, state: "running" });
	expect(run.steps.map((step) => [step.id, step.name, step.kind, step.state])).toStrictEqual([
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

it("says where each check of the run stands", () => {
	expect([...build().checks]).toStrictEqual([
		[
			"mine",
			{
				name: "Handle missing values",
				state: "finished",
				outcome: "NOT_MET",
				reason: undefined,
			},
		],
		[
			"other",
			{
				name: "Keep tests independent",
				state: "running",
				outcome: undefined,
				reason: undefined,
			},
		],
	]);
});

it("keeps a missing price apart from a price of zero, and hides cost from a reader without it", () => {
	expect(build().run.cost).toBeNull();
	const priced = { ...whole, summary: { ...summary, costUsd: 0.12 } };
	expect(build(true, priced).run.cost).toBe(0.12);
	const free = { ...whole, summary: { ...summary, costUsd: 0 } };
	expect(build(true, free).run.cost).toBe(0);
	const quiet = { ...whole, events: events.slice(0, 2) };
	expect(build(true, quiet).run.cost).toBeUndefined();
	expect(build(false, priced).run.cost).toBeUndefined();
	expect(build().run.tokens).toBe(1000);
});

it("names the steps of a run by the journal when the reader has no workflow", () => {
	const { run } = build(true, {
		summary: { ...summary, state: "finished" },
		events,
		graph: undefined,
	});
	expect(run.name).toBe("Tests and failure paths");
	expect(run.steps.map((step) => [step.id, step.name, step.kind])).toStrictEqual([
		["source", "Read sources", "read"],
		["targets", "Check practices", "parallel"],
	]);
	expect(stepOf(run, "mine/judge")?.name).toBe("Check the practice");
});

const recordsOf = (selected: Selection) =>
	selectedEvents(
		[build()],
		{
			checks: [
				{
					id: "run/mine",
					run: "run",
					practice: "1",
					practiceName: "Handle missing values",
					state: "finished",
					problems: [],
					step: "mine",
				},
			],
		},
		selected,
	)?.events.flatMap((item) => item.detailId ?? []);

it("names the stored records of the open check or step", () => {
	expect(recordsOf({ kind: "check", id: "run/mine" })).toStrictEqual(["answer"]);
	expect(recordsOf({ kind: "step", run: "run", id: "mine/judge" })).toStrictEqual(["answer"]);
	expect(recordsOf({ kind: "step", run: "run", id: "source" })).toStrictEqual(["read"]);
	expect(recordsOf({ kind: "run", id: "run" })).toBeUndefined();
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
	const { run } = runTrace(
		{ summary: { ...summary, state }, events: events.slice(0, 2), graph },
		{ ...review, outcomes: open },
		true,
	);
	expect(run.steps.map((step) => [step.id, step.state])).toStrictEqual([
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
	const { run } = build(true, { ...whole, events: list });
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
	const { run } = build(true, { ...whole, events: [...events, failed] });
	expect(stepOf(run, "source")).toMatchObject({
		state: "failed",
		note: "Attempt 2",
		reason: "The reason is unavailable.",
	});
});
