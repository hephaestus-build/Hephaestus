/** Use the same names when an admin grants access and when an admin checks a connection. */
export const MCP_PERMISSIONS: Record<
	string,
	{ label: string; summary: string; details: string[] }
> = {
	"practices:read": {
		label: "Read practices and reviews",
		summary: "View member details, review results and code excerpts.",
		details: [
			"See practices, review settings, member names, roles and usernames.",
			"See the work and who requested the review. Read shared feedback and answers visible to workspace admins.",
			"Check review status, queue, timing and costs. Read model requests and responses from review steps.",
		],
	},
	"practices:write": {
		label: "Change practices",
		summary: "Edit, test or delete practices. Some edits take effect immediately.",
		details: [
			"Create, edit or delete drafts. Move, stop or resume practices.",
			"Change review triggers, comment positions and most guidance immediately.",
			"Some changes make the whole edit a proposal. Examples include changes to the criteria, the reviewer or “Why it matters”.",
			"Choose whose work and which repositories to review. Set feedback modes and pause or resume feedback.",
			"Test practices on real work, compare results and save or delete test cases. Tests can incur model costs.",
		],
	},
	"practices:publish": {
		label: "Publish and use practice versions",
		summary: "Publish drafts without testing and choose the version for new reviews.",
		details: [
			"Add practices and groups from the catalog. Accept or decline updates and reset practices to catalog versions.",
		],
	},
};

/** A write grant includes read access even when the client asked only for write access. */
export function effectiveMcpScopes(scopes: string[]) {
	return scopes.includes("practices:write") && !scopes.includes("practices:read")
		? ["practices:read", ...scopes]
		: scopes;
}
