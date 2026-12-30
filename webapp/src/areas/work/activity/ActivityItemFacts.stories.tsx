import { expect, screen } from "storybook/test";
import preview from "#.storybook/preview";
import type { SourceActivity } from "@/api/types.gen";
import { thread, merge, pull, board, notes } from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ActivityItemFacts } from "./ActivityItemFacts";

const base = {
	reference: thread,
	itemId: "77",
	hasLinkedWork: false,
	omitted: 0,
	actions: [],
	occurrences: [],
} satisfies SourceActivity;
function person(id: string, title: string, source = thread.origin) {
	return exampleReference({
		kind: "person",
		id,
		title,
		provider: source.provider,
		sourceKey: source.sourceKey,
	});
}
const author = person("a", "Jo Kim");
const discussion = {
	...base,
	replyCount: 4,
	author,
	participants: [
		author,
		person("b", "Lee Park"),
		person("c", "Ari Rowan"),
		person("d", "Cam Cole"),
	],
} satisfies SourceActivity;
const meta = preview.meta({
	component: ActivityItemFacts,
	parameters: { layout: "padded" },
	args: { item: discussion },
	render: (args) => (
		<div className="max-w-72">
			<ActivityItemFacts {...args} />
		</div>
	),
});

export const Discussion = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("4 replies")).toBeVisible();
		await expect(canvas.queryByText("Jo Kim")).toBeNull();
		await expect(canvas.getByText("Lee Park")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "1 more" }));
		await expect(await screen.findByText("Cam Cole")).toBeVisible();
	},
});

export const Document = meta.story({
	args: { item: { ...base, reference: notes, lastEditor: person("e", "Eli West", notes.origin) } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Eli West")).toBeVisible();
	},
});

export const Board = meta.story({
	args: { item: { ...base, reference: board, stickyCount: 1 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 sticky note")).toBeVisible();
	},
});

export const MergeRequest = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		item: {
			...base,
			reference: merge,
			pipelineStatus: "FAILURE",
			approvalCount: 0,
			labels: ["priority::high", "chart_axis_stays_fixed_with_a_hidden_series", "needs tests"].map(
				(title, id) => ({
					id,
					color: "b60205",
					reference: exampleReference({
						provider: merge.origin.provider,
						sourceKey: merge.origin.sourceKey,
						kind: "scm.label",
						id: String(id),
						title,
					}),
				}),
			),
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Pipeline failed")).toBeVisible();
		await expect(canvas.getByText("0 approvals")).toBeVisible();
		await expect(canvas.getByText("priority::high")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "1 more" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const PullRequest = meta.story({
	args: { item: { ...base, reference: pull, pipelineStatus: "FAILURE", approvalCount: 2 } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Some checks were not successful")).toBeVisible();
		await expect(canvas.getByText("2 approvals")).toBeVisible();
	},
});

export const AlreadyShown = meta.story({
	args: {
		item: {
			...discussion,
			participants: [author, { ...author, id: "x", availability: "REMOVED" }],
			omitted: 1,
			actions: [{ kind: "REPLIED", count: 4 }],
		},
	},
	play: async ({ canvasElement }) => {
		await expect(canvasElement.firstElementChild).toBeEmptyDOMElement();
	},
});

export const Unavailable = meta.story({
	args: { item: { ...discussion, reference: { ...thread, availability: "REMOVED" } } },
	play: async ({ canvasElement }) => {
		await expect(canvasElement.firstElementChild).toBeEmptyDOMElement();
	},
});

export const Empty = meta.story({ args: { item: base } });
