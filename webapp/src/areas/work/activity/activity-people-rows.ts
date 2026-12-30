import type { ActivityCounts, UserInfo } from "@/api/types.gen";
import { refText } from "@/integrations/items/ladder";
import { requestNoun } from "./activity-kind-defs";

/** The figures a people row shows. */
export type PersonCounts = Pick<
	ActivityCounts,
	| "contributions"
	| "pullRequestsOpened"
	| "pullRequestsMerged"
	| "pullRequestsReviewed"
	| "peopleHelped"
	| "issuesOpened"
	| "activeWeeks"
>;

/** The identity activity presents, without account or workspace fields. */
export type ActivityPersonIdentity = Pick<UserInfo, "reference" | "login">;

export function activityPersonName(person?: ActivityPersonIdentity) {
	return person ? refText(person.reference, "named") : "Person";
}

/** What the Contributions total counts. */
export function contributionsNote(change = requestNoun()): string {
	return `Contributions total ${change.many} opened, distinct ${change.many} reviewed, and issues opened in the selected period. Merges and comments are excluded from this total.`;
}
