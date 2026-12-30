import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { withPageBehind, withStandardPage } from "@/stories/decorators";
import { issue, merge, pull, review } from "@/stories/integrations/examples";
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
		await expect(canvas.getByRole("heading", { name: "Linked work" })).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { state: { ...ready, reference: pull, links: [], revision: undefined } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Linked work")).toBeNull();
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
		await expect(within(panel).getByRole("link", { name: "Open as page" })).toHaveAttribute(
			"href",
			"#1802",
		);
	},
});
