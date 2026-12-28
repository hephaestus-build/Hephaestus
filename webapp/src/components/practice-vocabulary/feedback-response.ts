import type { FeedbackResolution, FeedbackResponse, FeedbackUsefulness } from "@/api/types.gen";
import { hasText } from "@/lib/text";

export interface FeedbackResponseRequest {
	resolution?: FeedbackResolution;
	usefulness?: FeedbackUsefulness;
	comment?: string;
	ratingNote?: string;
	removeComment?: boolean;
}

/**
 * The reader's response to each piece of their feedback, as a route wires it: one object handed
 * down the feed to every piece. A result can be the basis of several pieces of feedback, so every
 * write names the feedback, never the result.
 */
export interface FeedbackResponseControls {
	/**
	 * Applies `change` over the pending or recorded response. A key present with no value takes back
	 * that part of the response. The result tells the form whether to keep what the reader typed.
	 */
	write: (
		feedbackId: string,
		recorded: FeedbackResponse | undefined,
		change: FeedbackResponseRequest,
	) => Promise<boolean>;
	clear: (feedbackId: string, recorded: FeedbackResponse | undefined) => void;
	responseOf: (
		feedbackId: string,
		recorded: FeedbackResponse | undefined,
	) => FeedbackResponseRequest;
	/**
	 * The response being written to each piece of feedback, from whichever surface; a clear is the
	 * empty response. A surface shows it over the recorded one, and its buttons wait until the write
	 * lands.
	 */
	pendingResponses: ReadonlyMap<string, FeedbackResponseRequest>;
}

export function isEmptyFeedbackResponse(response: FeedbackResponseRequest): boolean {
	return (
		response.usefulness === undefined &&
		response.resolution === undefined &&
		!hasText(response.comment?.trim()) &&
		!hasText(response.ratingNote?.trim())
	);
}

export function responseRequestOf(response: FeedbackResponse | undefined): FeedbackResponseRequest {
	return {
		usefulness: response?.usefulness ?? undefined,
		resolution: response?.resolution ?? undefined,
		comment: response?.comment ?? undefined,
		ratingNote: response?.ratingNote ?? undefined,
	};
}
