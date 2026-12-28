import type { AccountRef } from "@/api/types.gen";
import { definitionFor, UNKNOWN_STATUS_DEF } from "@/components/patterns/status/status-def";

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
