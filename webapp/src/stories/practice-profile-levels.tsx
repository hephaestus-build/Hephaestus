import {
	composeGroupOverview,
	composeOverview,
} from "@/areas/mentoring/conversations/feedback/compose-overview";
import type { PracticePattern } from "@/areas/mentoring/conversations/feedback/practice-pattern";
import type { GroupLevel } from "@/areas/mentoring/conversations/feedback/PracticeGroupDetailDrawer";
import { PracticePatternLine } from "@/areas/mentoring/conversations/feedback/PracticePatternLine";
import {
	AllPracticeGroupsTable,
	type AllPracticeGroupsTableProps,
} from "@/areas/reviews/checks/summary/AllPracticeGroupsTable";
import { PracticeGroupDetailLevel } from "@/areas/reviews/checks/summary/PracticeGroupDetailLevel";
import {
	DEFAULT_PRACTICE_GROUP_SORT,
	sortPracticeGroups,
} from "@/areas/reviews/vocabulary/practice-group-list-order";

import { detailPractices } from "./practice-detail-story-mock-data";
import {
	groups,
	groupStandings,
	OVERVIEW_FIXTURE,
	packagingGroup,
	packagingStanding,
	practicesByGroup,
} from "./practice-profile-story-mock-data";

const noop = () => undefined;

/** The sentences under each group of the "All practice groups" table, as the route composes them. */
export const groupSentencesOf = (overview: Parameters<typeof composeOverview>[0]) =>
	composeOverview(overview).groupSentences;

/** What the route composes for a group's level from the fixture overview: a sentence per practice. */
export const fixtureGroupOverview = (groupSlug: string) =>
	composeGroupOverview(OVERVIEW_FIXTURE, groupSlug);

/** The label beside a practice's name in its group's table, as the drawer draws it from a pattern. */
export function patternLabels(patterns: Record<string, PracticePattern | undefined>) {
	return function patternLabel(practiceSlug: string) {
		const pattern = patterns[practiceSlug];
		return pattern === undefined ? undefined : <PracticePatternLine pattern={pattern} />;
	};
}

/** The group's level, as the practice profile route draws it in the drawer. */
export const groupLevelExample = (level: GroupLevel) => <PracticeGroupDetailLevel {...level} />;

/** The profile side of the switch between the two practice pages. */
export function ProfileGroupLevelExample({ nested }: { nested: boolean }) {
	return (
		<PracticeGroupDetailLevel
			state={{ status: "ready" }}
			nested={nested}
			path={{ behind: [{ label: "Practices", depth: 0 }], onClose: noop }}
			group={packagingGroup}
			standing={packagingStanding}
			practices={detailPractices}
			{...fixtureGroupOverview(packagingGroup.slug)}
			onOpenPractice={noop}
		/>
	);
}

/** The caller orders the rows under the sort it holds. */
export function SortedPracticeGroupsTable(props: AllPracticeGroupsTableProps) {
	return (
		<AllPracticeGroupsTable
			{...props}
			groups={sortPracticeGroups(props.groups, props.standings, props.sort)}
		/>
	);
}

/**
 * The "All practice groups" table as the practice profile route draws it into its level: every
 * fixture group, ordered under the sort.
 */
export function PracticeGroupsTableExample(props: Partial<AllPracticeGroupsTableProps>) {
	return (
		<SortedPracticeGroupsTable
			groups={groups}
			standings={groupStandings}
			practicesByGroup={practicesByGroup}
			sentences={groupSentencesOf(OVERVIEW_FIXTURE)}
			sort={DEFAULT_PRACTICE_GROUP_SORT}
			onSortChange={noop}
			onOpenGroup={noop}
			onOpenPractice={noop}
			state={{ status: "ready" }}
			{...props}
		/>
	);
}
