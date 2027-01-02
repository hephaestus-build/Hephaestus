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
		summary:
			"Edit, test, archive or delete entries of Learning. Some changes take effect immediately.",
		details: [
			"Create, edit or delete drafts of outcomes, activities and resources, which include practices.",
			"Archive a published entry or bring it back. Change the links between entries and the order of outcomes. People see this immediately.",
			"Choose whose work and which repositories to review. Turn shared or private conversations on or off.",
			"Test practices on real work, compare results and save or delete test cases. Tests can incur model costs.",
		],
	},
	"practices:publish": {
		label: "Publish and use practice versions",
		summary:
			"Publish drafts without testing, take entries from the catalog, and choose the version in use.",
		details: [],
	},
};

/** A write grant includes read access even when the client asked only for write access. */
export function effectiveMcpScopes(scopes: string[]) {
	return scopes.includes("practices:write") && !scopes.includes("practices:read")
		? ["practices:read", ...scopes]
		: scopes;
}
