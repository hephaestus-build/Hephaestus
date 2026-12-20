import {
	AllPracticeGroupsTable,
	type AllPracticeGroupsTableProps,
} from "@/areas/reviews/practice-profile/AllPracticeGroupsTable";
import { composeGroupOverview } from "@/areas/reviews/practice-profile/compose-overview";
import { PracticeGroupDetailLevel } from "@/areas/reviews/practice-profile/PracticeGroupDetailLevel";
import { sortPracticeGroups } from "@/areas/reviews/vocabulary/practice-group-list-order";

import { detailPractices } from "./practice-detail-story-mock-data";
import {
	OVERVIEW_FIXTURE,
	packagingGroup,
	packagingStanding,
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
