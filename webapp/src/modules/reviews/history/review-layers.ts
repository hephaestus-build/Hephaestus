import { z } from "zod";

import type { PracticeReviewLevel } from "./review-levels";

import type { RecordRef, RecordKind } from "@/modules/reviews/history/review-runs";

const uuid = z.guid();
const itemId = z.string().regex(/^[1-9]\d{0,18}$/u);

function isRecordId(kind: RecordKind, id: string): boolean {
	switch (kind) {
		case "item": {
			return itemId.safeParse(id).success;
		}
		case "review":
		case "feedback": {
			return uuid.safeParse(id).success;
		}
	}
}

/** The sheet of one record. */
export function recordLevel(record: RecordRef): PracticeReviewLevel {
	return { kind: record.kind, id: record.id };
}

/** The record a level shows. Undefined for an id hand-edited into nonsense. */
export function levelRecord({ kind, id }: PracticeReviewLevel): RecordRef | undefined {
	return isRecordId(kind, id) ? { kind, id } : undefined;
}
