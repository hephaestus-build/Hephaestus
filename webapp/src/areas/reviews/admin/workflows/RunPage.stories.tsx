import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import published from "./closed-issue.fixture.json";
import standard from "./default.fixture.json";
import { RunPage } from "./RunPage";
import { workflowGraph, type PracticeRun } from "./workflow-graph";

const practices = [
	"Handle partial failures",
	"Protect student names",
	"Test the failure path",
	"Explain the change",
	"Keep updates atomic",
	"Report errors clearly",
	"Check access",
	"Limit retries",
	"Keep tests independent",
	"Name methods clearly",
	"Validate arguments",
	"Use consistent exceptions",
	"Avoid duplicate logic",
	"Check empty lists",
	"Preserve ordering",
	"Keep queries bounded",
	"Log safely",
	"Keep methods focused",
	"Document public methods",
	"Check translations",
	"Use typed responses",
	"Handle missing values",
	"Clean up resources",
] as const;

const checks = practices.map((name, index): PracticeRun => {
	const id = String(index);
	if (index === 0) {
		return {
			id,
			name,
			reason: "The search timed out.",
			span: { start: 4000, end: 42_000, state: "failed" },
		};
	}
	if (index === 1) {
		return {
			id,
			name,
			parts: 5,
			unanswered: 1,
			stages: ["Read sources", "Check changed files"],
			span: { start: 4000, state: "running" },
		};
	}
	return {
		id,
		name,
		span: { start: 4000, end: 10_000 + index * 1000, state: "finished" },
		outcome: index === 9 ? "NOT_MET" : "MET",
	};
});
const meta = preview.meta({
	component: RunPage,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		title: "Finish re-evaluation when a single result fails",
		workflow: "Default · Version 7",
		graph: workflowGraph.parse(standard),
		state: "Running",
		axis: { start: 0, end: 50_000 },
		cost: 1.47,
		group: "targets",
		steps: new Map([
			["targets", { start: 4000, state: "running" }],
			["source", { start: 4000, end: 8000, state: "finished" }],
			["judge", { start: 8000, state: "running" }],
		]),
		practices: checks,
		onOpen: fn(),
	},
});
export const Running = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText(/21 of 23 with a result/u)).toBeVisible();
		await expect(canvas.getByText("5 parts · 1 without an answer")).toBeVisible();
		await expect(canvas.getByText("Read sources · Check changed files")).toBeVisible();
		await expect(canvas.getByText("Without a result")).toBeVisible();
		await expect(canvas.getByText("Not met")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Handle partial failures" }));
		await expect(args.onOpen).toHaveBeenCalledWith({ kind: "practice", id: "0" });
		await expect(canvas.queryByRole("button", { name: /more practices/u })).not.toBeInTheDocument();
		await expect(canvas.getByText("Clean up resources")).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const Before = meta.story({
	args: { state: "Ready", steps: new Map(), practices: [], axis: undefined, cost: undefined },
});
export const Finished = meta.story({
	args: {
		state: "Finished",
		steps: new Map([["targets", { start: 4000, end: 49_000, state: "finished" }]]),
		practices: checks.map((item) =>
			item.id === "1"
				? { ...item, outcome: "MET", span: { start: 4000, end: 49_000, state: "finished" } }
				: item,
		),
	},
});
export const Branches = meta.story({
	args: {
		graph: workflowGraph.parse(published),
		workflow: published.name,
		state: "Ready",
		steps: new Map(),
		practices: [],
		axis: undefined,
		cost: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Read one part")).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const Inspector = meta.story({
	args: {
		selected: {
			kind: "step",
			id: "source",
			content: <p>ExerciseServiceReEvaluationTest.java · Lines 35–46</p>,
		},
	},
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Close details" }));
		await expect(args.onOpen).toHaveBeenCalledWith();
	},
});
export const Mobile = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { selected: { kind: "practice", id: "0", content: <p>The search timed out.</p> } },
	play: async () => expectNoPageOverflow(),
});
export const MissingGraph = meta.story({
	args: {
		graph: undefined,
		group: undefined,
		steps: new Map(),
		reason: "This version is no longer available.",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/21 of 23 with a result/u)).toBeVisible();
		await expect(canvas.queryByText("Workflow steps are unavailable.")).toBeNull();
	},
});
export const CheckInReview = meta.story({
	args: { embedded: true, selected: { kind: "practice", id: "0", content: <p>Check retries</p> } },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Back to review" }));
		await expect(args.onOpen).toHaveBeenCalledWith();
	},
});
