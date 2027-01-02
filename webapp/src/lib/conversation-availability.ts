import type { WorkspaceOnboarding } from "@/api/types.gen";

type MemberAiChoice = NonNullable<WorkspaceOnboarding["aiChoice"]>;

/**
 * Why Hephaestus will not answer, as the server decides it (`WorkspaceOnboarding.conversationRefusal`).
 * `unavailable` carries the saved choice so the view can name it from the registry; the words for a
 * choice live with its icon, and this layer holds no view vocabulary. `not-set-up` is the same
 * refusal for a member who has made no choice. `not-now` is the same refusal while the saved choice has
 * a conversation model: something else on the server keeps Hephaestus from answering.
 */
export type ConversationNotice =
	| { reason: "no-ai" }
	| { reason: "choice-required" }
	| { reason: "erased" }
	| { reason: "paused" }
	| { reason: "off" }
	| { reason: "not-set-up" }
	| { reason: "not-now" }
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
		case "PAUSED": {
			return { reason: "paused" };
		}
		case "OFF": {
			return { reason: "off" };
		}
		case "UNAVAILABLE": {
			const { aiChoice, aiOptions } = preference;
			if (aiChoice === undefined) {
				return { reason: "not-set-up" };
			}
			return aiOptions.some((option) => option.choice === aiChoice && option.conversationReady)
				? { reason: "not-now" }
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
			"You chose No AI for all your workspaces. Hephaestus will not start new practice reviews of your work or answer new questions. You can still read past feedback and conversations.",
		withoutReviews:
			"You chose No AI for all your workspaces. Hephaestus will not answer new questions. You can still read past conversations. Practice reviews are off in this workspace, so Mentoring has no Feedback tab here.",
		cta: "Change your AI choice",
	},
	"not-set-up": {
		title: "Ask Hephaestus is not set up in this workspace yet",
		description: "Ask a workspace admin to set up a conversation model under AI models.",
		admin: "Choose a conversation model for this workspace under AI models.",
	},
	"not-now": {
		title: "Hephaestus cannot answer right now",
		description: "Ask again later. If this does not change, tell a workspace admin.",
	},
	erased: {
		title: "Hephaestus cannot reply to you",
		description:
			"Your personal data was erased. If you have questions, contact the person responsible for privacy on this server.",
	},
	paused: {
		title: "Hephaestus is paused",
		description: "The server is recovering. Ask again later.",
	},
	off: {
		title: "Private conversations are off",
		description:
			"An admin turned them off for this workspace or for the organization. You can still read, export and delete earlier conversations.",
	},
	"choice-required": {
		title: "Choose which AI may answer your questions",
		description: "Your choice applies to all your workspaces.",
		cta: "Make your AI choice",
	},
	unavailable: {
		title: "Ask Hephaestus is not set up for your AI choice yet",
		description: {
			before: "No conversation model is set up for ",
			after:
				" in this workspace. Hephaestus keeps your choice. You can change it or ask a workspace admin to set up a model.",
		},
		admin:
			" in this workspace. Hephaestus keeps your choice. You can change it, or choose a model for it under AI models.",
		cta: "Change your AI choice",
	},
} satisfies Record<
	ConversationNotice["reason"],
	{
		title: string;
		description: string | { before: string; after: string };
		/** For a workspace admin, who sets the model up instead of asking for it. */
		admin?: string;
		/** Where practice reviews are off, and Mentoring has no Feedback tab to go to. */
		withoutReviews?: string;
		cta?: string;
	}
>;
