import { lazyComponent } from "@/lib/lazy-component";

import type { ActivityWorkLogProps, WorkLogCopyProps } from "./ActivityWorkLog";
import type { NeedsYouProps, OpenWorkSectionsProps } from "./OpenWorkSections";
import type { MemberActivitySectionsProps } from "./PersonActivitySections";
import type { WorkspacePeopleListProps } from "./WorkspacePeopleTable";

/** The lists of Work. The overview shows none of them, so each loads its code when it first opens. */
export const activityLists = {
	workLog: lazyComponent<ActivityWorkLogProps>(async () => {
		const module = await import("./ActivityWorkLog");
		return module.ActivityWorkLog;
	}),
	copy: lazyComponent<WorkLogCopyProps>(async () => {
		const module = await import("./ActivityWorkLog");
		return module.WorkLogCopy;
	}),
	people: lazyComponent<WorkspacePeopleListProps>(async () => {
		const module = await import("./WorkspacePeopleTable");
		return module.WorkspacePeopleList;
	}),
	needsYou: lazyComponent<NeedsYouProps>(async () => {
		const module = await import("./OpenWorkSections");
		return module.NeedsYou;
	}),
	openWork: lazyComponent<OpenWorkSectionsProps>(async () => {
		const module = await import("./OpenWorkSections");
		return module.OpenWorkSections;
	}),
	person: lazyComponent<MemberActivitySectionsProps>(async () => {
		const module = await import("./PersonActivitySections");
		return module.MemberActivitySections;
	}),
};

/** Loads every list ahead of its first use, for a test or a story that reads a list at once. */
export async function loadActivityLists() {
	await Promise.all(Object.values(activityLists).map(async (list) => list.preload()));
}
