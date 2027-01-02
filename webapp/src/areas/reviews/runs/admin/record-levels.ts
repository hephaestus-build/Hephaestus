import type { DetailStackEntry } from "@/components/patterns/details/drawer/detail-stack";

/** The sheets that another module opens over its own page. */

export const checkLevel = (checkId: string): DetailStackEntry<"check"> => ({
	kind: "check",
	id: checkId,
});

export const problemLevel = (problemId: string): DetailStackEntry<"problem"> => ({
	kind: "problem",
	id: problemId,
});

export const feedbackLevel = (feedbackId: string): DetailStackEntry<"feedback"> => ({
	kind: "feedback",
	id: feedbackId,
});
