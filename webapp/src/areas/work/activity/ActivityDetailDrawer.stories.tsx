import type { ComponentProps } from "react";
import { fn } from "storybook/test";
import preview from "#.storybook/preview";

import {
	ActivityPersonLink,
	expectActivityDrawerReflow,
	useActivityDrawerStory,
} from "@/stories/activity-drawer-reflow";
import { ada, OVERVIEW, readyOverview, WORK_LOG } from "@/stories/activity-story-data";
import { withPageBehind } from "@/stories/decorators";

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

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	parameters: { layout: "fullscreen", chromatic: { viewports: [320] } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("link", { name: "Ada Lovelace" }));
		await expectActivityDrawerReflow(userEvent);
	},
});
