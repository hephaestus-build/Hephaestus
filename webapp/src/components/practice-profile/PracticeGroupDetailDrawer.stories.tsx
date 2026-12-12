import { useSearch } from "@tanstack/react-router";
import type { ComponentProps } from "react";
import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { parseDetailStack, stackInSearch } from "@/components/layout/detail-drawer/detail-stack";
import { DetailStackLink } from "@/components/layout/detail-drawer/DetailStackLink";
import { useDetailStack } from "@/components/layout/detail-drawer/use-detail-stack";
import { DEFAULT_PRACTICE_GROUP_SORT } from "@/components/practice-vocabulary/practice-group-list-order";
import { EMPTY_REVIEW_FEED } from "@/components/profile/reviews";
import { withPageBehind, withProvider } from "@/stories/decorators";
import { expectSettledVisible } from "@/stories/overlay";
import { detailPractices } from "@/stories/practice-detail-story-mock-data";
import {
	groups,
	groupStandings,
	OVERVIEW_FIXTURE,
	packagingGroup,
	practicesByGroup,
} from "@/stories/practice-profile-story-mock-data";

import {
	expectControlOnScreen,
	expectDialogFitsViewport,
	expectNoPageOverflow,
	expectNoPanelOverflow,
	expectReachableRowOpeners,
	expectTableFitsItsScroller,
	expectWithinViewport,
} from "@/stories/reflow";
import { expectTouchTarget } from "@/test/controls";

import { composeOverview } from "./compose-overview";
import {
	ALL_PRACTICE_GROUPS_LEVEL,
	PRACTICE_PROFILE_LEVEL_KINDS,
	practiceGroupLevel,
} from "./practice-profile-search";
import { PracticeGroupDetailDrawer } from "./PracticeGroupDetailDrawer";

/**
 * The drawer the Practice profile opens from its `detail` stack. The page's load state reaches
 * every level it draws, so a level never shows a standing the page has not got.
 */
const meta = preview.meta({
	component: PracticeGroupDetailDrawer,
	parameters: { layout: "fullscreen" },
	decorators: [withPageBehind, withProvider("GITHUB")],
	tags: ["autodocs"],
	args: {
		detail: {
			practices: detailPractices,
			feed: { status: "loading" },
			guidance: { status: "loading" },
		},
		detailStack: [{ kind: "practice-group", id: packagingGroup.slug }],
		allPracticeGroups: {
			practicesByGroup,
			sentences: composeOverview(OVERVIEW_FIXTURE).groupSentences,
			sort: DEFAULT_PRACTICE_GROUP_SORT,
			onSortChange: fn(),
			onOpenGroup: fn(),
			onOpenPractice: fn(),
		},
		onClose: fn(),
		onOpenPractice: fn(),
		groups,
		groupStandings,
		state: { status: "ready" },
		practiceTab: "feedback",
		skeletonRows: 4,
		reviews: {
			list: {
				feed: EMPTY_REVIEW_FEED,
				onOpenReview: fn(),
				onKindChange: fn(),
				onSinceChange: fn(),
			},
			open: {
				state: { status: "loading" },
				groupOf: () => groups[0],
				onOpenPractice: fn(),
				filters: {},
				onFiltersChange: fn(),
			},
		},
		onSelectionChange: fn(),
	},
	argTypes: {
		detail: { control: false },
		detailStack: { control: false },
		allPracticeGroups: { control: false },
		reviews: { control: false },
	},
});

const PRACTICES = { name: "Practices in this group" } as const;

export const Default = meta.story({
	play: async () => {
		const table = await screen.findByRole("table", PRACTICES);
		await expectSettledVisible(table);
		await expect(table).not.toHaveAttribute("aria-busy");
	},
});

/** The page's standings are on their way, so the open level draws its shape and claims nothing. */
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async () => {
		const table = await screen.findByRole("table", PRACTICES);
		await expectSettledVisible(table);
		await expect(table).toHaveAttribute("aria-busy", "true");
	},
});

export const LoadFailed = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 503 }, onRetry: fn() } },
	play: async ({ args }) => {
		await expectSettledVisible(
			await screen.findByText("We could not load your standing for Packaging work for review"),
		);
		await userEvent.click(screen.getByRole("button", { name: "Retry" }));
		if (args.state.status !== "error") {
			throw new Error("This story renders the error state.");
		}
		await expect(args.state.onRetry).toHaveBeenCalledTimes(1);
	},
});

function PracticeGroupDrawerStory(args: ComponentProps<typeof PracticeGroupDetailDrawer>) {
	const detail = useSearch({ strict: false, select: (search) => stackInSearch(search.detail) });
	const stack = useDetailStack();
	return (
		<>
			<DetailStackLink entry={ALL_PRACTICE_GROUPS_LEVEL}>All practice groups</DetailStackLink>
			<PracticeGroupDetailDrawer
				{...args}
				detailStack={parseDetailStack(detail, PRACTICE_PROFILE_LEVEL_KINDS)}
				onClose={(depth) => {
					args.onClose(depth);
					stack.close(depth);
				}}
				allPracticeGroups={{
					...args.allPracticeGroups,
					onOpenGroup: (group) => {
						args.allPracticeGroups.onOpenGroup?.(group);
						stack.open(practiceGroupLevel(group.slug));
					},
				}}
			/>
		</>
	);
}

export const Reflow = meta.story({
	...Default.input,
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	render: (args) => <PracticeGroupDrawerStory {...args} />,
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("link", { name: "All practice groups" }));
		const groupsPanel = await screen.findByRole("dialog", { name: "All practice groups" });
		await expectSettledVisible(groupsPanel);
		await expectNoPageOverflow();
		await expectNoPanelOverflow(groupsPanel);
		await expectDialogFitsViewport(groupsPanel);
		const groupList = within(groupsPanel);
		const close = groupList.getByRole("button", { name: "Close" });
		await expectControlOnScreen(close);
		const open = groupList.getByRole("button", { name: /Open group.*Packaging work for review/u });
		await expectReachableRowOpeners([open]);
		await userEvent.click(groupList.getByText("Packaging work for review"));

		const groupPanel = await screen.findByRole("dialog", { name: "Packaging work for review" });
		await expectSettledVisible(groupPanel);
		await expectDialogFitsViewport(groupPanel);
		await expectNoPageOverflow();
		await expectNoPanelOverflow(groupPanel);

		const group = within(groupPanel);
		const crumb = group.getByRole("button", { name: "All practice groups" });
		await expectWithinViewport(crumb);
		await expectTouchTarget(crumb);
		const back = group.getByRole("button", { name: "Back" });
		await expectControlOnScreen(back);
		const practices = group.getByRole("table", PRACTICES);
		await expectTableFitsItsScroller(practices);
		await expectReachableRowOpeners(
			within(practices).getAllByRole("button", { name: /^Open practice/u }),
		);
	},
});
