import type { WorkspaceOnboarding } from "@tumaet/hephaestus-sdk/generated/types.gen";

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

/**
 * The notice per reason; a reason the member cannot change has no `cta`. `unavailable` is true
 * only about Hephaestus — practice reviews may still be ready — so its sentence names no reviews. Its description is two halves around the
 * saved choice's card title, which the view emphasises so that a title with a comma in it still
 * reads as one noun.
 */
export const CONVERSATION_NOTICE_COPY = {
	"no-ai": {
		title: "Ask Hephaestus is off for you",
		description:
			"You chose No AI. There are no new practice reviews about you and no new conversations with Hephaestus in any workspace. Your membership, earlier feedback and past conversations stay.",
		cta: "Change your AI choice",
	},
	"not-set-up": {
		title: "Ask Hephaestus is not set up in this workspace yet",
		description:
			"No conversation model is ready for you here. Ask a workspace owner to set one up under AI models.",
	},
	erased: {
		title: "Hephaestus cannot reply to you",
		description:
			"Your personal data was erased, so Hephaestus does not answer you here. Contact your instance’s privacy contact if you have questions.",
	},
	"choice-required": {
		title: "Choose which AI may handle your work",
		description:
			"Until you choose, there are no practice reviews about you and no conversation answers in this workspace. You answer once, for all your workspaces.",
		cta: "Make your AI choice",
	},
	unavailable: {
		title: "Ask Hephaestus is not set up for your AI choice yet",
		description: {
			before: "No conversation model is set up for ",
			after: " yet. Nothing switches you elsewhere. Ask a workspace owner, or change your choice.",
		},
		cta: "Change your AI choice",
	},
} satisfies Record<
	ConversationNotice["reason"],
	{ title: string; description: string | { before: string; after: string }; cta?: string }
>;
