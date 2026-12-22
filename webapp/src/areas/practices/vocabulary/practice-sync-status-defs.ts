import {
	Archive,
	ArchiveX,
	FlaskConicalOff,
	FolderCheck,
	FolderInput,
	FolderPen,
	FolderPlus,
	FolderX,
	Hourglass,
	PencilLine,
} from "lucide-react";

import type { PracticeSyncStatus } from "@/api/types.gen";
import { definitionFor, type StatusDef, UNKNOWN_STATUS_DEF } from "@/components/common/status-def";

/** One status of a sync report, with the words its summary line counts it by. */
export interface PracticeSyncStatusDef extends StatusDef {
	/** The status after a count, as the summary says it: "2 created". */
	tally: string;
}

/**
 * What a sync of the practice repository did with one folder, or with a practice whose folder is gone
 * (ADR 0118). `docs/user/practice-files.mdx` § Sync from the default branch says the same in its
 * status table.
 */
export const PRACTICE_SYNC_STATUS_DEFS = {
	CREATED: {
		label: "Created",
		tally: "created",
		icon: FolderPlus,
		badgeVariant: "secondary",
		description:
			"The folder became a new practice. It starts with feedback mode Off, so nobody sees its feedback until you choose a mode.",
	},
	TAKEN_OVER: {
		label: "Taken over",
		tally: "taken over",
		icon: FolderInput,
		badgeVariant: "secondary",
		description:
			"A draft practice had the folder’s name. The sync put it in use with the folder’s definition and feedback mode Off.",
	},
	UPDATED: {
		label: "Updated",
		tally: "updated",
		icon: FolderPen,
		badgeVariant: "secondary",
		description:
			"The folder changed the practice’s definition or group. The practice keeps its feedback mode.",
	},
	UNCHANGED: {
		label: "Unchanged",
		tally: "unchanged",
		icon: FolderCheck,
		badgeVariant: "outline",
		description: "The folder holds what the practice already has.",
	},
	EDITED_IN_HEPHAESTUS: {
		label: "Edited in Hephaestus",
		tally: "edited in Hephaestus",
		icon: PencilLine,
		badgeVariant: "outline",
		description:
			"The practice is edited in Hephaestus, so its folder changed nothing. To use the folder, choose Move to repository in the practice.",
	},
	INVALID: {
		label: "Invalid",
		tally: "invalid",
		icon: FolderX,
		badgeVariant: "destructive",
		description:
			"The folder is not valid, so it changed nothing. Fix each problem, then sync again.",
	},
	RETIRED: {
		label: "Retired",
		tally: "retired",
		icon: Archive,
		badgeVariant: "secondary",
		description:
			"The folder is gone, so nobody reviews the practice. Its history and observations stay. If the folder comes back, the next sync uses it again.",
	},
	RETIRE_REFUSED: {
		label: "Not retired",
		tally: "not retired",
		icon: ArchiveX,
		badgeVariant: "destructive",
		description:
			"The folder is gone, but the current version no longer passes the checks of a save, so the practice stays as it is. Restore the folder, or choose Edit in Hephaestus in the practice.",
	},
	CHANGED_DURING_SYNC: {
		label: "Changed during sync",
		tally: "changed during sync",
		icon: Hourglass,
		badgeVariant: "warning",
		description:
			"The practice changed after the sync began to read the folders, so the sync left it as it is. The next sync decides from a fresh read.",
	},
} satisfies Record<string, PracticeSyncStatusDef>;

/** A status from a newer server: counted and listed, with no meaning claimed for it. */
export const UNKNOWN_PRACTICE_SYNC_STATUS_DEF: PracticeSyncStatusDef = {
	...UNKNOWN_STATUS_DEF,
	tally: "with another status",
};

export function practiceSyncStatusDef(status: PracticeSyncStatus): PracticeSyncStatusDef {
	return definitionFor(PRACTICE_SYNC_STATUS_DEFS, status, UNKNOWN_PRACTICE_SYNC_STATUS_DEF);
}

/**
 * A created, taken-over or updated practice whose new version no trial ran to the end: it is in use
 * as it is. Shown only then, because every other entry has nothing to say here.
 */
export const PRACTICE_SYNC_UNTRIED_DEF: PracticeSyncStatusDef = {
	label: "In use without a trial",
	tally: "in use without a trial",
	icon: FlaskConicalOff,
	badgeVariant: "warning",
	description: "No trial of the practice ran this version to the end.",
};
