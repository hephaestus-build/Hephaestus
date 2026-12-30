import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import published from "./closed-issue.fixture.json";
import { workflowGraph } from "./workflow-graph";
import { WorkflowPage } from "./WorkflowPage";

const graph = workflowGraph.parse(published);
const meta = preview.meta({
	component: WorkflowPage,
	tags: ["page"],
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	args: {
		graph,
		name: graph.name,
		source: published.source,
		original: published.source.replace("Read one part", "Read discussion"),
		version: "8",
		active: "7",
		draft: "8",
		versions: ["8", "7"],
		pending: false,
		tests: [
			{
				id: "1",
				title: "Closed with an explanation",
				expected: "MET",
				before: { outcome: "NOT_MET", summary: "The closing comment was not considered." },
				after: { outcome: "MET", summary: "The closing comment explains the decision." },
			},
			{ id: "2", title: "Reopened issue" },
		],
		guidance: "Check the case again without the closing comment.",
		onSave: fn(),
		onSelect: fn(),
		onUse: fn(),
		onTest: fn(),
	},
});
export const Source = meta.story({
	play: async ({ canvas, userEvent }) => {
		await canvas.findByLabelText("Workflow source");
		const step = canvas.getByRole("button", { name: /Read one part/u });
		await userEvent.click(step);
		await expect(step).toHaveAttribute("aria-pressed", "true");
		await userEvent.click(canvas.getByRole("button", { name: "Guidance" }));
		await expect(canvas.getByText("Mentor of Calibration")).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const Versions = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("tab", { name: "Versions" }));
		await canvas.findByLabelText("Workflow source");
		await userEvent.click(canvas.getByRole("button", { name: "Use this version" }));
		await expect(args.onUse).toHaveBeenCalledOnce();
		await userEvent.click(canvas.getByRole("button", { name: "Version 7 · In use" }));
		await expect(args.onSelect).toHaveBeenCalledWith("7");
	},
});
export const Tests = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("tab", { name: "Tests" }));
		await expect(canvas.getByText("Now right")).toBeVisible();
		await expect(canvas.getByText("No expected answer")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Closed with an explanation" }));
		await expect(canvas.getByText("The closing comment explains the decision.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Run test" }));
		await expect(args.onTest).toHaveBeenCalledWith("1");
	},
});
export const NoCases = meta.story({
	args: { tests: [] },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("tab", { name: "Tests" }));
		await expect(canvas.getByText("No saved cases.")).toBeVisible();
	},
});
export const Saving = meta.story({ args: { pending: true } });
export const Unavailable = meta.story({
	args: { graph: undefined, error: "The draft changed. Open the latest version before you save." },
});

export const CalibrationFromReview = meta.story({
	args: { guidanceOpen: true, initialLine: graph.sequence[0]?.line },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Mentor of Calibration")).toBeVisible();
	},
});
