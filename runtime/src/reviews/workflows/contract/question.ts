import { z } from "zod";

// How the session ended a question on the work. The server counts it, so a reason is one of its own.
export const questionEnd = z.object({
	outcome: z.enum([
		"answered",
		"silent",
		"withdrawn",
		"stopped",
		"refused",
		// Nobody could read the question in time, because its tool gave no answer.
		"unread",
		"failed",
	]),
	reason: z.string().optional(),
});
export type QuestionEnd = z.infer<typeof questionEnd>;
