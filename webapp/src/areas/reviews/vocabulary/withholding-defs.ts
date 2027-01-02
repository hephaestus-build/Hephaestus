import {
	ArchiveIcon,
	HistoryIcon,
	BrushCleaningIcon,
	CircleEllipsisIcon,
	CircleSlashIcon,
	UserIcon,
	VolumeOffIcon,
} from "lucide-react";
import type { ReviewFeedbackOutcomeSchema } from "@/api/schemas.gen";
import type { FeedbackAfterReview, ReviewFeedback } from "@/api/types.gen";
import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";

export type WithholdingReason = NonNullable<ReviewFeedback["stopReason"]>;
export type WithholdingFamily =
	| "WORK_MOVED_ON"
	| "RESULT_OUTDATED"
	| "POLICY"
	| "PERSON"
	| "ADMIN_CORRECTION"
	| "HOUSEKEEPING"
	| "OTHER";

/**
 * The filter grain over the withholding reasons. Each family answers "who decided", which is the cut
 * an operator acts on differently — so that, and not the shape of the pipeline, is what a new reason
 * is filed under.
 */
export const WITHHOLDING_FAMILY_DEFS: StatusDefs<WithholdingFamily> = {
	WORK_MOVED_ON: {
		label: "The work moved on",
		icon: ArchiveIcon,
		badgeVariant: "outline",
		description: "The feedback came too late to act on this work.",
	},
	RESULT_OUTDATED: {
		label: "Check out of date",
		icon: HistoryIcon,
		badgeVariant: "outline",
		description:
			"The practice changed, or Hephaestus could not confirm that the check still applied.",
	},
	POLICY: {
		label: "Policy or settings",
		icon: VolumeOffIcon,
		badgeVariant: "outline",
		description:
			"A delivery policy or setting, such as public feedback, the current review scope, approval, feedback limits, feedback mode or silent mode.",
	},
	PERSON: {
		label: "The person’s choice",
		icon: UserIcon,
		badgeVariant: "outline",
		description:
			"The person did not allow AI, turned off feedback, or answered the same feedback before. It can also be a missing consent.",
	},
	ADMIN_CORRECTION: {
		label: "An admin corrected it",
		icon: CircleSlashIcon,
		badgeVariant: "outline",
		description: "A workspace admin marked a check behind it as incorrect.",
	},
	HOUSEKEEPING: {
		label: "Housekeeping",
		icon: BrushCleaningIcon,
		badgeVariant: "outline",
		description:
			"The pipeline dropped it: an empty body, nothing new to say, a conversation that never came, or feedback it could not write or confirm.",
	},
	OTHER: {
		label: "Other reason",
		icon: CircleEllipsisIcon,
		badgeVariant: "outline",
		description: "The person’s choice, nothing new to say, or nobody who could get the feedback.",
	},
};

const REASON_FAMILY: Record<WithholdingReason, WithholdingFamily> = {
	EVIDENCE_NOT_PERMITTED: "POLICY",
	NO_EVIDENCE: "HOUSEKEEPING",
	UNCORROBORATED: "HOUSEKEEPING",
	ITEM_GONE: "WORK_MOVED_ON",
	ITEM_NOT_VISIBLE: "POLICY",
	CONSENT_WITHHELD: "PERSON",
	ITEM_CLOSED: "WORK_MOVED_ON",
	ITEM_MERGED: "WORK_MOVED_ON",
	ITEM_STATE_INELIGIBLE: "WORK_MOVED_ON",
	ISSUE_SNAPSHOT_CHANGED: "WORK_MOVED_ON",
	REVIEWED_VERSION_CHANGED: "RESULT_OUTDATED",
	WORK_CHANGED: "WORK_MOVED_ON",
	PRACTICE_CHANGED: "RESULT_OUTDATED",
	WORK_AND_PRACTICE_CHANGED: "RESULT_OUTDATED",
	SOURCE_BRANCH_MISSING: "WORK_MOVED_ON",
	REVIEW_CANCELLED: "POLICY",
	VOLUME_CAPPED: "POLICY",
	PRACTICE_REQUIRES_APPROVAL: "POLICY",
	BACKFILL_QUIET: "POLICY",
	INSTANCE_SILENCED: "POLICY",
	PRACTICE_STOPPED: "POLICY",
	FEEDBACK_OFF: "POLICY",
	FEEDBACK_ON_REQUEST: "POLICY",
	WORKSPACE_DISABLED: "POLICY",
	WORKSPACE_DELIVERY_PAUSED: "POLICY",
	STALE_ROLLOUT_REVISION: "POLICY",
	OUTSIDE_CURRENT_SCOPE: "POLICY",
	PUBLIC_SUBJECT_INELIGIBLE: "POLICY",
	APPROVAL_STALE: "POLICY",
	APPROVAL_RETIRED: "POLICY",
	WORK_COPY_OFF: "POLICY",
	NO_AI: "PERSON",
	DELIVERY_OFF: "PERSON",
	PERSON_SUPPRESSED: "HOUSEKEEPING",
	RECIPIENT_UNAVAILABLE: "HOUSEKEEPING",
	REACTED_DISAGREE: "PERSON",
	REACTED_NOT_APPLICABLE: "PERSON",
	CHECK_MARKED_INCORRECT: "ADMIN_CORRECTION",
	COMPOSER_WITHHELD: "HOUSEKEEPING",
	// The server gives this one reason for the person’s choices and for causes of the pipeline.
	NOT_SENT_AGAIN: "OTHER",
	NOTHING_NEW: "HOUSEKEEPING",
	REPEATS_DELIVERED_NOTE: "HOUSEKEEPING",
	PUBLIC_HISTORY_CHANGED: "HOUSEKEEPING",
	PUBLIC_DELIVERY_UNRESOLVED: "HOUSEKEEPING",
	EMPTY_AFTER_SANITIZE: "HOUSEKEEPING",
	DELIVERY_UNCONFIRMED: "HOUSEKEEPING",
	NOT_COMPOSED: "HOUSEKEEPING",
	STEP_LIMIT: "HOUSEKEEPING",
	DEADLINE_PASSED: "HOUSEKEEPING",
	RESTORE_HELD: "HOUSEKEEPING",
	LINEAGE_CLOSED: "HOUSEKEEPING",
	WRITTEN_BY_ANOTHER_ACCOUNT: "HOUSEKEEPING",
};

/**
 * The precise sentence for one reason, shown on the row that has it. Third person throughout:
 * anyone with access can open these screens and the work is usually somebody else's.
 */
export const WITHHOLDING_REASON_DEFS: Record<WithholdingReason, string> = {
	EVIDENCE_NOT_PERMITTED: "The evidence cannot be used for this feedback.",
	NO_EVIDENCE: "The feedback has no evidence that supports it.",
	UNCORROBORATED: "Hephaestus could not check whether this version is still current.",
	ITEM_GONE: "The work no longer exists.",
	ITEM_NOT_VISIBLE: "Hephaestus can no longer see the work.",
	CONSENT_WITHHELD: "Consent to read this work is missing.",
	ITEM_CLOSED: "The work was closed before the feedback could be posted.",
	ITEM_MERGED: "The work was already merged, so a note on it would arrive too late.",
	ITEM_STATE_INELIGIBLE: "The work was in a state that takes no feedback, such as a draft.",
	ISSUE_SNAPSHOT_CHANGED: "The issue changed before this feedback could be posted.",
	REVIEWED_VERSION_CHANGED:
		"Hephaestus could not confirm that the check still applied, so it did not send this feedback.",
	WORK_CHANGED: "The work changed before Hephaestus could send this feedback.",
	PRACTICE_CHANGED: "The practice changed before Hephaestus could send this feedback.",
	WORK_AND_PRACTICE_CHANGED:
		"Both the work and the practice changed before Hephaestus could send this feedback.",
	SOURCE_BRANCH_MISSING: "The open merge request’s source branch is missing.",
	REVIEW_CANCELLED: "The review was canceled before another write could start.",
	VOLUME_CAPPED: "Over the limit on how much feedback one person gets from a single review.",
	PRACTICE_REQUIRES_APPROVAL: "This feedback is waiting for a workspace admin to approve it.",
	BACKFILL_QUIET: "Found while reviewing past work, which is measured but never sent.",
	INSTANCE_SILENCED: "Silent mode was on for the whole instance.",
	PRACTICE_STOPPED: "An admin stopped the practice, so its waiting feedback was not sent.",
	FEEDBACK_OFF: "The practice’s feedback mode is Off.",
	FEEDBACK_ON_REQUEST:
		"The practice’s feedback mode is On request, so its feedback is not sent on its own.",
	WORKSPACE_DISABLED: "Practice feedback is not enabled for this workspace.",
	WORKSPACE_DELIVERY_PAUSED:
		"An admin turned shared conversations off, so this feedback was not sent.",
	STALE_ROLLOUT_REVISION:
		"Review settings changed after this review started, so its feedback was not sent.",
	OUTSIDE_CURRENT_SCOPE:
		"The developer, repository, or base branch is no longer in the review scope.",
	PUBLIC_SUBJECT_INELIGIBLE: "This destination gets only feedback about the author’s own work.",
	APPROVAL_STALE: "The approved copies no longer match the content or destination being sent.",
	APPROVAL_RETIRED:
		"Approve first ended before this draft was sent, so Hephaestus never posted it. Its checks and private feedback stay.",
	WORK_COPY_OFF: "Posting on the work is off here, so no copy went to the work.",
	NO_AI: "The person did not allow AI for their work.",
	DELIVERY_OFF: "The person turned off feedback.",
	PERSON_SUPPRESSED: "The person was removed from Hephaestus.",
	RECIPIENT_UNAVAILABLE: "Hephaestus found no active account that could get this feedback.",
	REACTED_DISAGREE: "The person disagreed with the same feedback before, so it was not sent again.",
	REACTED_NOT_APPLICABLE:
		"The person said before that the same feedback does not apply, so it was not sent again.",
	CHECK_MARKED_INCORRECT:
		"A workspace admin marked a check behind it as incorrect, so nothing more of it was sent.",
	COMPOSER_WITHHELD: "Hephaestus decided not to send this feedback when it wrote the text.",
	NOT_SENT_AGAIN: "It was not sent.",
	NOTHING_NEW: "It said nothing new compared with earlier feedback.",
	REPEATS_DELIVERED_NOTE: "It repeats feedback that the person already got.",
	PUBLIC_HISTORY_CHANGED:
		"It could not be shown to account for the other feedback on the same work for the same person.",
	PUBLIC_DELIVERY_UNRESOLVED:
		"Other feedback for the same person on this work may already have appeared, and that is still unknown.",
	EMPTY_AFTER_SANITIZE: "Nothing was left to send once the text had been cleaned up.",
	DELIVERY_UNCONFIRMED: "It may have appeared, but that was never confirmed.",
	NOT_COMPOSED:
		"The feedback could not be written, for example because time or budget ran out, so nothing was sent.",
	STEP_LIMIT: "The review reached its correction limit. Copies already posted stay on the work.",
	DEADLINE_PASSED:
		"It could not start posting within two hours of the review, so it was never posted.",
	RESTORE_HELD: "A check after a restore held the copy past its deadline.",
	LINEAGE_CLOSED: "Hephaestus did not send these words.",
	WRITTEN_BY_ANOTHER_ACCOUNT:
		"Another account than the one Hephaestus uses now wrote the comment, so the edit was not sent.",
};

export function withholdingFamily(reason: WithholdingReason): WithholdingFamily {
	return REASON_FAMILY[reason];
}

export function withholdingReasonSentence(reason: WithholdingReason): string {
	return definitionFor(
		WITHHOLDING_REASON_DEFS,
		reason,
		"Unknown reason. Reload to check for an update.",
	);
}

const NOTHING_POSTED = "Nothing was posted on the work.";

/** The text on the work and the reader's own text have separate destinations. */
const FEEDBACK_WORDS = {
	FEEDBACK: {
		work: "Hephaestus posted feedback on the work.",
		personal: "Hephaestus wrote feedback for you.",
	},
	PENDING: {
		work: "Hephaestus has not confirmed a comment on the work yet.",
		personal: "Your feedback is still pending.",
	},
	NO_FEEDBACK: {
		work: "Hephaestus has no comment on the work to show here.",
		personal: "Hephaestus has no private feedback from this review to show here.",
	},
	NOT_WRITTEN: {
		work: "Hephaestus could not write its comment on the work.",
		personal: "Hephaestus could not write your private feedback.",
	},
	REVIEW_NOT_FINISHED: "The review stopped before it finished.",
	NEWER_REVIEW: "A newer review took its place.",
	WORK_CHANGED: "The work changed during the review.",
	CHECKS_ONLY: "This review records checks only.",
	MODEL_UNAVAILABLE: "No model was available to write your feedback.",
	WORK_ONLY: "This review gives feedback only on the work.",
	PERSON_ONLY: "This review gives private feedback only.",
	NOTHING_TO_SAY: "Hephaestus has no private feedback to show for this review.",
	NOT_ENABLED: "Private feedback was turned off for this work.",
	NO_LINKED_AUTHOR: "Hephaestus could not link the author to an account.",
	PERSON_NOT_ELIGIBLE: "You could not receive private feedback at the time of this review.",
} satisfies Record<
	(typeof ReviewFeedbackOutcomeSchema.examples)[number],
	string | Record<"work" | "personal", string>
>;

export function feedbackSentence(
	feedback: FeedbackAfterReview | null | undefined,
	destination: "work" | "personal",
	withheldReason?: string,
): string | undefined {
	const outcome = feedback?.[destination];
	if (outcome === undefined) {
		return destination === "work" ? withheldReason : undefined;
	}
	if (outcome === "NO_FEEDBACK" && destination === "work" && withheldReason !== undefined) {
		return withheldReason;
	}
	const words = definitionFor(FEEDBACK_WORDS, outcome, undefined);
	if (words === undefined) {
		return undefined;
	}
	if (typeof words !== "string") {
		return words[destination];
	}
	// A reason shared by both destinations already follows the work sentence.
	if (destination === "personal" && feedback?.work === outcome) {
		return undefined;
	}
	return destination === "work" ? `${NOTHING_POSTED} ${words}` : words;
}

/** One sentence for each destination that has one. Only the person of a review reads about the personal one. */
export function feedbackSentences(
	feedback: FeedbackAfterReview | null | undefined,
	personal: boolean,
): string[] {
	return [
		feedbackSentence(feedback, "work"),
		personal ? feedbackSentence(feedback, "personal") : undefined,
	].filter((sentence) => sentence !== undefined);
}

/** A review that ended early has no result, and "nothing to show" would read like one. */
export function feedbackSentenceAfterEarlyEnd(
	feedback: FeedbackAfterReview | null | undefined,
	destination: "work" | "personal",
): string | undefined {
	const outcome = feedback?.[destination];
	return outcome === "NO_FEEDBACK" || outcome === "NOTHING_TO_SAY"
		? undefined
		: feedbackSentence(feedback, destination);
}

/**
 * Why the work got nothing from a review, given all of that review's feedback for the work. Undefined when something
 * was posted or can still be posted, and when the review has no feedback for the work.
 */
export function nothingPostedSentence(
	onWork: readonly Pick<ReviewFeedback, "state" | "stopReason">[],
): string | undefined {
	if (onWork.length === 0 || onWork.some(({ state }) => state !== "WITHHELD")) {
		return undefined;
	}
	const reasons = new Set(
		onWork.map(({ stopReason }) =>
			stopReason === null ? undefined : withholdingReasonSentence(stopReason),
		),
	);
	const [reason] = reasons;
	return reasons.size === 1 && reason !== undefined
		? `${NOTHING_POSTED} ${reason}`
		: `${NOTHING_POSTED} Each piece of withheld feedback gives its reason.`;
}

function isWithholdingReason(value: string): value is WithholdingReason {
	return Object.hasOwn(REASON_FAMILY, value);
}

const WITHHOLDING_FAMILY_REASONS: Record<WithholdingFamily, WithholdingReason[]> = {
	WORK_MOVED_ON: [],
	RESULT_OUTDATED: [],
	POLICY: [],
	PERSON: [],
	ADMIN_CORRECTION: [],
	HOUSEKEEPING: [],
	OTHER: [],
};
for (const reason of Object.keys(REASON_FAMILY).filter(isWithholdingReason)) {
	WITHHOLDING_FAMILY_REASONS[withholdingFamily(reason)].push(reason);
}

export function reasonsInFamilies(families: readonly WithholdingFamily[]): WithholdingReason[] {
	return families.flatMap((family) => WITHHOLDING_FAMILY_REASONS[family]);
}
