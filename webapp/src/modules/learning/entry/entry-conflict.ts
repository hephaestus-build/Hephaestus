import { z } from "zod";

import type { AccountRef } from "@/api/types.gen";
import { isRecord } from "@/lib/is-record";
import { isProblemType } from "@/lib/problem-detail";

/**
 * Why the server refused a save or a publication with 409. `CHANGED`: another admin saved the draft
 * since this one was read. `GONE`: the draft was published or discarded. `OTHER_VERSION`: the write was
 * to start a draft, and another version came into use since the page read the text.
 */
export type EntryConflict =
	| { reason: "CHANGED" | "GONE"; updatedBy: AccountRef | null; updatedAt: Date | null }
	| { reason: "OTHER_VERSION" };

/** The server leaves a field without a value out. An error body keeps its dates as text. */
const draftConflictSchema = z.object({
	reason: z.enum(["CHANGED", "GONE"]),
	updatedBy: z
		.custom<AccountRef>((value) => isRecord(value) && Array.isArray(value.identities))
		.nullish()
		.catch(null)
		.transform((account) => account ?? null),
	updatedAt: z.coerce
		.date()
		.nullish()
		.catch(null)
		.transform((date) => date ?? null),
});

/** What another admin did first, or `null` when the server refused the text for another reason. */
export function entryConflictOf(error: unknown): EntryConflict | null {
	if (!isProblemType(error, "changed-since-shown")) {
		return null;
	}
	const draft = draftConflictSchema.safeParse(error);
	return draft.success ? draft.data : { reason: "OTHER_VERSION" };
}
