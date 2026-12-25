import type { WorkspaceOnboarding } from "@/api/types.gen";

type MemberAiChoice = NonNullable<WorkspaceOnboarding["aiChoice"]>;

/**
 * What one workspace has set up within an answer, and the one sentence the setup page places below
 * the cards for it; `sentence` is `undefined` when all of it runs. A page may claim readiness only
 * from the server's word, so an answer the server has no option for counts as set up for neither
 * purpose; No AI needs nothing set up. The wording is the language doc's *not set up here yet*,
 * never *unavailable*, and a partial answer never says the whole choice is missing.
 */
export type WorkspaceCoverage =
	| { level: "covered"; sentence?: undefined }
	| { level: "partial" | "none"; sentence: string };

export function workspaceCoverage(
	data: Pick<WorkspaceOnboarding, "workspaceName" | "aiOptions">,
	choice: MemberAiChoice,
): WorkspaceCoverage {
	if (choice === "NO_AI") {
		return { level: "covered" };
	}
	const option = data.aiOptions.find((entry) => entry.choice === choice);
	const practiceReviews = option?.practiceReviewsReady === true;
	const conversations = option?.conversationReady === true;
	if (!practiceReviews && !conversations) {
		return {
			level: "none",
			sentence: `Practice reviews do not run in ${data.workspaceName} with this choice yet, and no model can answer your questions. Your choice still counts.`,
		};
	}
	if (!conversations) {
		return {
			level: "partial",
			sentence: `Practice reviews run in ${data.workspaceName}. No model can answer your questions with this choice here yet.`,
		};
	}
	if (!practiceReviews) {
		return {
			level: "partial",
			sentence: `Ask Hephaestus works in ${data.workspaceName} with this choice. Practice reviews do not run with it here yet.`,
		};
	}
	return { level: "covered" };
}
