import type { AdminAccountView } from "@/api/types.gen";
import { firstNonBlank } from "@/lib/text";

export type AppRole = AdminAccountView["appRole"];

/**
 * An account's role in words, keyed on the wire enum so a value the server adds fails
 * the build here rather than reaching an admin as a constant name. `APP_ADMIN` is the role the
 * product calls Instance admin everywhere, from the sidebar to the admin docs.
 */
export const APP_ROLE_LABELS: Record<AppRole, string> = {
	USER: "User",
	APP_ADMIN: "Instance admin",
};

/** A restored account can lack a name and email until its first sign-in. */
export function accountName(user: AdminAccountView | null) {
	return (
		firstNonBlank(user?.displayName, user?.primaryEmail) ??
		(user?.id == null ? "this account" : `account ${user.id}`)
	);
}

export type AdminScope = "organization" | "instance";

export function hasAdminRole(user: AdminAccountView, scope: AdminScope) {
	return scope === "organization" ? user.organizationAdmin : user.appRole === "APP_ADMIN";
}

export function roleAction(scope: AdminScope, granting: boolean) {
	return `${granting ? "Grant" : "Revoke"} ${scope} admin`;
}
