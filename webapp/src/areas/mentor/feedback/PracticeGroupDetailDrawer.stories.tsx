import { useSearch } from "@tanstack/react-router";
import type { ComponentProps } from "react";
import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { parseDetailStack, stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { withPageBehind, withProvider } from "@/stories/decorators";
import { expectSettledVisible } from "@/stories/overlay";
import { detailPractices } from "@/stories/practice-detail-story-mock-data";
import { NO_PRACTICE_OBSERVATIONS } from "@/stories/practice-level-parts";
import { groupLevelExample, PracticeGroupsTableExample } from "@/stories/practice-profile-levels";
import { groups, groupStandings, packagingGroup } from "@/stories/practice-profile-story-mock-data";

import {
	ALL_PRACTICE_GROUPS_LEVEL,
	openLevelId,
	PRACTICE_PROFILE_LEVEL_KINDS,
	practiceGroupLevel,
} from "@/components/practice-vocabulary/practice-profile-address";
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

import { PracticeGroupDetailDrawer } from "./PracticeGroupDetailDrawer";

/**
 * The drawer the Practice profile opens from its `detail` stack. The page's load state reaches
 * every level it draws, so a level never shows a standing the page has not got. The route draws
 * the "All practice groups" table, the group's level and the two review levels; these stories open
 * neither review level, whose own stories show them.
 */
const meta = preview.meta({
	component: PracticeGroupDetailDrawer,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind, withProvider("GITHUB")],
	args: {
		detail: {
			practices: detailPractices,
			guidance: { status: "loading" },
		},
		detailStack: [{ kind: "practice-group", id: packagingGroup.slug }],
		allPracticeGroups: <PracticeGroupsTableExample />,
		groupLevel: groupLevelExample,
		onClose: fn(),
		onOpenPractice: fn(),
		groups,
		groupStandings,
		state: { status: "ready" },
		practiceTab: "feedback",
		practiceParts: NO_PRACTICE_OBSERVATIONS,
		reviewsLevel: () => null,
		reviewLevel: () => null,
		onSelectionChange: fn(),
	},
	argTypes: {
		detail: { control: false },
		detailStack: { control: false },
		allPracticeGroups: { control: false },
		practiceParts: { control: false },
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

export const VisiblePattern = meta.story({
	args: {
		patternFor: (slug) =>
			slug === "scope-one-reviewable-change" ? { cleanCount: 1, cleanNeeded: 3 } : undefined,
	},
	play: async () => {
		await expectSettledVisible(await screen.findByText("Has open feedback"));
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
	const detailStack = parseDetailStack(detail, PRACTICE_PROFILE_LEVEL_KINDS);
	return (
		<>
			<DetailStackLink entry={ALL_PRACTICE_GROUPS_LEVEL}>All practice groups</DetailStackLink>
			<PracticeGroupDetailDrawer
				{...args}
				detailStack={detailStack}
				onClose={(depth) => {
					args.onClose(depth);
					stack.close(depth);
				}}
				allPracticeGroups={
					<PracticeGroupsTableExample
						state={args.state}
						openGroupSlug={openLevelId(detailStack, "practice-group")}
						onOpenGroup={(group) => stack.open(practiceGroupLevel(group.slug))}
					/>
				}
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
