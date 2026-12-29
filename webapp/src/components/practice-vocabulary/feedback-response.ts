import type { FeedbackResponse, FeedbackResponseRequest } from "@/api/types.gen";
import { hasText } from "@/lib/text";

/**
 * The reader's response to each piece of their feedback, as a route wires it: one object handed
 * down the feed to every piece. A result can be the basis of several pieces of feedback, so every
 * write names the feedback, never the result.
 */
export interface FeedbackResponseControls {
	/**
	 * Applies `change` over the response that stands — the one being written, else `recorded` — and
	 * writes the complete result, so a new resolution keeps the usefulness and a new usefulness
	 * keeps the resolution. A key present with no value removes that dimension. A response with nothing
	 * left in it is cleared. Settles with whether the response was saved, so that a surface keeps what
	 * the reader typed until it was.
	 */
	write: (
		feedbackId: string,
		recorded: FeedbackResponse | undefined,
		change: FeedbackResponseRequest,
	) => Promise<boolean>;
	clear: (feedbackId: string) => void;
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
		!hasText(response.comment?.trim())
	);
}

/** Whether the page may say so: of an answer that begins now, or of one that admins can read. A change keeps this. */
export function adminsCanReadResponse(recorded: FeedbackResponse | undefined): boolean {
	return isEmptyFeedbackResponse(responseRequestOf(recorded)) || recorded?.adminsMayRead === true;
}

export function responseRequestOf(response: FeedbackResponse | undefined): FeedbackResponseRequest {
	return {
		usefulness: response?.usefulness ?? undefined,
		resolution: response?.resolution ?? undefined,
		comment: response?.comment ?? undefined,
	};
}
