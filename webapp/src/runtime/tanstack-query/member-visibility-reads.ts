/**
 * The reads that list or count a member, which the server filters by the hide: the activity people,
 * the person and their work, and the members of an organization, team or group.
 */
export const MEMBER_VISIBILITY_READS: ReadonlySet<string> = new Set([
	"listGitHubOrganizationMembers",
	"listGitHubTeamMembers",
	"listGitLabGroupMembers",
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
]);
