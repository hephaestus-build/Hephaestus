import type { ComponentProps } from "react";
import { fn } from "storybook/test";
import preview from "#.storybook/preview";

import {
	ActivityPersonLink,
	expectActivityDrawerReflow,
	useActivityDrawerStory,
} from "@/stories/activity-drawer-reflow";
import { ada, hephaestusRepo, spanOf, TALLY, WORK_LOG } from "@/stories/activity-story-data";
import { withPageBehind } from "@/stories/decorators";

import { parsePublicActivityStack } from "./activity-search";
import type { ActivityWorkLogState } from "./ActivityWorkLog";
import { PublicPersonDrawer } from "./PublicPersonDrawer";

const workLog = {
	status: "ready",
	stale: false,
	items: WORK_LOG.filter((item) =>
		item.actions.every((action) => action.kind === "REVIEW_APPROVED"),
	),
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: fn(),
} satisfies ActivityWorkLogState;

const counts = {
	contributions: TALLY.contributions,
	pullRequestsReviewed: TALLY.pullRequestsReviewed,
	pullRequestsOpened: TALLY.PULL_REQUEST_OPENED,
	pullRequestsMerged: TALLY.PULL_REQUEST_MERGED,
	issuesOpened: TALLY.ISSUE_OPENED,
	peopleHelped: 9,
	activeWeeks: 1,
};
const breakdown = {
	approvals: TALLY.REVIEW_APPROVED,
	changeRequests: 0,
	commentReviews: 0,
};
const span = spanOf("90d");

function PublicPersonDrawerStory(args: ComponentProps<typeof PublicPersonDrawer>) {
	const { detail, close } = useActivityDrawerStory();
	return (
		<>
			<ActivityPersonLink />
			<PublicPersonDrawer
				{...args}
				stack={parsePublicActivityStack(detail)}
				onClose={(depth) => {
					args.onClose(depth);
					close(depth);
				}}
			/>
		</>
	);
}

const meta = preview.meta({
	component: PublicPersonDrawer,
	tags: ["autodocs"],
	decorators: [withPageBehind],
	args: {
		stack: [],
		onClose: fn(),
		providerType: "GITHUB",
		period: { kind: "preset", preset: "90d" },
		person: {
			status: "ready",
			stale: false,
			person: {
				person: ada,
				...span,
				counts,
				breakdown,
				weeks: [{ start: span.from, counts, breakdown }],
				repositories: [
					{
						rowKey: "1",
						repository: { key: hephaestusRepo.nameWithOwner, name: hephaestusRepo.name },
						counts,
					},
				],
				supportedKinds: [
					"REVIEW_APPROVED",
					"PULL_REQUEST_MERGED",
					"PULL_REQUEST_OPENED",
					"ISSUE_OPENED",
				],
			},
		},
		workLog,
		categoryWorkLog: workLog,
	},
	render: (args) => <PublicPersonDrawerStory {...args} />,
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	parameters: { layout: "fullscreen", chromatic: { viewports: [320] } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("link", { name: "Ada Lovelace" }));
		await expectActivityDrawerReflow(userEvent);
	},
});
