import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { WorkItem } from "@/api/types.gen";
import { pull, sam, unavailable } from "@/integrations/items/token-examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { WorkRow, WorkReference, WorkCard } from "./WorkRow";

const change = {
	type: "PULL_REQUEST",
	id: 192,
	reference: { ...pull, itemId: "change-18", state: undefined },
	state: "OPEN",
	isDraft: false,
	author: { id: 5, login: "sam", reference: { ...sam, origin: pull.origin } },
	reviewers: [
		{
			state: "REQUESTED",
			user: {
				id: 7,
				login: "lee",
				reference: {
					...sam,
					origin: pull.origin,
					id: "lee",
					nativeLabel: "lee",
					title: "Lee Park",
				},
			},
		},
	],
	createdAt: minutesBefore(185),
	updatedAt: minutesBefore(18),
	checks: "FAILURE",
} satisfies WorkItem;

const meta = preview.meta({
	component: WorkRow,
	args: {
		item: change,
		viewer: "member",
		itemLink: (id) => <a href={`#work-${id}`} />,
	},
});

export const Default = meta.story({
	args: { aside: "Requested by Lee Park on Friday" },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Review requested")).toBeVisible();
		await expect(canvas.getByText("Checks failing")).toBeVisible();
		await expect(canvas.getByText("atlas/web#18")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Save the last stop" })).toHaveAttribute(
			"href",
			"#work-change-18",
		);
		await expect(canvas.getByText("Requested by Lee Park on Friday")).toBeVisible();
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
	},
});
export const InRepository = meta.story({
	args: { hidePlace: true, item: { ...change, reviewDecision: "CHANGES_REQUESTED" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Changes requested")).toBeVisible();
		await expect(canvas.getByText("#18")).toBeVisible();
		await expect(canvas.queryByText(/atlas\/web/u)).toBeNull();
	},
});
export const InTrail = meta.story({
	render: (args) => (
		<div className="max-w-48">
			<WorkReference {...args} />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("#18")).toBeVisible();
		await expect(canvas.getByRole("link")).toHaveTextContent("Save the last stop");
		await expectNoPageOverflow();
	},
});
export const Visitor = meta.story({
	args: {
		viewer: "visitor",
		item: {
			...change,
			author: undefined,
			reviewers: undefined,
			reference: { ...change.reference, itemId: undefined },
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Checks failing")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByText(/sam|lee|requested|\byou\b/iu)).toBeNull();
	},
});
export const Unavailable = meta.story({
	args: { item: { ...change, reference: unavailable } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByText(/last stop|sam|lee|checks/iu)).toBeNull();
	},
});
export const LongTitle = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: {
		item: {
			...change,
			reference: {
				...change.reference,
				title:
					"Keep the selected stop when someone opens a saved route on a phone and the station name has changed",
			},
		},
	},
	render: (args) => <WorkCard {...args} />,
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Review requested")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Activity = meta.story({
	args: {
		item: {
			reference: { ...pull, itemId: undefined },
			itemId: "scoped-change",
			actions: [],
			occurrences: [],
			hasLinkedWork: false,
			omitted: 0,
			scm: {
				work: change,
				actions: [],
				occurrences: [],
				people: [],
				hasLinkedWork: false,
				id: "group",
				lastOccurredAt: minutesBefore(1),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Review requested")).toBeVisible();
		await expect(canvas.getByRole("link")).toHaveAttribute("href", "#work-scoped-change");
	},
});
export const ReferenceOnly = meta.story({
	args: { item: { ...pull, itemId: "short" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("link")).toHaveAttribute("href", "#work-short");
		await expect(canvas.queryByText("Review requested")).toBeNull();
	},
});
