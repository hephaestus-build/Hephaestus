import type {
	GroupRef,
	HomeFeedbackPreview,
	PracticePageCopyOnly,
	PracticePageFeedback,
} from "@/api/types.gen";
import { toCopySummary } from "@/areas/mentor/feedback/own-copy-on-the-work";
import {
	count,
	type FeedbackTextSegment,
	refs,
	text,
} from "@/components/practice-vocabulary/feedback-text";
import { getGroupVisual } from "@/components/practice-vocabulary/group-visuals";
import type {
	CopyOnlyFeedbackCardEntry,
	PracticeFeedbackCardEntry,
	ReviewedWorkOutcome,
} from "@/components/practice-vocabulary/PracticeFeedbackCard";
import { formatDay } from "@/lib/dates";
import { capitalise, hasText } from "@/lib/text";

export const CARD_TRIGGER =
	"A card appears when reviews find the same problem in at least two pieces of your work.";
export const CARD_GUIDANCE = `${CARD_TRIGGER} Comments stay on the original work.`;

/** A withdrawn card or a remaining copy has no resolution. */
export function isResolvedOrClosedPreview(feedback: HomeFeedbackPreview): boolean {
	return (
		!feedback.open &&
		feedback.practiceSlug !== "" &&
		feedback.closedState !== "COPY_ONLY" &&
		feedback.closedState !== "WITHDRAWN"
	);
}

/** Newest first, by the timestamp the card shows. */
export function newestFirst<T extends { timestamp: Date }>(cards: T[]): T[] {
	return [...cards].sort((a, b) => b.timestamp.getTime() - a.timestamp.getTime());
}

/** The line under an open card's next step, with the wire's own count. */
const cleanCondition = (needed: number): FeedbackTextSegment[] => [
	text(
		`This card resolves automatically after ${count(needed, "piece", "pieces")} of work in a row ${needed === 1 ? "shows" : "show"} no repeat of the problem.`,
	),
];

/**
 * How a piece of feedback closed, if it did. When and by what is the server's to say, in
 * `closedAt` and `closedBy`; the card only words it.
 */
function closureOf(feedback: PracticePageFeedback):
	| {
			at: Date;
			state: "resolved" | "marked" | "closed";
			condition: FeedbackTextSegment[];
	  }
	| undefined {
	const { closedAt: at, closedBy } = feedback;
	if (at === null || closedBy === null) {
		return undefined;
	}
	const day = formatDay(at);
	switch (closedBy) {
		case "WORK": {
			return {
				at,
				state: "resolved",
				condition:
					feedback.cleanWork.length > 0
						? [
								text(`Resolved on ${day} · No repeat in `),
								...refs(feedback.cleanWork.map((clean) => clean.item)),
							]
						: [text(`Resolved on ${day} based on later work`)],
			};
		}
		case "DEVELOPER": {
			const answer =
				feedback.response?.resolution === "NOT_APPLICABLE" ? "not applicable" : "addressed";
			// The reader's claim, not a resolution: the clean work count goes on, and says whether the work
			// bears it out.
			return {
				at,
				state: "marked",
				condition: [
					text(`Marked as ${answer} on ${day}. Later reviews check whether the problem recurs.`),
				],
			};
		}
		case "PRACTICE_CHANGED": {
			return {
				at,
				state: "closed",
				condition: [text(`Closed on ${day} · the practice’s review rules changed`)],
			};
		}
		case "WORK_FINISHED": {
			return { at, state: "closed", condition: [text(`Work finished on ${day}`)] };
		}
		case "DISAGREED": {
			return {
				at,
				state: "closed",
				condition: [
					text(`Closed on ${day} · you disagreed. Select Disagree again to take it back.`),
				],
			};
		}
	}
}

export function toFeedbackCard(
	feedback: PracticePageFeedback,
	groups: GroupRef[],
): PracticeFeedbackCardEntry {
	const group = groups.find((candidate) => candidate.slug === feedback.groupSlug);
	const { withdrawn } = feedback;
	const closure = withdrawn ? undefined : closureOf(feedback);
	const replaced = feedback.kind === "REPLACED";
	const readState = feedback.readAt ? "open" : "new";
	const removed = feedback.body === null && feedback.copy?.state === "REMOVED";
	const availableState = replaced || removed ? "closed" : readState;
	// Practice-page feedback rests only on Not met observations (the server's
	// `PracticePageFeedbackRouter`), so every piece of its evidence needed attention.
	const reviewedWork: ReviewedWorkOutcome[] = feedback.evidence.map((evidence) => ({
		ref: evidence.item,
		date: evidence.recordedAt,
		outcome: "NOT_MET",
		observationId: evidence.resultId,
	}));
	return {
		feedbackId: feedback.id,
		unverifiedHistory: feedback.unverifiedHistory,
		practiceSlug: feedback.practiceSlug,
		practiceName: feedback.practiceName,
		// A practice in no group leaves the card's group out; the card names it itself.
		group: hasText(feedback.groupSlug)
			? {
					slug: feedback.groupSlug,
					name: feedback.groupName ?? group?.name ?? "Practice group",
					color: group?.color,
					icon: group ? getGroupVisual(group.icon, group.color).Icon : undefined,
				}
			: undefined,
		headline: feedback.headline,
		// The composer's own Markdown; the card renders it and links the work it can vouch for. A
		// withdrawn card arrives without it.
		body: feedback.body ?? "",
		reviewedWork,
		// The composer writes the step as a clause; the card shows it as a sentence.
		nextStep: capitalise(feedback.nextStep ?? ""),
		condition:
			(removed ? [text("Comment removed from the work.")] : closure?.condition) ??
			(replaced
				? [text("Newer feedback replaced this card.")]
				: cleanCondition(feedback.cleanNeeded)),
		cleanWork: feedback.cleanWork.map((clean) => ({
			ref: clean.item,
			date: clean.recordedAt,
			observationId: clean.resultId,
		})),
		cleanNeeded: feedback.cleanNeeded,
		state: withdrawn ? "withdrawn" : (closure?.state ?? availableState),
		// The wire does not say when feedback was withdrawn, so a withdrawn card keeps its own day.
		timestamp: closure?.at ?? feedback.preparedAt,
		preparedAt: feedback.preparedAt,
		copySummary: feedback.copy ? toCopySummary(feedback.copy) : undefined,
	};
}

/** A card whose words the page cannot show: the work and the copy on it. */
export function toCopyOnlyCard(card: PracticePageCopyOnly): CopyOnlyFeedbackCardEntry {
	return {
		kind: "copy-only",
		feedbackId: card.id,
		work: card.item,
		preparedAt: card.preparedAt,
		copySummary: toCopySummary(card.copy),
	};
}
