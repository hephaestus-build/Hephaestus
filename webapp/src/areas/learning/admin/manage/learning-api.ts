import type { AccountRef } from "@/api/types.gen";

/**
 * The shapes that the Learning API answers with, until the generated client has them. Then this file
 * goes, and its readers take the types from `@/api/types.gen`.
 */

/** `COMPETENCY` or `PRACTICE`. A later server can send a kind that this build does not name: show it by its name. */
export type LearningKind = string;

/** `DRAFT`: never published. */
export type LearningState = "DRAFT" | "ACTIVE" | "ARCHIVED";

export interface LearningRef {
	key: string;
	kind: LearningKind;
	name: string;
	state: LearningState;
}

export interface DraftInfo {
	revision: number;
	updatedAt: Date;
	updatedBy: AccountRef | null;
}

/** What names an entry. While this list has a value, the server refuses to delete the entry. */
export type LearningEntryUse = "CRITERION" | "CHECK" | "FINDING";

export interface ManagedEntry extends LearningRef {
	/** Of a competency in the workspace. `null` for material: its place is in each competency. */
	position: number | null;
	/** `CHANGED_HERE`: it came from the catalog, and the workspace has another text now. */
	origin: "OWN" | "CATALOG" | "CHANGED_HERE";
	/** The catalog has a newer text. */
	releaseOffered: boolean;
	draft: DraftInfo | null;
	/** Only a competency has a mark. */
	icon: string | null;
	color: string | null;
	/** Of a competency: in order, every state. */
	material: LearningRef[];
	/** Of material: every state. */
	competencies: LearningRef[];
	namedBy: LearningEntryUse[];
}

/** The page names a picture by its file name: `![description](fix-order.svg)`. */
export interface LearningPicture {
	fileName: string;
	svg: string;
}

/** The text of an entry: what a draft holds, and what a version published. */
export interface DraftContent {
	name: string;
	summary: string;
	page: string | null;
	pictures: LearningPicture[];
}

export interface EntryVersion extends DraftContent {
	number: number;
	publishedAt: Date;
	createdBy: AccountRef | null;
	/** Members see this version. */
	current: boolean;
	fromCatalog: boolean;
	sourceCommit: string | null;
}

/**
 * Why the server refused to save or publish a draft. `CHANGED`: another admin saved the draft since
 * this one was read. `GONE`: the draft was published or discarded.
 */
export interface DraftConflict {
	reason: "CHANGED" | "GONE";
	updatedBy: AccountRef | null;
	updatedAt: Date | null;
}
