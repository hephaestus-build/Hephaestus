import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { withPageBehind, withStandardPage } from "@/stories/decorators";
import { issue, merge, pull, review, thread } from "@/stories/integrations/examples";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";
import { expectNoPageOverflow, expectNoPanelOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { WorkItemDetails, type WorkItemState } from "./WorkItemDetails";

const ready = {
	status: "ready",
	reference: merge,
	asOf: minutesBefore(7),
	revision: "7b398e1",
	review: {
		recordedAt: minutesBefore(18),
		counts: { NOT_MET: 1, MET: 3, DOES_NOT_APPLY: 2, COULD_NOT_DETERMINE: 1 },
		link: <a href="#review" />,
	},
	links: [
		{
			label: "Closes",
			reference: { ...issue, origin: merge.origin, place: merge.place, url: undefined },
			link: <a href="#4101" />,
		},
		{ label: "Includes", reference: review, link: <a href="#2301" /> },
	],
} satisfies WorkItemState;

const meta = preview.meta({
	component: WorkItemDetails,
	parameters: { layout: "fullscreen" },
	args: {
		state: ready,
		frame: { back: <PageBackLink onClick={fn()}>Back to Work</PageBackLink> },
	},
	decorators: [withStandardPage],
	tags: ["page"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: /Keep the route after a reload !18/u }),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Open in GitLab/u })).toHaveAttribute(
			"href",
			merge.url,
		);
		await expect(canvas.getByRole("link", { name: /Closes.*#41/u })).toHaveAttribute(
			"href",
			"#4101",
		);
		const linked = canvas.getByRole("heading", { name: "Linked work" });
		await expect(linked).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Your latest review" })).toAppearBefore(
			linked,
		);
		const results = within(canvas.getByRole("list", { name: "Observations in this review" }));
		await expect(results.getAllByRole("listitem")).toHaveLength(4);
		await expect(results.getByText("not met")).toHaveTextContent("1 not met");
		await expect(canvas.getByRole("link", { name: "Open review" })).toHaveAttribute(
			"href",
			"#review",
		);
	},
});

export const Empty = meta.story({
	args: { state: { ...ready, reference: pull, links: [], review: undefined, revision: undefined } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Linked work")).toBeNull();
		await expect(canvas.queryByText("Your latest review")).toBeNull();
		await expect(canvas.queryByRole("link", { name: "Open review" })).toBeNull();
		await expect(canvas.queryByText("Current discussion")).toBeNull();
		await expect(canvas.getByRole("link", { name: /Open in GitHub/u })).toHaveAttribute(
			"href",
			pull.url,
		);
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

const onRetry = fn();
export const Failed = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

export const Unavailable = meta.story({
	args: { state: { status: "error", error: { status: 404 }, pending: false, onRetry } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByRole("button", { name: /Retry/u })).toBeNull();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Drawer = meta.story({
	tags: ["!page", "drawer-level"],
	parameters: { docs: isolatedDocs },
	decorators: [withPageBehind],
	render: ({ state }) => (
		<InLevelStack
			entry={{ kind: "item", id: "1802" }}
			path={{ behind: [{ label: "Work", depth: 0 }], onClose: fn() }}
		>
			{(level) => (
				<WorkItemDetails state={state} frame={{ ...level, pageLink: <a href="#1802" /> }} />
			)}
		</InLevelStack>
	),
	play: async () => {
		const panel = await settledDrawerPanel();
		await expectNoPanelOverflow(panel);
		await expect(
			within(panel).getByRole("heading", { level: 3, name: "Your latest review" }),
		).toBeVisible();
		await expect(within(panel).getByRole("link", { name: "Open review" })).toHaveAttribute(
			"href",
			"#review",
		);
		await expect(within(panel).getByRole("link", { name: "Open as page" })).toHaveAttribute(
			"href",
			"#1802",
		);
	},
});

const stamp = (minutes: number) => (minutesBefore(minutes).getTime() / 1000).toFixed(6);
const part = {
	status: "ready",
	reference: thread,
	asOf: minutesBefore(1),
	links: [],
	discussion: {
		threadTs: stamp(19),
		partial: true,
		messages: [
			{
				ts: stamp(17),
				sentAt: minutesBefore(17),
				reply: true,
				edited: true,
				author: "Kim",
				text: "The last stop disappears when I reload the map.",
				details: {
					observedAt: minutesBefore(2),
					reactions: { eyes: 2 },
					files: [{ type: "png", bytes: 860 }],
				},
			},
			{
				ts: stamp(16),
				sentAt: minutesBefore(16),
				reply: true,
				edited: false,
				author: "Ali",
				text: "I can reproduce it offline.",
			},
		],
	},
} satisfies WorkItemState;

export const PartialDiscussion = meta.story({
	args: { state: part },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("This is part of the thread.")).toBeVisible();
		await expect(canvas.getByText("Kim")).toBeVisible();
		await expect(canvas.getByText("I can reproduce it offline.")).toBeVisible();
		await expect(canvas.getByRole("img", { name: "eyes" })).toBeVisible();
		await expect(canvas.getByText("860 bytes · png")).toBeVisible();
		await expect(canvas.queryByText("Your latest review")).toBeNull();
		await expectNoPageOverflow();
	},
});
