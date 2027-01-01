import {
	CirclePlayIcon,
	ClockIcon,
	EyeOffIcon,
	HourglassIcon,
	NotebookPenIcon,
} from "lucide-react";

import type { ItemEvent } from "@/api/types.gen";

import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";

import { BOT_REVIEW_REFUSAL_SENTENCE } from "@/domain/reviews/bot-review-refusal";
import { REVIEW_ORIGIN_DEFS } from "@/domain/reviews/review-origin-defs";

export type ItemEventState = ItemEvent["state"];
export type ItemEventReason = NonNullable<ItemEvent["reason"]>;
export type ItemEventFoundBy = ItemEvent["foundBy"];

// Withheld events record a decision and reason, never a practice verdict.
export const ITEM_EVENT_STATE_DEFS: StatusDefs<ItemEventState> = {
	RECORDED: {
		label: "Recorded",
		icon: NotebookPenIcon,
		badgeVariant: "outline",
		description: "The event was recorded. No practice reviews on it.",
	},
	WAITING: {
		label: "Waiting",
		icon: ClockIcon,
		badgeVariant: "secondary",
		description: "The event is waiting before a review starts.",
	},
	STARTED: {
		label: "Started a review",
		icon: CirclePlayIcon,
		badgeVariant: "success",
		description: "The event started a review.",
	},
	WITHHELD: {
		label: "Withheld",
		icon: EyeOffIcon,
		badgeVariant: "warning",
		description: "A check decided not to review on this event. The reason says which.",
	},
	EXPIRED: {
		label: "Expired",
		icon: HourglassIcon,
		badgeVariant: "outline",
		description: "The event waited too long and no review started.",
	},
};

export const ITEM_EVENT_REASON_SENTENCES = {
	// One code for a start switch turned off and for older records of no usable model or
	// practice, so it names the settings without saying which one.
	GATE_WITHHELD: "The workspace’s settings did not allow a review to start.",
	COOLDOWN_ACTIVE: "The work was reviewed recently, so it waits before another review.",
	REQUEST_COOLDOWN_ACTIVE: "A review was requested recently, so another request waits.",
	REQUESTER_QUOTA_EXHAUSTED: "The person who asked has used their review requests for now.",
	CONCURRENT_DUPLICATE: "Another review of the same work was already starting.",
	COALESCED: "It was joined with another event on the same work into one review.",
	OUT_OF_REVIEW_SCOPE: "The work is outside the workspace’s review scope.",
	BOT_AUTHOR: BOT_REVIEW_REFUSAL_SENTENCE,
	BOT_REVIEWER: BOT_REVIEW_REFUSAL_SENTENCE,
	STALE_ROLLOUT_REVISION: "Review settings changed before the review could start.",
	WORKSPACE_INACTIVE: "The workspace is not active.",
	PRACTICES_DISABLED: "Practice review is turned off for this workspace.",
	NO_ACTIVE_PRACTICE:
		"No practice could review on this event. Hephaestus does not always show the reason here.",
	REVIEW_MODEL_UNBOUND: "No AI model is assigned to practice review.",
	MEMBER_AI_DECLINED: "The developer’s AI choice does not allow an AI review.",
	MEMBER_AI_NOT_CHOSEN: "The developer has not chosen yet whether AI may review their work.",
	REQUESTER_UNLINKED:
		"The person who asked has not linked an account from a tool that this workspace uses.",
	PERSON_DATA_ERASED: "The person’s data was erased.",
	FEEDBACK_MODE_OFF:
		"Every practice that reviews on this event has feedback mode Off. Those practices record checks at a milestone of the work, such as when it is opened, marked ready or merged.",
	SUBJECT_UNLINKED: "The person the work is about has no account in this workspace.",
	MERGE_ACTOR_UNAVAILABLE: "Whoever merged the work could not be identified.",
	MODEL_UNAVAILABLE: "The assigned AI model was unavailable.",
	BUDGET_EXHAUSTED: "The workspace’s review budget is used up.",
	ITEM_NOT_VISIBLE: "Hephaestus can no longer see the work.",
	VERSION_SUPERSEDED: "The work changed before this version could be reviewed.",
	PENDING_DEADLINE_EXCEEDED: "The review did not start before its deadline.",
	ITEM_GONE: "The work no longer exists.",
	ITEM_CLOSED: "The work was closed, merged or archived before the review could start.",
	LEGACY_REVIEW_UNBOUND:
		"An earlier version recorded this review without naming which review it was, so it cannot start.",
	OCCASION_EVIDENCE_UNAVAILABLE: "The original work for this event is unavailable.",
	EVIDENCE_TOO_LARGE:
		"The work’s evidence for this event is larger than a review can hold, so no review started.",
	CONSENT_WITHHELD: "Consent to read this work was missing at the last attempt.",
	COMMIT_AUTHOR_UNKNOWN:
		"Hephaestus cannot match an email address in the commits of this work to an account on the tool that hosts the code. The person can add the address to their account, or the commit can use an address of that account.",
	SOURCE_UNAVAILABLE: "Hephaestus could not read the work. It will try again.",
	COMMITS_UNREADABLE: "Hephaestus could not read the commits of this work.",
	QUIET_WINDOW:
		"It waits briefly for more changes to the same work, so that they are decided together.",
	REVIEW_IN_PROGRESS:
		"An earlier review of the same work still includes a practice that this event selects, or an earlier automatic review has not started yet. This event is decided again after that review starts, ends or is replaced.",
	ALREADY_CURRENT:
		"Every practice that reviews on this event already has a current check of this work.",
} satisfies Record<ItemEventReason, string>;

export const UNKNOWN_REVIEW_REQUEST_REASON_SENTENCE =
	"It did not start, for a reason that this version of Hephaestus does not recognize.";

/** Why a review did not start, or that the reason is one this build does not know. */
export function itemEventReasonSentence(
	reason: ItemEventReason,
	context: "request" | "event" = "request",
): string {
	if (reason === "CONCURRENT_DUPLICATE" && context === "event") {
		return "An earlier event of the same kind already recorded this version of the work.";
	}
	return definitionFor(ITEM_EVENT_REASON_SENTENCES, reason, UNKNOWN_REVIEW_REQUEST_REASON_SENTENCE);
}

// Event discovery determines timestamp precision; shared origins use the review-origin wording.
export const ITEM_EVENT_FOUND_BY: Record<ItemEventFoundBy, { label: string; description: string }> =
	{
		WEBHOOK: {
			label: "Live event",
			description: "Reported by the provider as it happened, so the time is exact.",
		},
		SYNC: {
			label: "Noticed during a sync",
			description: "Spotted by a scheduled sync, so the time is only as precise as the sync.",
		},
		REQUEST: REVIEW_ORIGIN_DEFS.REQUEST,
		BACKFILL: REVIEW_ORIGIN_DEFS.BACKFILL,
		SCHEDULE: REVIEW_ORIGIN_DEFS.SCHEDULE,
	};
