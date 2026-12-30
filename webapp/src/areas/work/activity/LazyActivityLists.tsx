import { LazyPart } from "@/components/patterns/status/LazyPart";

import { activityLists } from "./activity-lists";
import type { ActivityWorkLogProps, WorkLogCopyProps } from "./ActivityWorkLog";
import { MemberSectionsLoading } from "./MemberSectionsLoading";
import { NeedsYouLoading, OpenWorkLoading } from "./OpenWorkLoading";
import type { NeedsYouProps, OpenWorkSectionsProps } from "./OpenWorkSections";
import { PeopleListLoading } from "./PeopleListLoading";
import type { MemberActivitySectionsProps } from "./PersonActivitySections";
import { WorkLogLoading } from "./WorkLogLoading";
import type { WorkspacePeopleListProps } from "./WorkspacePeopleTable";

// The lists of Work, each with the shape that stands in its place while its code loads. That shape
// is also the one of its read, so the reader sees one wait.

export function LazyWorkLog(props: ActivityWorkLogProps) {
	return (
		<LazyPart
			part={activityLists.workLog}
			partProps={props}
			what="activity"
			fallback={<WorkLogLoading />}
		/>
	);
}

/** The control stands beside the log. Without its code the log says so, and the control is absent. */
export function LazyWorkLogCopy(props: WorkLogCopyProps) {
	return <LazyPart part={activityLists.copy} partProps={props} />;
}

export function LazyPeopleList(props: WorkspacePeopleListProps) {
	return (
		<LazyPart
			part={activityLists.people}
			partProps={props}
			what="people"
			fallback={<PeopleListLoading />}
		/>
	);
}

export function LazyNeedsYou(props: NeedsYouProps) {
	return (
		<LazyPart
			part={activityLists.needsYou}
			partProps={props}
			what="work that needs your attention"
			fallback={<NeedsYouLoading />}
		/>
	);
}

export function LazyOpenWork(props: OpenWorkSectionsProps) {
	return (
		<LazyPart
			part={activityLists.openWork}
			partProps={props}
			what="open work"
			fallback={<OpenWorkLoading />}
		/>
	);
}

/** The person's header stays over it while this loads. */
export function LazyMemberSections(props: MemberActivitySectionsProps) {
	return (
		<LazyPart
			part={activityLists.person}
			partProps={props}
			what="this person’s activity"
			fallback={<MemberSectionsLoading level={props.level} period={props.period} />}
		/>
	);
}
