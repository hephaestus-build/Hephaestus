import type {
	ActivityCounts,
	ActivityLastWork,
	ActivityRepository,
	ActivitySparklineWeek,
	PublicActivity,
	UserInfo,
} from "@/api/types.gen";
import { refText } from "@/integrations/items/ladder";
import { requestNoun } from "./activity-kind-defs";

/** The figures a people row shows, which the public page counts too. */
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

/** What the people table reads of a person, whichever page lists them. */
export interface PeopleRow {
	/** The key the response uses for first contributions. Public highlights use login. */
	person: ActivityPersonIdentity & { id: number | string };
	counts: PersonCounts;
	/** The latest work in the period; the public page does not have it. */
	lastWork?: ActivityLastWork;
	weeks: readonly ActivitySparklineWeek[];
}

/** The people of one period, in the shape both activity pages hand the table. */
export interface PeopleRows {
	people: readonly PeopleRow[];
	automation?: readonly Pick<PeopleRow, "person">[];
	repositories?: readonly Pick<ActivityRepository, "key" | "reference">[];
	from: Date;
	to: Date;
	/** The people whose first contribution is in the period, by `person.id`. */
	highlights: { firstContributors: readonly (number | string)[] };
	/**
	 * Whether the list may leave out contributors without counting them, as the public page does: an
	 * empty list then does not mean that nobody contributed.
	 */
	unnamedNotCounted?: boolean;
}

/** The public page's people: a public login stands for a person, as the public highlights use login. */
export function publicPeopleRows({
	people,
	from,
	to,
	highlights,
	repositories,
}: PublicActivity): PeopleRows {
	return {
		people: people.map(({ login, reference, counts, weeks }) => ({
			person: { id: login, login, reference },
			counts,
			weeks,
		})),
		from,
		to,
		repositories,
		highlights: { firstContributors: highlights.firstContributors },
		unnamedNotCounted: true,
	};
}

/** What the Contributions total counts, said under the table's heading on every page that shows it. */
export function contributionsNote(change = requestNoun()): string {
	return `Contributions total ${change.many} opened, distinct ${change.many} reviewed, and issues opened in the selected period. Merges and comments are excluded from this total.`;
}
