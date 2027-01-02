import { z } from "zod";

import { hasText } from "@/lib/text";

import type { PracticeReviewLevel } from "./review-levels";

import type { RecordRef, RecordKind } from "@/domain/reviews/review-runs";

const uuid = z.guid();
const itemId = z.string().regex(/^[1-9]\d{0,18}$/u);

function isRecordId(kind: RecordKind, id: string): boolean {
	switch (kind) {
		case "item": {
			return itemId.safeParse(id).success;
		}
		case "practice": {
			return hasText(id);
		}
		case "review":
		case "check":
		case "problem":
		case "feedback": {
			return uuid.safeParse(id).success;
		}
	}
}

const RECORD_KINDS: readonly RecordKind[] = [
	"review",
	"check",
	"problem",
	"feedback",
	"item",
	"practice",
];

function isRecordKind(kind: string): kind is RecordKind {
	return RECORD_KINDS.some((known) => known === kind);
}

/** The sheet of one record. */
export function recordLevel(record: RecordRef): PracticeReviewLevel {
	return { kind: record.kind, id: record.id };
}

/** The record a level shows, or a trace stands on. Undefined for an id hand-edited into nonsense. */
export function levelRecord(level: PracticeReviewLevel): RecordRef | undefined {
	if (level.kind !== "trace") {
		return isRecordId(level.kind, level.id) ? { kind: level.kind, id: level.id } : undefined;
	}
	const separator = level.id.indexOf(":");
	const kind = level.id.slice(0, separator);
	const id = level.id.slice(separator + 1);
	return separator > 0 && isRecordKind(kind) && isRecordId(kind, id) ? { kind, id } : undefined;
}
