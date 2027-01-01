import type { WorkspaceMembership } from "@/api/types.gen";
import { accountName } from "@/domain/people/account-name";
import type { ProviderReference } from "@/domain/items/item-reference";
import { hasMinimumWorkspaceRole, type WorkspaceRole } from "@/domain/workspaces/workspace-roles";

/** What the actions on one member need: their account, role and whether they left. */
export interface MemberAccessRow {
	membership: Pick<WorkspaceMembership, "account" | "role" | "roleSource" | "leftAt">;
	name: string;
}

export interface WorkspaceMemberRow extends MemberAccessRow {
	membership: WorkspaceMembership;
	identities: ProviderReference[];
}

const MEMBER_KEY = "member.";

/** The key of a member in the list of people. */
export const memberKey = (accountId: string) => `${MEMBER_KEY}${accountId}`;

export const accountIdOfMemberKey = (personKey: string) => personKey.slice(MEMBER_KEY.length);

export function workspaceMemberRows(
	memberships: readonly WorkspaceMembership[],
): WorkspaceMemberRow[] {
	return memberships.map((membership) => ({
		membership,
		name: accountName(membership.account),
		identities: membership.account.identities.map(({ reference }) => reference),
	}));
}

/** A role a member is about to get, with what the reader needs to judge it. */
export interface WorkspaceRoleChange {
	accountId: string;
	name: string;
	from: WorkspaceRole;
	to: WorkspaceRole;
	/** The account is the reader's own. */
	own: boolean;
	/** The member left, so the role adds them back with it. */
	rejoins: boolean;
}

/**
 * An owner can delete the workspace and change any role, so making or unmaking one asks first, and
 * a reader who lowers their own role may not be able to raise it again. Every other change is one
 * step.
 */
export const roleChangeAsksFirst = (change: WorkspaceRoleChange) =>
	change.to === "OWNER" || change.from === "OWNER" || change.own;

const OWNER_ASSIGNS: readonly WorkspaceRole[] = ["OWNER", "ADMIN", "MEMBER"];
const ADMIN_ASSIGNS: readonly WorkspaceRole[] = ["ADMIN", "MEMBER"];

/** Only an owner gives or takes the owner role; the server refuses it to anyone else. */
export const assignableWorkspaceRoles = (readerRole: WorkspaceRole | undefined) =>
	hasMinimumWorkspaceRole(readerRole, "OWNER") ? OWNER_ASSIGNS : ADMIN_ASSIGNS;
