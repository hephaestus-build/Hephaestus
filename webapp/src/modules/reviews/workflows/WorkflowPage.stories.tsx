import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import published from "@/mocks/fixtures/closed-issue-workflow.json";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { workflowGraph } from "./shared/workflow-graph";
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
		tests: <p>The tests of this version</p>,
		guidance: "Check the case again without the closing comment.",
		onSave: fn(),
		onSelect: fn(),
		onUse: fn(),
		onTests: fn(),
	},
});
export const Source = meta.story({
	play: async ({ canvas, userEvent }) => {
		await canvas.findByLabelText("Workflow source");
		const step = canvas.getByRole("button", { name: /Read one part/u });
		await userEvent.click(step);
		await expect(step).toHaveAttribute("aria-pressed", "true");
		await userEvent.click(canvas.getByRole("button", { name: "Guidance" }));
		await expect(canvas.getByText("Hephaestus during calibration")).toBeVisible();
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
/** The tab shows what the route gives it. The table of tests has its own stories. */
export const Tests = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("tab", { name: "Tests" }));
		await expect(canvas.getByText("The tests of this version")).toBeVisible();
		await expect(args.onTests).toHaveBeenCalledWith(true);
	},
});
/** A link to one test case opens the page on its tab. */
export const OpenedOnTests = meta.story({
	args: { testsOpen: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("tab", { name: "Tests" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await expect(canvas.getByText("The tests of this version")).toBeVisible();
	},
});
export const Saving = meta.story({ args: { pending: true } });
export const Unavailable = meta.story({
	args: { graph: undefined, error: "The draft changed. Open the latest version before you save." },
});

export const CalibrationFromReview = meta.story({
	args: { guidanceOpen: true, initialLine: graph.sequence[0]?.line },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus during calibration")).toBeVisible();
	},
});

export const InvalidDraft = meta.story({
	args: {
		diagnostic: {
			source: published.source,
			line: 1,
			message: 'Unknown name "discussion". Choose from comments.',
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Edit" }));
		await expect(await canvas.findByRole("alert")).toHaveTextContent(
			'Line 1 · Unknown name "discussion". Choose from comments.',
		);
	},
});
