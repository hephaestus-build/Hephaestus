import { cn } from "cn";
import type { NativeState } from "@/domain/integrations/contract/define-integration";
import { glyph, type SymbolName } from "@/integrations/figma/foundations/glyphs";
import s from "@/integrations/figma/foundations/tokens.module.css";

function definition(label: string, name: SymbolName, color?: string) {
	return { label, icon: glyph(name), ink: cn(s.scheme, color ?? s.muted) } satisfies NativeState;
}

export const fileStates = {
	DRAFTS: definition("Drafts", "folder"),
	FOLDER: definition("Folder", "folder", s.blue),
	TRASH: definition("Trash", "trash", s.red),
	DELETED: definition("Permanently deleted", "trash"),
};

export const branchStates = {
	ACTIVE: definition("Active", "branch"),
	IN_REVIEW: definition("In review", "branch"),
	CHANGES_SUGGESTED: definition("Changes suggested", "comment", s.amber),
	APPROVED: definition("Approved", "check", s.green),
	CONFLICTS: definition("Conflicts", "alert", s.amber),
	MERGED: definition("Merged", "merge", s.green),
	ARCHIVED: definition("Archived", "archive"),
};

export const commentStates = {
	UNRESOLVED: definition("Unresolved", "comment", s.blue),
	RESOLVED: definition("Resolved", "resolved", s.green),
	DELETED: definition("Deleted", "trash"),
};

export const devStates = {
	NONE: definition("No status", "dash"),
	READY_FOR_DEV: definition("Ready for dev", "code", s.green),
	COMPLETED: definition("Completed", "check"),
};

// Changed belongs to either handoff status. A webhook's status field alone cannot establish it.
export type Handoff =
	| { status: "NONE" }
	| { status: "READY_FOR_DEV" | "COMPLETED"; changed?: boolean; note?: string };
export const changed = definition("Changed", "code", s.amber);

export const voteStates = {
	setup: definition("New vote", "stamp", s.purple),
	voting: definition("Voting", "stamp", s.purple),
	results: definition("Results", "check", s.purple),
};

function isDevStatus(code: string): code is Handoff["status"] {
	return Object.hasOwn(devStates, code);
}

export function nativeState(
	kind: string,
	code: string,
): (NativeState & { handoff?: Handoff }) | undefined {
	switch (kind) {
		case "design.file": {
			return Object.entries(fileStates).find(([key]) => key === code)?.[1];
		}
		case "design.frame":
		case "design.section":
		case "design.component": {
			return isDevStatus(code) ? { ...devStates[code], handoff: { status: code } } : undefined;
		}
		case "design.branch": {
			return Object.entries(branchStates).find(([key]) => key === code)?.[1];
		}
		case "design.comment": {
			return Object.entries(commentStates).find(([key]) => key === code)?.[1];
		}
		default: {
			return undefined;
		}
	}
}
