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
	/**
	 * The version in use, or `null` for an entry that was never published. The server takes it with
	 * the first save of a draft, with the use of a version and with the delete, and it refuses if
	 * another version is in use by then.
	 */
	currentVersion: number | null;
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

/** A published text in the list of versions, without its page and its pictures. */
export interface EntryVersion {
	name: string;
	summary: string;
	number: number;
	publishedAt: Date;
	createdBy: AccountRef | null;
	/** Members see this version. */
	current: boolean;
	fromCatalog: boolean;
	sourceCommit: string | null;
}

/** The whole text of one version. */
export interface EntryVersionText extends DraftContent {
	number: number;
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

/** A picture as the server shows it. The same digest means the same drawing. */
export interface ShownPicture extends LearningPicture {
	digest: string;
}

/** A text to read and to compare: of the catalog, or the one that members see. */
export interface ShownText {
	name: string;
	summary: string;
	page: string | null;
	pictures: ShownPicture[];
}

/**
 * A new text of the catalog for an entry that the workspace took. The admin takes it as a whole or
 * keeps the text of the workspace. Only an entry that is not archived has one.
 */
export interface Release {
	key: string;
	kind: LearningKind;
	/** The text that members see now. */
	current: ShownText;
	/** The text of the catalog that `current` started from. */
	base: ShownText;
	offered: ShownText;
	/** `current` is no longer `base`. */
	changedHere: boolean;
	/** Both decisions send these two back. The server refuses if one of them changed since. */
	currentVersion: number;
	offeredTag: string;
	/** Taking the new text leaves the draft as it is. */
	hasDraft: boolean;
}

/** An entry that the catalog offers to the workspace. */
export interface CatalogRef {
	key: string;
	kind: LearningKind;
	name: string;
	/** The workspace has it, in any state. */
	taken: boolean;
	/** The workspace has an entry of its own with this key. The server refuses to take this one. */
	keyInUse: boolean;
}

export interface CatalogItem extends CatalogRef {
	summary: string;
	/** Only a competency has a mark. */
	icon: string | null;
	color: string | null;
	/** Of a competency: in order. */
	material: CatalogRef[];
}

/** The whole text of one entry of the catalog, before or after the workspace takes it. */
export interface OfferedLearning extends Omit<CatalogRef, "name"> {
	/** Only a competency has a mark. */
	icon: string | null;
	color: string | null;
	text: ShownText;
	/**
	 * Stands for this text and the texts of its material. The take sends it back, and the server
	 * refuses if the catalog changed one of them since.
	 */
	offeredTag: string;
	/** Of a competency: in order. */
	material: CatalogRef[];
}

/**
 * A question of a Workflow that names an entry. `BASED_ON`: the question rests on the text of the
 * entry. `RELEVANT_TO`: the entry helps to understand the question. A question with both comes twice.
 */
export interface EntryCriterion {
	criterionId: number;
	/** The sentence that the criterion asks. */
	question: string;
	workflow: { key: string; name: string };
	basis: "BASED_ON" | "RELEVANT_TO";
}
