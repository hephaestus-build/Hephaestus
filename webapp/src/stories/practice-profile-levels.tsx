import {
	AllPracticeGroupsTable,
	type AllPracticeGroupsTableProps,
} from "@/areas/reviews/practice-profile/AllPracticeGroupsTable";
import {
	composeGroupOverview,
	composeOverview,
} from "@/areas/reviews/practice-profile/compose-overview";
import { PracticeGroupDetailLevel } from "@/areas/reviews/practice-profile/PracticeGroupDetailLevel";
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

/** The profile side of the switch between the two practice pages. */
export function ProfileGroupLevelExample({ nested }: { nested: boolean }) {
	return (
		<PracticeGroupDetailLevel
			pending={false}
			nested={nested}
			path={{ behind: [{ label: "Practice profile", depth: 0 }], onClose: noop }}
			group={packagingGroup}
			standing={packagingStanding}
			practices={detailPractices}
			{...composeGroupOverview(OVERVIEW_FIXTURE, packagingGroup.slug)}
			onOpenPractice={noop}
			loading={false}
			onRetry={noop}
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
			sentences={composeOverview(OVERVIEW_FIXTURE).groupSentences}
			sort={DEFAULT_PRACTICE_GROUP_SORT}
			onSortChange={noop}
			onOpenGroup={noop}
			onOpenPractice={noop}
			state={{ status: "ready" }}
			{...props}
		/>
	);
}
