import type { DetailStackEntry } from "@/components/patterns/details/drawer/detail-stack";

/** The sheet of a piece of feedback, which another module opens over its own page. */
export const feedbackLevel = (feedbackId: string): DetailStackEntry<"feedback"> => ({
	kind: "feedback",
	id: feedbackId,
});
