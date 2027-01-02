/** The roles that this app knows. The server can name another one, which `isWorkspaceRole` refuses. */
export type WorkspaceRole = "OWNER" | "ADMIN" | "MEMBER";

const WORKSPACE_ROLE_LABELS: Record<WorkspaceRole, string> = {
	OWNER: "Owner",
	ADMIN: "Admin",
	MEMBER: "Member",
};

const WORKSPACE_ROLE_RANK: Record<WorkspaceRole, number> = {
	MEMBER: 0,
	ADMIN: 1,
	OWNER: 2,
};

export const isWorkspaceRole = (value: string): value is WorkspaceRole =>
	Object.hasOwn(WORKSPACE_ROLE_RANK, value);

export const workspaceRoleLabel = (role: string) =>
	isWorkspaceRole(role) ? WORKSPACE_ROLE_LABELS[role] : "Other role";

/** Gates fail closed: no role and a role only the server knows about both rank as unranked. */
export function hasMinimumWorkspaceRole(
	role: string | null | undefined,
	minRole: WorkspaceRole,
): boolean {
	if (role == null || !isWorkspaceRole(role)) {
		return false;
	}
	return WORKSPACE_ROLE_RANK[role] >= WORKSPACE_ROLE_RANK[minRole];
}
