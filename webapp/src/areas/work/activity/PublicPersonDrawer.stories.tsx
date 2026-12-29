import type { ComponentProps } from "react";
import { expect, fn, type screen, type userEvent as storyUserEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	ActivityPersonLink,
	expectActivityDrawerReflow,
	useActivityDrawerStory,
} from "@/stories/activity-drawer-reflow";
import { ada, hephaestusRepo, spanOf, TALLY, WORK_LOG } from "@/stories/activity-story-data";
import { withPageBehind } from "@/stories/decorators";
import { settledDrawerPanel } from "@/stories/overlay";

import { parsePublicActivityStack } from "./activity-search";
import type { ActivityWorkLogState } from "./ActivityWorkLog";
import { PublicPersonDrawer } from "./PublicPersonDrawer";

const workLog = {
	status: "ready",
	stale: false,
	items: WORK_LOG.flatMap(({ id, work, actions, lastOccurredAt }) => {
		const published = actions.filter(({ kind }) => kind === "REVIEW_APPROVED");
		return work && published.length > 0
			? [{ id, lastOccurredAt, actions: published, work: { reference: work.reference } }]
			: [];
	}),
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
	decorators: [withPageBehind],
	args: {
		stack: [],
		onClose: fn(),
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
						repository: { key: "hephaestus-build/Hephaestus", reference: hephaestusRepo.reference },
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

/** The page already published this person's name, so the drawer shows it while their activity loads. */
export const Loading = meta.story({
	args: { person: { status: "loading" }, seed: ada },
	play: async ({ canvas, userEvent }) => {
		const panel = await openPerson(canvas, userEvent);
		await expect(panel.getByRole("heading", { level: 2, name: /Ada Lovelace/u })).toBeVisible();
		await panel.findByText("Loading this person’s activity…");
		await expect(panel.queryByText("No activity in this range")).not.toBeInTheDocument();
	},
});

/** A failed person read withholds the identity and timeline, even if the timeline did load. */
export const Failed = meta.story({
	args: {
		person: { status: "error", error: new Error("Network down"), pending: false, onRetry: fn() },
		workLog: { ...workLog, items: WORK_LOG },
	},
	play: async ({ canvas, userEvent }) => {
		const panel = await openPerson(canvas, userEvent);
		await expect(panel.getByText("We could not load this person’s activity")).toBeVisible();
		await expect(panel.getByText("We could not load activity")).toBeVisible();
		await expect(panel.queryByRole("link", { name: /opens in a new tab/u })).toBeNull();
	},
});
