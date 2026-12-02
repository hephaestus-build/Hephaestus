import { z } from "zod";

/** Sent links can select a thread and bring one of its messages into view. */
export const conversationSearchSchema = z.object({
	thread: z.uuid().optional().catch(undefined),
	entry: z.uuid().optional().catch(undefined),
});

/**
 * **Open in app** names one request of the person's own conversation. Any value is kept, so a
 * malformed link shows the same unavailable view as an unknown request.
 */
export const mentorSearchSchema = z.object({
	request: z.string().max(200).optional().catch(undefined),
});
