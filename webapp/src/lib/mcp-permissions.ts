/** Use the same names when an admin grants access and when an admin checks a connection. */
export const MCP_PERMISSIONS: Record<string, { label: string; summary: string; details: string }> =
	{
		"practices:read": {
			label: "Read practices and reviews",
			summary: "View practices, member details and review results, including code excerpts.",
			details:
				"View practices, review settings, member names, roles and provider usernames. Check review status, queue, timing and costs. See the work reviewed, who requested each review, results and step output. Model requests and responses can include code. This permission also covers feedback shared with people and answers visible to workspace admins.",
		},
		"practices:write": {
			label: "Change practices",
			summary: "Edit and test practices, change review scope and control feedback.",
			details:
				"Includes Read practices and reviews. Create and edit drafts. Changes to review triggers, line notes and guidance other than “Why it matters” take effect immediately for practices in use. Stop, resume or delete practices. Choose which repositories and people to review, set feedback modes and pause feedback. Test practices on work, read trial results, save test cases and compare versions. Tests can incur model costs.",
		},
		"practices:publish": {
			label: "Publish and use practice versions",
			summary: "Publish drafts without testing and choose versions for future reviews.",
			details:
				"Publish a draft with or without a test. Choose which version new reviews use. Add practices and groups from the catalog, accept or decline updates and reset practices to catalog versions.",
		},
	};
