/**
 * The reads that list or count a member, which the server filters by the hide: the activity people,
 * the person and their work, the lists of work and their counts, the members of an organization,
 * team or group, and where a person belongs in a tool.
 */
export const MEMBER_VISIBILITY_READS: ReadonlySet<string> = new Set([
	"listGitHubOrganizationMembers",
	"listGitHubTeamMembers",
	"listGitHubMemberships",
	"listGitLabGroupMembers",
	"listGitLabMemberships",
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
	"getWorkCounts",
	"listWorkItems",
]);
