import type { AccountRef, AdminAccountView } from "@/api/types.gen";
import { definitionFor, UNKNOWN_STATUS_DEF } from "@/components/common/status-def";

export type AppRole = AdminAccountView["appRole"];

/**
 * An account's role and status in words, keyed on the wire's enums so a value the server adds fails
 * the build here rather than reaching an admin as a constant name. `APP_ADMIN` is the role the
 * product calls Instance admin everywhere, from the sidebar to the admin docs.
 */
export const APP_ROLE_LABELS: Record<AppRole, string> = {
	USER: "User",
	APP_ADMIN: "Instance admin",
};

export const ACCOUNT_STATUS_LABELS = {
	UNCLAIMED: "Unclaimed",
	ACTIVE: "Active",
	BLOCKED: "Blocked",
	DELETING: "Being deleted",
	DELETED: "Deleted",
} satisfies Record<string, string>;

/** An account status in words, or "Unknown" for one that this build does not know. */
export const accountStatusLabel = (status: AccountRef["status"]) =>
	definitionFor(ACCOUNT_STATUS_LABELS, status, UNKNOWN_STATUS_DEF.label);
