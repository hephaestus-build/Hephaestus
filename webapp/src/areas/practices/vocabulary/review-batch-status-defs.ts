import {
	CircleCheckIcon,
	CircleDashedIcon,
	CircleDollarSignIcon,
	CircleSlashIcon,
	LoaderIcon,
	PauseCircleIcon,
} from "lucide-react";

import type { ReviewBatch, ReviewBatchSkipReason } from "@/api/types.gen";

import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";

import {
	ITEM_EVENT_REASON_SENTENCES,
	UNKNOWN_REVIEW_REQUEST_REASON_SENTENCE,
} from "@/components/practice-vocabulary/item-event-defs";

export const REVIEW_BATCH_STATUS_DEFS = {
	AWAITING_CONFIRMATION: {
		label: "Awaiting confirmation",
		icon: CircleDashedIcon,
		badgeVariant: "outline",
		description: "An administrator must confirm this batch before reviews can start.",
	},
	RUNNING: {
		label: "Running",
		icon: LoaderIcon,
		badgeVariant: "secondary",
		description: "The batch is requesting reviews for its remaining work.",
	},
	PAUSED: {
		label: "Paused",
		icon: PauseCircleIcon,
		badgeVariant: "outline",
		description: "The batch has paused and retains its remaining work.",
	},
	COMPLETED: {
		label: "Finished",
		icon: CircleCheckIcon,
		badgeVariant: "secondary",
		description: "The batch has finished requesting reviews for its selected work.",
	},
	CANCELLED: {
		label: "Stopped",
		icon: CircleSlashIcon,
		badgeVariant: "outline",
		description: "An administrator stopped this batch.",
	},
	BUDGET_EXHAUSTED: {
		label: "Run limit reached",
		icon: CircleDollarSignIcon,
		badgeVariant: "outline",
		description:
			"This scheduled run ended at its spending limit. Later scheduled checks can start new runs.",
	},
} satisfies StatusDefs<ReviewBatch["status"]>;

const REVIEW_BATCH_SKIP_REASON_SENTENCES = {
	BOT_AUTHOR: ITEM_EVENT_REASON_SENTENCES.BOT_AUTHOR,
	BOT_REVIEWER: ITEM_EVENT_REASON_SENTENCES.BOT_REVIEWER,
	GATE_WITHHELD: ITEM_EVENT_REASON_SENTENCES.GATE_WITHHELD,
	ITEM_INELIGIBLE: "This work did not meet the requirements for a review.",
	ITEM_NOT_VISIBLE: ITEM_EVENT_REASON_SENTENCES.ITEM_NOT_VISIBLE,
	// Also counts work that a person's private AI choice keeps from review, so it does not say which.
	NO_ACTIVE_PRACTICE:
		"No practice could review this work. Hephaestus does not always show the reason here.",
	OUT_OF_REVIEW_SCOPE: ITEM_EVENT_REASON_SENTENCES.OUT_OF_REVIEW_SCOPE,
	PRACTICES_DISABLED: ITEM_EVENT_REASON_SENTENCES.PRACTICES_DISABLED,
	REF_UNSUPPORTED: "A repository review reads only the default branch.",
	REQUEST_CONFLICT: "A conflict stopped the review request.",
	SOURCE_UNAVAILABLE: "Hephaestus could not access the source.",
} satisfies Record<ReviewBatchSkipReason, string>;

export function reviewBatchSkipSummary(batch: ReviewBatch): string {
	let unrecorded = batch.skippedCount;
	const parts = [`${batch.skippedCount} skipped.`];
	for (const { reason, count } of batch.skipReasonCounts) {
		const sentence = definitionFor(
			REVIEW_BATCH_SKIP_REASON_SENTENCES,
			reason,
			UNKNOWN_REVIEW_REQUEST_REASON_SENTENCE,
		);
		parts.push(`${count} — ${sentence}`);
		unrecorded -= count;
	}
	if (unrecorded > 0) {
		parts.push(`${unrecorded} with no recorded reason.`);
	}
	return parts.join(" ");
}
