import { z } from "zod";

/** Sent links can select a thread and bring one of its messages into view. */
export const conversationSearchSchema = z.object({
	conversation: z.union([z.literal("main"), z.uuid()]).optional(),
	thread: z.uuid().optional().catch(undefined),
	entry: z.uuid().optional().catch(undefined),
});
