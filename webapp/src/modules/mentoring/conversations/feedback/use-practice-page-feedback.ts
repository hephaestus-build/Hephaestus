import { useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import {
	getOwnFeedbackResponseOptions,
	getOwnPracticePageFeedbackOptions,
} from "@/api/@tanstack/react-query.gen";
import type { FeedbackResponse, FeedbackResponseRequest } from "@/api/types.gen";
import type {
	CommentOnlyFeedbackCardEntry,
	ResponseFormKind,
	FeedbackRatingProps,
	PracticeFeedbackCardEntry,
	ResolvingAnswer,
	ResponseControl,
} from "@/domain/feedback/feedback-card-model";
import type { FeedbackUsefulness } from "@/domain/feedback/feedback-usefulness-defs";
import type { LoadState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { adminsCanReadResponse } from "@/modules/mentoring/conversations/feedback-response";
import {
	toCommentOnlyCard,
	toFeedbackCard,
} from "@/modules/mentoring/conversations/feedback/practice-feedback-cards";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";
import { useFeedbackResponseWrite } from "./use-feedback-response-write";

export interface PracticePageFeedbackRequest {
	workspaceSlug: string;
	/**
	 * Whether to read the cards at all. Reading them delivers them, so a page that may yet send the
	 * reader away holds the request until it knows it will not.
	 */
	enabled?: boolean;
}

export interface PracticePageFeedbackCards {
	/** The cards that show the words of their feedback. */
	cards: PracticeFeedbackCardEntry[];
	/** The cards whose words the page cannot show: only their comment on the work. */
	commentOnlyCards: CommentOnlyFeedbackCardEntry[];
	/** How a card that shows only its comment is answered: a disagreement with the feedback on the work. */
	removalProps: (feedbackId: string) => Pick<FeedbackRatingProps, "pending" | "onRemoveComments">;
	ratingProps: (feedbackId: string) => FeedbackRatingProps;
	state: LoadState;
}

/**
 * The response a press on a rating writes: the pressed rating, keeping the resolution and the
 * comment; pressed on the rating already chosen, the rating withdrawn with its note. A disagreement
 * is not the rating's to take back, so it keeps its reason, which the server requires.
 */
export function nextRating(
	current: FeedbackResponseRequest | undefined,
	pressed: FeedbackUsefulness,
): FeedbackResponseRequest {
	const withdrawing = current?.usefulness === pressed;
	const disagreed = current?.resolution === "DISAGREE";
	return {
		usefulness: withdrawing ? undefined : pressed,
		resolution: current?.resolution,
		comment: withdrawing && !disagreed ? undefined : current?.comment,
	};
}

// A disagreement owns the comment; opening a rating note would replace its reason.
export function opensNoteForm(response: FeedbackResponseRequest): boolean {
	return response.usefulness !== undefined && response.resolution !== "DISAGREE";
}

/**
 * The response a press on Addressed or Not applicable writes: the pressed answer in place of the one
 * before, a disagreement included, keeping the rating and the comment; pressed on the answer already
 * chosen, the answer taken back and the rest kept. The server closes the card on the first and
 * reopens it on the second.
 */
export function nextResolution(
	current: FeedbackResponseRequest | undefined,
	pressed: ResolvingAnswer,
): FeedbackResponseRequest {
	return {
		usefulness: current?.usefulness,
		resolution: current?.resolution === pressed ? undefined : pressed,
		comment: current?.comment,
	};
}

/** Save a note without changing the rating or resolution. */
export function withComment(
	current: FeedbackResponseRequest | undefined,
	comment: string,
): FeedbackResponseRequest {
	return {
		usefulness: current?.usefulness,
		resolution: current?.resolution,
		comment: comment.trim() || undefined,
	};
}

/** A disagreement replaces the previous resolution and keeps the rating. */
export function withDisagreement(
	current: FeedbackResponseRequest | undefined,
	comment: string,
	removeComment = false,
): FeedbackResponseRequest {
	return {
		usefulness: current?.usefulness,
		resolution: "DISAGREE",
		comment: comment.trim() || undefined,
		...(removeComment ? { removeComment } : {}),
	};
}

/** Disagree on a standing disagreement: takes it back with its reason and keeps the rating. */
export function withoutDisagreement(
	current: FeedbackResponseRequest | undefined,
): FeedbackResponseRequest {
	return { usefulness: current?.usefulness, resolution: undefined, comment: undefined };
}

/** The control a write came from. The mutation cannot say: its variables are the whole response. */
interface WriteFrom {
	feedbackId: string;
	control: ResponseControl;
}

// A disabled query stays pending; report settled absence so its page does not show a permanent skeleton.
const SETTLED_EMPTY: LoadState = { status: "ready" };

// Reading practice-page cards delivers them; hold the request until navigation is settled.
export function usePracticePageFeedback({
	workspaceSlug,
	enabled = true,
}: PracticePageFeedbackRequest): PracticePageFeedbackCards {
	// One per card, by feedback id: a note that is open on one card stays while the reader opens another.
	const [openForms, setOpenForms] = useState<
		Readonly<Record<string, ResponseFormKind | undefined>>
	>({});
	const setOpenForm = (feedbackId: string, form: ResponseFormKind | undefined) => {
		setOpenForms((current) => ({ ...current, [feedbackId]: form }));
	};
	const [lastWrite, setLastWrite] = useState<WriteFrom>();
	const read = useEvidenceRead({
		...getOwnPracticePageFeedbackOptions({ path: { workspaceSlug } }),
		enabled,
	});
	const pageCards = read.status === "ready" ? read.data : [];
	const feedback = pageCards.filter((card) => card.kind !== "COMMENT_ONLY");
	const queryClient = useQueryClient();
	const responses = useFeedbackResponseWrite(workspaceSlug);
	const { pendingResponses } = responses;
	const recordedOf = (feedbackId: string): FeedbackResponse | undefined =>
		feedback.find((item) => item.id === feedbackId)?.response ?? undefined;
	const replaced = (feedbackId: string): boolean =>
		feedback.some((item) => item.id === feedbackId && item.kind === "REPLACED");
	const responseOf = (feedbackId: string) =>
		responses.responseOf(feedbackId, recordedOf(feedbackId));

	const writeFrom = async (
		feedbackId: string,
		control: ResponseControl,
		response: FeedbackResponseRequest,
	) => {
		setLastWrite({ feedbackId, control });
		return responses.write(feedbackId, recordedOf(feedbackId), response);
	};
	// The note stays in its field until it is saved, so a failed save loses nothing that the reader typed.
	const sendNote = async (feedbackId: string, response: FeedbackResponseRequest) => {
		if (await writeFrom(feedbackId, "send", response)) {
			setOpenForm(feedbackId, undefined);
		}
	};
	const saving = lastWrite !== undefined && pendingResponses.has(lastWrite.feedbackId);

	const rate = (feedbackId: string, usefulness: FeedbackUsefulness) => {
		const next = nextRating(responseOf(feedbackId), usefulness);
		void writeFrom(feedbackId, "rating", next);
		setOpenForm(feedbackId, opensNoteForm(next) ? "comment" : undefined);
	};
	const resolve = (feedbackId: string, answer: ResolvingAnswer) => {
		void writeFrom(feedbackId, "answer", nextResolution(responseOf(feedbackId), answer));
	};
	const send = (feedbackId: string, comment: string) => {
		void sendNote(feedbackId, withComment(responseOf(feedbackId), comment));
	};
	const disagree = (feedbackId: string) => {
		const current = responseOf(feedbackId);
		if (current.resolution === "DISAGREE") {
			void writeFrom(feedbackId, "disagree", withoutDisagreement(current));
			setOpenForm(feedbackId, undefined);
			return;
		}
		setOpenForm(feedbackId, openForms[feedbackId] === "disagreement" ? undefined : "disagreement");
	};
	const sendDisagreement = (feedbackId: string, comment: string, removeComment: boolean) => {
		void sendNote(feedbackId, withDisagreement(responseOf(feedbackId), comment, removeComment));
	};

	// The page does not carry the answer to the feedback on the work, and a write replaces all of it.
	const removeComments = async (onWork: string) => {
		let recorded: FeedbackResponse;
		try {
			recorded = await queryClient.query({
				...getOwnFeedbackResponseOptions({ path: { workspaceSlug, feedbackId: onWork } }),
				staleTime: 0,
			});
		} catch (error) {
			toast.error(problemDetailOf(error, "We could not save your response. Try again."));
			return;
		}
		await responses.write(onWork, recorded, { resolution: "DISAGREE", removeComment: true });
	};

	return {
		cards: feedback.map((item) => toFeedbackCard(item)),
		commentOnlyCards: pageCards.flatMap((card) =>
			card.kind === "COMMENT_ONLY" ? [toCommentOnlyCard(card)] : [],
		),
		removalProps: (feedbackId) => {
			const card = pageCards.find((item) => item.id === feedbackId);
			const onWork = card?.kind === "COMMENT_ONLY" ? card.disagreeWith : null;
			return typeof onWork === "string"
				? {
						pending: pendingResponses.has(onWork),
						onRemoveComments: () => {
							void removeComments(onWork);
						},
					}
				: {};
		},
		ratingProps: (feedbackId) => ({
			usefulness: responseOf(feedbackId).usefulness,
			resolution: responseOf(feedbackId).resolution,
			openForm: openForms[feedbackId],
			adminsCanRead: adminsCanReadResponse(recordedOf(feedbackId)),
			pending: pendingResponses.has(feedbackId),
			pendingControl: saving && lastWrite.feedbackId === feedbackId ? lastWrite.control : undefined,
			// Newer feedback replaced this card: the page keeps it for the answer it has, and takes no other.
			...(replaced(feedbackId)
				? {}
				: {
						onRate: (usefulness: FeedbackUsefulness) => rate(feedbackId, usefulness),
						onSaveNote: (comment: string) => send(feedbackId, comment),
						onCancelResponse: () => setOpenForm(feedbackId, undefined),
						onDisagree: () => disagree(feedbackId),
						onSaveDisagreement: (comment: string, removeComment: boolean) =>
							sendDisagreement(feedbackId, comment, removeComment),
						onResolve: (answer: ResolvingAnswer) => resolve(feedbackId, answer),
					}),
		}),
		state: enabled ? read : SETTLED_EMPTY,
	};
}
