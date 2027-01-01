import { andList, hasText } from "@/lib/text";

/** Product capabilities, not a list of the current workspace’s connections. */
export interface Guidance {
	order: number;
	connectedWork?: string;
	reviewComment?: string;
	reviewRequest?: string;
	commentRemoval?: string;
	reviewScope?: string;
	teamQuestions?: string;
	answerContext?: string;
	privacy?: string;
	submittedWork?: string;
	goal?: string;
}

const guides = Object.values(
	import.meta.glob<Guidance>("../../integrations/*/guidance.ts", {
		eager: true,
		import: "guidance",
	}),
).sort((a, b) => a.order - b.order);

export const connectedWork = andList.format(
	guides.map((guide) => guide.connectedWork).filter(hasText),
);
export const reviewComments = new Intl.ListFormat("en-GB", { type: "disjunction" }).format(
	guides.map((guide) => guide.reviewComment).filter(hasText),
);

export function guidanceFor(
	topic: Exclude<keyof Guidance, "order" | "connectedWork" | "reviewComment">,
) {
	return guides
		.map((guide) => guide[topic])
		.filter(hasText)
		.join(" ");
}
