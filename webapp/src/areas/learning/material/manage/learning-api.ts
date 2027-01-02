import type {
	AccountRef,
	CatalogItem as CatalogItemAnswer,
	CatalogRef as CatalogRefAnswer,
	LearningContent,
	LearningRef as LearningRefAnswer,
	LearningRelease,
	LearningVersion,
	LearningVersionText,
	ManagedLearningEntry,
	OfferedLearning as OfferedLearningAnswer,
	ShownPicture as ShownPictureAnswer,
	ShownText as ShownTextAnswer,
} from "@/api/types.gen";

export type { LearningKind, LearningPicture, LearningState } from "@/api/types.gen";
/** The text of an entry: what a draft holds, and what a version published. */
export type DraftContent = LearningContent;
/** A published text in the list of versions, without its page and its pictures. */
export type EntryVersion = LearningVersion;
/** The whole text of one version. */
export type EntryVersionText = LearningVersionText;

/**
 * An answer with every field that the server always sends. The API description leaves the fields of
 * `LearningRef`, `CatalogRef`, `LearningRelease` and `ShownPicture` optional, and the server omits
 * none of them. This type and `always` go when the description says so.
 */
type Always<T> = T extends AccountRef | Date | null | undefined
	? T
	: T extends (infer Item)[]
		? Always<Item>[]
		: T extends object
			? { [Key in keyof T]-?: Always<T[Key]> }
			: T;

export function always<T>(answer: T) {
	// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The comment of `Always` says what the API description lacks.
	return answer as Always<T>;
}

export type LearningRef = Always<LearningRefAnswer>;

/** What names an entry. While this list has a value, the server refuses to delete the entry. */
export type LearningEntryUse = "CRITERION" | "CHECK" | "FINDING";

export type ManagedEntry = Always<ManagedLearningEntry> & {
	/** The API does not send it yet, so `useManagedEntries` answers an empty list. */
	namedBy: LearningEntryUse[];
};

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
export type ShownPicture = Always<ShownPictureAnswer>;
/** A text to read and to compare: of the catalog, or the one that members see. */
export type ShownText = Always<ShownTextAnswer>;
/**
 * A new text of the catalog for an entry that the workspace took. The admin takes it as a whole or
 * keeps the text of the workspace. Only an entry that is not archived has one.
 */
export type Release = Always<LearningRelease>;
/** An entry that the catalog offers to the workspace. */
export type CatalogRef = Always<CatalogRefAnswer>;
export type CatalogItem = Always<CatalogItemAnswer>;
/** The whole text of one entry of the catalog, before or after the workspace takes it. */
export type OfferedLearning = Always<OfferedLearningAnswer>;

/**
 * A question of a Workflow that names an entry. `BASED_ON`: the question rests on the text of the
 * entry. `RELEVANT_TO`: the entry helps to understand the question. A question with both comes twice.
 * The API has no read of them yet.
 */
export interface EntryCriterion {
	criterionId: number;
	/** The sentence that the criterion asks. */
	question: string;
	workflow: { key: string; name: string };
	basis: "BASED_ON" | "RELEVANT_TO";
}
