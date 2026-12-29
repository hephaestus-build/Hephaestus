/** Use the same names when an admin grants access and when an admin checks a connection. */
export const MCP_PERMISSIONS: Record<string, { label: string; summary: string; details: string }> =
	{
		"practices:read": {
			label: "Read practices and reviews",
			summary: "View practices, member details and review results, including code excerpts.",
			details:
				"View practices, review settings, member names, roles and provider usernames. Check review status, queue, timing and costs. See the work reviewed, who requested each review, results and step output. Model requests and responses can include code. You also give permission to read feedback shared with people and answers visible to workspace admins.",
		},
		"practices:write": {
			label: "Change practices",
			summary: "Edit and test practices, change review scope and control feedback.",
			details:
				"Includes Read practices and reviews. Create, edit and delete drafts. Change review triggers, line notes and most guidance directly. If an edit changes the name, “Why it matters”, criteria, evidence, applicability, attribution, scans or who reviews the practice, the whole edit becomes a proposal. Stop, resume or delete practices. Move practices between groups. Choose which repositories and people to review, set feedback modes and pause or resume feedback. Test practices on work, read trial results, save or delete test cases and compare versions. Tests can incur model costs.",
		},
		"practices:publish": {
			label: "Publish and use practice versions",
			summary: "Publish drafts without testing and choose versions for future reviews.",
			details:
				"Publish a draft with or without a test. Choose which version new reviews use. Add practices and groups from the catalog, accept or decline updates and reset practices to catalog versions.",
		},
	};

/** A write grant includes read access even when the client asked only for write access. */
export function effectiveMcpScopes(scopes: string[]) {
	return scopes.includes("practices:write") && !scopes.includes("practices:read")
		? ["practices:read", ...scopes]
		: scopes;
}
