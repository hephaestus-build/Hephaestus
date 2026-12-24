import type { ComponentProps } from "react";
import { expect, fn, type screen, type userEvent as storyUserEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	ActivityPersonLink,
	expectActivityDrawerReflow,
	useActivityDrawerStory,
} from "@/stories/activity-drawer-reflow";
import { ada, OVERVIEW, readyOverview, WORK_LOG } from "@/stories/activity-story-data";
import { withPageBehind } from "@/stories/decorators";
import { settledDrawerPanel } from "@/stories/overlay";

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

function WorkspaceActivityDrawerStory(args: ComponentProps<typeof ActivityDetailDrawer>) {
	const { detail, close } = useActivityDrawerStory();
	return (
		<>
			<ActivityPersonLink />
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
	tags: ["autodocs"],
	decorators: [withPageBehind],
	args: {
		stack: [],
		onClose: fn(),
		pageLabel: "Workspace activity",
		providerType: "GITHUB",
		period: { kind: "preset", preset: "90d" },
		owner: {
			login: ada.login,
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
	await userEvent.click(canvas.getByRole("link", { name: "Ada Lovelace" }));
	return within(await settledDrawerPanel());
}

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	parameters: { layout: "fullscreen", chromatic: { viewports: [320] } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("link", { name: "Ada Lovelace" }));
		await expectActivityDrawerReflow(userEvent);
	},
});

export const Loading = meta.story({
	args: {
		owner: {
			login: ada.login,
			overview: unread,
			workLog: unread,
			categoryWorkLog: unread,
		},
	},
	play: async ({ canvas, userEvent }) => {
		const panel = await openPerson(canvas, userEvent);
		panel.getByText("Loading the summary…");
		panel.getByText("Loading activity…");
		await expect(panel.queryByText("No activity in this range")).not.toBeInTheDocument();
	},
});

/** The person's figures and their timeline fail apart, and neither reads as no activity. */
export const Failed = meta.story({
	args: {
		owner: {
			login: ada.login,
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
			login: ada.login,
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
