import type { ComponentProps, ReactNode } from "react";
import {
	expect,
	fn,
	type screen,
	type userEvent as storyUserEvent,
	waitFor,
	within,
} from "storybook/test";
import preview from "#.storybook/preview";

import { LinkedWorkAction } from "@/areas/work/items/LinkedWorkAction";
import { WorkItemDetails } from "@/areas/work/items/WorkItemDetails";
import {
	ActivityPersonLink,
	expectActivityDrawerReflow,
	useActivityDrawerStory,
} from "@/stories/activity-drawer-reflow";
import { ada, OVERVIEW, readyOverview, WORK_LOG } from "@/stories/activity-story-data";
import { withPageBehind } from "@/stories/decorators";
import { issue, pull } from "@/stories/integrations/examples";
import { settledDrawerPanel } from "@/stories/overlay";
import { minutesBefore } from "@/stories/story-clock";

import { parseActivityStack, WORKSPACE_ACTIVITY_LEVEL_KINDS } from "./activity-search";
import { ActivityDetailDrawer } from "./ActivityDetailDrawer";
import type { ActivityWorkLogState } from "./ActivityWorkLog";

const workLog = {
	status: "ready",
	stale: false,
	items: WORK_LOG,
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: fn(),
} satisfies ActivityWorkLogState;

function WorkspaceActivityDrawerStory({
	children,
	...args
}: ComponentProps<typeof ActivityDetailDrawer> & { children?: ReactNode }) {
	const { detail, close } = useActivityDrawerStory();
	return (
		<>
			{children ?? <ActivityPersonLink />}
			<ActivityDetailDrawer
				{...args}
				stack={parseActivityStack(detail, WORKSPACE_ACTIVITY_LEVEL_KINDS)}
				onClose={(depth) => {
					args.onClose(depth);
					close(depth);
				}}
			/>
		</>
	);
}

const unread = { status: "loading" } as const;
const failed = {
	status: "error",
	error: new Error("Network down"),
	pending: false,
	onRetry: fn(),
} as const;

const meta = preview.meta({
	component: ActivityDetailDrawer,
	decorators: [withPageBehind],
	args: {
		stack: [],
		renderItem: ({ itemId, ...level }) => (
			<WorkItemDetails
				state={{
					status: "ready",
					reference: pull,
					asOf: minutesBefore(7),
					links: [{ label: "Closes", reference: issue, link: <a href="#902" /> }],
				}}
				frame={{ ...level, pageLink: <a href={`#${itemId}`} /> }}
			/>
		),
		onClose: fn(),
		pageLabel: "Work",
		period: { kind: "preset", preset: "90d" },
		owner: {
			user: ada,
			overview: readyOverview(OVERVIEW),
			workLog,
			categoryWorkLog: {
				...workLog,
				items: WORK_LOG.flatMap((item) => {
					const actions = item.actions.filter((action) => action.kind.startsWith("REVIEW_"));
					return actions.length > 0 ? [{ ...item, actions }] : [];
				}),
			},
		},
	},
	render: (args) => <WorkspaceActivityDrawerStory {...args} />,
});

/** Opens the person over the page. */
async function openPerson(
	canvas: Pick<typeof screen, "getByRole">,
	userEvent: Pick<typeof storyUserEvent, "click">,
) {
	await userEvent.click(canvas.getByRole("link", { name: /Ada Lovelace/u }));
	return within(await settledDrawerPanel());
}

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	parameters: { layout: "fullscreen", chromatic: { viewports: [320] } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("link", { name: /Ada Lovelace/u }));
		await expectActivityDrawerReflow(userEvent);
	},
});

export const Loading = meta.story({
	args: {
		owner: {
			overview: unread,
			workLog: unread,
			categoryWorkLog: unread,
		},
	},
	play: async ({ canvas, userEvent }) => {
		const panel = await openPerson(canvas, userEvent);
		panel.getByText("Loading the summary…");
		await panel.findByText("Loading activity…");
		await expect(panel.queryByText("No activity in this range")).not.toBeInTheDocument();
	},
});

/** The person's figures and their timeline fail apart, and neither reads as no activity. */
export const Failed = meta.story({
	args: {
		owner: {
			user: ada,
			overview: failed,
			workLog: failed,
			categoryWorkLog: failed,
		},
	},
	play: async ({ canvas, userEvent }) => {
		const panel = await openPerson(canvas, userEvent);
		await expect(panel.getByText("We could not load the summary")).toBeVisible();
		await expect(panel.getByText("We could not load activity")).toBeVisible();
		await expect(panel.queryByText("No activity in this range")).not.toBeInTheDocument();
	},
});

/** The address names a person who did nothing in this period. */
export const Absent = meta.story({
	args: {
		owner: {
			absent: true,
			overview: readyOverview(OVERVIEW),
			workLog,
			categoryWorkLog: workLog,
		},
	},
	play: async ({ canvas, userEvent }) => {
		const panel = await openPerson(canvas, userEvent);
		await expect(panel.getByText("No activity in this range")).toBeVisible();
		await expect(panel.queryByRole("heading", { name: "Timeline" })).not.toBeInTheDocument();
	},
});

export const Unavailable = meta.story({
	args: {
		owner: { absent: "unavailable", overview: unread, workLog: unread, categoryWorkLog: unread },
	},
	play: async ({ canvas, userEvent }) => {
		const panel = await openPerson(canvas, userEvent);
		await expect(panel.getByText("This person’s activity is unavailable")).toBeVisible();
		await expect(panel.queryByText("Loading the summary…")).not.toBeInTheDocument();
		await expect(panel.queryByText("No activity in this range")).not.toBeInTheDocument();
	},
});

export const LinkedItem = meta.story({
	render: (args) => (
		<WorkspaceActivityDrawerStory {...args}>
			<LinkedWorkAction item={{ itemId: "901", hasLinkedWork: true, work: { reference: pull } }} />
		</WorkspaceActivityDrawerStory>
	),
	play: async ({ canvas, userEvent }) => {
		const action = canvas.getByRole("link", { name: /^Linked work for Save the last stop/u });
		await userEvent.click(action);
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("link", { name: "Open as page" })).toHaveAttribute("href", "#901");
		await expect(panel.getByRole("link", { name: /Closes.*#41/u })).toHaveAttribute("href", "#902");
		await userEvent.click(panel.getByRole("button", { name: "Close" }));
		await waitFor(async () => expect(action).toHaveFocus());
	},
});
