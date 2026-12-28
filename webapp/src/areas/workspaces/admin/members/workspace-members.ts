import type { WorkspaceMembership } from "@/api/types.gen";
import { memberAiChoiceTitle } from "@/components/practice-vocabulary/data-handling-defs";
import { accountName } from "@/lib/account-name";
import { hasText } from "@/lib/text";
import { hasMinimumWorkspaceRole, type WorkspaceRole } from "@/lib/workspace-roles";

export const memberFilters = [
	"NOT_SIGNED_IN",
	"OUTSIDE_REVIEW_SCOPE",
	"NO_AI",
	"IN_HOUSE_ONLY",
	"CLOUD",
	"UNANSWERED",
] as const;
export type MemberFilter = (typeof memberFilters)[number];

export function memberFilterLabel(value: MemberFilter) {
	switch (value) {
		case "NOT_SIGNED_IN": {
			return "Not signed in yet";
		}
		case "OUTSIDE_REVIEW_SCOPE": {
			return "Outside review scope";
		}
		case "UNANSWERED": {
			return "No AI choice yet";
		}
		case "NO_AI":
		case "CLOUD":
		case "IN_HOUSE_ONLY": {
			return memberAiChoiceTitle(value);
		}
	}
}

export interface WorkspaceMemberRow {
	membership: WorkspaceMembership;
	name: string;
	logins: string[];
}

export function workspaceMemberRows(
	memberships: readonly WorkspaceMembership[],
): WorkspaceMemberRow[] {
	return memberships.map((membership) => ({
		membership,
		name: accountName(membership.account),
		logins: membership.account.identities.map((identity) => identity.login).filter(hasText),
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
