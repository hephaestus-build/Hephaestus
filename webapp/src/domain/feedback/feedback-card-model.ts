import type { ComponentType } from "react";

import type { ItemRef } from "@/api/types.gen";
import type {
	FeedbackResolution,
	KnownFeedbackResolution,
} from "@/domain/feedback/feedback-resolution-defs";
import type { FeedbackState } from "@/domain/feedback/feedback-state-defs";
import type { FeedbackTextSegment } from "@/domain/feedback/feedback-text";
import type { FeedbackUsefulness } from "@/domain/feedback/feedback-usefulness-defs";
import type { Outcome } from "@/domain/reviews/outcome-defs";

export type ResponseFormKind = "comment" | "disagreement";

/** The control whose write is in flight, so the spinner lands on it and nowhere else. */
export type ResponseControl = "rating" | "answer" | "send" | "disagree";

/**
 * An answer that resolves the feedback, the card's own way to close it beside the work coming back
 * clean. A disagreement closes the card without resolving the feedback, so it has its own Disagree
 * button.
 */
export type ResolvingAnswer = Exclude<KnownFeedbackResolution, "DISAGREE">;

/**
 * One piece of reviewed work on the card's timeline — the evidence behind the feedback — with
 * what the review saw on it.
 */
export interface ReviewedWorkOutcome {
	/** The work by number — "!425" — linked to its page when the provider has one. */
	ref: ItemRef;
	/** When the work was reviewed; the timeline orders by it and shows it as the short day, "28 Aug". */
	date: Date;
	outcome: Outcome;
	/** The check that recorded what the review saw; an example's work has none. */
	checkId?: string;
}

/**
 * One piece of work that came back clean on the practice since the feedback was prepared. It has
 * no outcome of its own: being here is what the timeline marks it with.
 */
export interface CleanWork {
	ref: ItemRef;
	/** When the piece was reviewed; the timeline orders and dates it by this. */
	date: Date;
	/** The check that counted it clean; an example's work has none. */
	checkId?: string;
}

/** The group a card's practice belongs to, with what the card draws its name in. */
export interface PracticeFeedbackCardGroup {
	slug: string;
	name: string;
	/**
	 * The group's palette key, `PracticeGroup.color`; without one the pill and the group name are
	 * neutral grey.
	 */
	color?: string | null;
	icon?: ComponentType<{ className?: string; size?: number }>;
}

/** The comment on the work about the same feedback, which the page read proves still stands. */
export interface FeedbackComment {
	item: ItemRef;
	postedAt: Date;
	/** Absent when the tool gives no address for it. */
	url?: string;
	/** Whether a disagreement with the card can also remove it. */
	removable: boolean;
}

/**
 * One piece of practice feedback as the page lists it, keyed by the feedback's id: everything the
 * card shows. The handlers that open a level and the rating are bound by whoever renders it.
 */
export interface PracticeFeedbackCardEntry {
	feedbackId: string;
	/** What the card is about: a practice, or the question itself where no practice stands behind it. */
	name: string;
	/** Absent where no practice stands behind the question. The name then opens nothing. */
	practiceSlug?: string;
	/**
	 * The group the practice belongs to; a practice in none has no group here, and the card names
	 * it as unassigned with nowhere to go.
	 */
	group?: PracticeFeedbackCardGroup;
	headline: string;
	/**
	 * What was seen, in the composer's own Markdown: paragraphs, bullet lists, bold, italic and
	 * inline code. Only structured references identify the work behind a mention.
	 */
	body: string;
	/**
	 * The evidence behind the feedback; the timeline shows the newest, oldest to newest, in any
	 * order given, and marks that older ones exist with one short "…" stretch at its start.
	 */
	reviewedWork: ReviewedWorkOutcome[];
	/**
	 * The clean work since, oldest first and at most `cleanNeeded` long; each piece carries the day
	 * it was reviewed, so the timeline places it among the evidence by time rather than after it. The
	 * meter fills by it, and once resolved these are the pieces that resolved it.
	 */
	cleanWork: CleanWork[];
	cleanNeeded: number;
	nextStep: string;
	/**
	 * How the feedback resolves, or how it did: on an open card the meter's tooltip and
	 * description, on any other the sentence under "Work reviewed for this practice".
	 */
	condition: FeedbackTextSegment[];
	state: FeedbackState;
	/** When the feedback was created or, once `state` is resolved or closed, when that happened. */
	timestamp: Date;
	/** Immutable preparation time; the footer timestamp may instead describe a later closure. */
	preparedAt: Date;
	comment?: FeedbackComment;
}

/**
 * A card whose words the page cannot show: newer feedback replaced it, or something that its words
 * rest on no longer counts or cannot be opened. Its comment still stands on the work, so the card
 * shows that and nothing else. It is never new. The one answer that it takes is a disagreement that
 * removes the comment.
 */
export interface CommentOnlyFeedbackCardEntry {
	kind: "comment-only";
	feedbackId: string;
	/** Immutable preparation time, which the footer states. */
	preparedAt: Date;
	comment: FeedbackComment;
}

/** Whether the card shows only its comment on the work. */
export function isCommentOnly(
	card: PracticeFeedbackCardEntry | CommentOnlyFeedbackCardEntry,
): card is CommentOnlyFeedbackCardEntry {
	return "kind" in card;
}

/** The card props that let one piece of feedback be rated and answered. */
export interface FeedbackRatingProps {
	usefulness?: FeedbackUsefulness;
	/**
	 * The reader's answer, the one standing or the one being written. Addressed and Not applicable
	 * press their button; a disagreement presses neither.
	 */
	resolution?: FeedbackResolution;
	/**
	 * The form open under the footer, at most one: a rating press opens `comment`, a press on
	 * Disagree opens `disagreement`, and saving or canceling closes the form.
	 */
	openForm?: ResponseFormKind;
	/** Whether the workspace admins can read the response, so that the open form says so. */
	adminsCanRead?: boolean;
	/** A response is being written, so every response control waits. */
	pending?: boolean;
	/**
	 * The control that shows the spinner, once a write has outlasted the delay that keeps a quick one
	 * silent. The caller owns it, because two cards for one piece of feedback share one write.
	 */
	pendingControl?: ResponseControl;
	/**
	 * A press on a rating button, the chosen one included: the caller decides that a second press
	 * withdraws. Without it the card has no rating buttons, as a control nobody can answer is hidden
	 * rather than disabled.
	 */
	onRate?: (usefulness: FeedbackUsefulness) => void;
	onSaveNote?: (comment: string) => void;
	onCancelResponse?: () => void;
	/** Without it the card has no Disagree button. The caller decides what a press on a standing disagreement does. */
	onDisagree?: () => void;
	/** `removeComment` is the reader's choice to take the comment off the work too. */
	onSaveDisagreement?: (comment: string, removeComment: boolean) => void;
	/**
	 * A press on Addressed or Not applicable, the chosen one included: the caller decides that a
	 * second press takes the answer back. Without it the card has none of these buttons, and neither
	 * has a card that the work resolved, or that a practice change or a disagreement closed.
	 */
	onResolve?: (answer: ResolvingAnswer) => void;
	/**
	 * Disagrees and removes the comment, after the reader confirmed it. Only a card that shows only its
	 * comment has it: without the words, there is nothing else to answer.
	 */
	onRemoveComments?: () => void;
}

/** An open card waits for the work or for an answer. The other tab holds every card that does not. */
export const FEEDBACK_TABS = ["open", "resolved"] as const;
export type FeedbackTab = (typeof FEEDBACK_TABS)[number];
