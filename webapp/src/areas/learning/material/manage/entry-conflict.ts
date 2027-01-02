import { z } from "zod";

import type { AccountRef } from "@/api/types.gen";
import { isRecord } from "@/lib/is-record";
import { isProblemType } from "@/lib/problem-detail";

import type { EntryConflict } from "./LearningEntryManagePage";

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
