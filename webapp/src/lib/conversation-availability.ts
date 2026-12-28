import type { WorkspaceOnboarding } from "@/api/types.gen";

type MemberAiChoice = NonNullable<WorkspaceOnboarding["aiChoice"]>;

/**
 * Why Hephaestus will not answer, as the server decides it (`WorkspaceOnboarding.conversationRefusal`).
 * `unavailable` carries the saved choice so the view can name it from the registry; the words for a
 * choice live with its icon, and this layer holds no view vocabulary. `not-set-up` is the same
 * refusal for a member who has made no choice.
 */
export type ConversationNotice =
	| { reason: "no-ai" }
	| { reason: "choice-required" }
	| { reason: "erased" }
	| { reason: "not-set-up" }
	| { reason: "unavailable"; choice: MemberAiChoice };

/** Why Hephaestus will not answer this member here, if it will not: the server's refusal, in the view's terms. */
export function conversationNotice(
	preference: WorkspaceOnboarding,
): ConversationNotice | undefined {
	switch (preference.conversationRefusal) {
		case undefined: {
			return undefined;
		}
		case "NO_AI": {
			return { reason: "no-ai" };
		}
		case "CHOICE_REQUIRED": {
			return { reason: "choice-required" };
		}
		case "PERSON_ERASED": {
			return { reason: "erased" };
		}
		case "UNAVAILABLE": {
			const { aiChoice } = preference;
			return aiChoice === undefined
				? { reason: "not-set-up" }
				: { reason: "unavailable", choice: aiChoice };
		}
	}
}

/**
 * Nothing the member can change brings Hephaestus here, so the navigation does not offer it: their data
 * was erased, or Hephaestus is unavailable to them and no AI choice has a conversation model ready either.
 */
export function isConversationOutOfReach(preference: WorkspaceOnboarding): boolean {
	const { conversationRefusal } = preference;
	return (
		conversationRefusal === "PERSON_ERASED" ||
		(conversationRefusal === "UNAVAILABLE" &&
			!preference.aiOptions.some((option) => option.conversationReady))
	);
}
