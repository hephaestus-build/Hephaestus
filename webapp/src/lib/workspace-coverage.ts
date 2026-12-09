import type { WorkspaceOnboarding } from "@tumaet/hephaestus-sdk/generated/types.gen";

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
			sentence: `${data.workspaceName} has nothing set up for this choice yet. You get no AI here until a workspace owner adds a model that fits. Your choice still counts.`,
		};
	}
	if (!conversations) {
		return {
			level: "partial",
			sentence: `Practice reviews run in ${data.workspaceName} for this choice. Ask Hephaestus is not set up here yet.`,
		};
	}
	if (!practiceReviews) {
		return {
			level: "partial",
			sentence: `Ask Hephaestus works in ${data.workspaceName} for this choice. Practice reviews are not set up here yet.`,
		};
	}
	return { level: "covered" };
}
