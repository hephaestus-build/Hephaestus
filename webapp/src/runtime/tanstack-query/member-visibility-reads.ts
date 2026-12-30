/**
 * The reads that list or count a member, which the server filters by the hide: the activity people,
 * the person and their work, the team rosters and the public activity page.
 */
export const MEMBER_VISIBILITY_READS: ReadonlySet<string> = new Set([
	"getAllTeams",
	"getPerson",
	"listPeople",
	"getActivityPeople",
	"getActivityPerson",
	"getActivityPersonWork",
	"getActivityPersonWorkList",
	"getActivityWork",
	"getSourceActivity",
	"getSourceActivitySummary",
	"getOwnActivityBySource",
	"getActivityBySource",
	"getActivityWorkList",
	"getPublicActivity",
]);
