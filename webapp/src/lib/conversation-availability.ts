import type { WorkspaceOnboarding } from "@/api/types.gen";
import { isRecord } from "@/lib/is-record";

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

/**
 * Why Hephaestus will not answer in the person's own place yet, as the personal AI readiness names
 * it (`GET /user/personal-ai`). A refusal at send names the same cause, so both say it in the same
 * words and offer the same next step.
 */
export type PersonalReadiness = "CHOOSE_AI" | "CONFIRM_SCOPE" | "AI_OFF" | "NOT_SET_UP";

const REFUSAL_READINESS: Record<string, PersonalReadiness> = {
	"conversation.refused.choice-required": "CHOOSE_AI",
	"conversation.refused.confirm-scope": "CONFIRM_SCOPE",
	"conversation.refused.no-ai": "AI_OFF",
	"conversation.refused.not-set-up": "NOT_SET_UP",
};

/** The readiness a refused send names, from its `label.code`; none for any other failure. */
export function refusalReadiness(error: unknown): PersonalReadiness | undefined {
	if (!isRecord(error) || !isRecord(error.label) || typeof error.label.code !== "string") {
		return undefined;
	}
	return Object.hasOwn(REFUSAL_READINESS, error.label.code)
		? REFUSAL_READINESS[error.label.code]
		: undefined;
}

/**
 * The notice per readiness. A cause the person can change links to their AI choice in Settings; one
 * only the instance operator can change has no `cta`.
 */
export const PERSONAL_READINESS_COPY = {
	CHOOSE_AI: {
		title: "Choose which AI may handle your work",
		description:
			"Hephaestus answers your own questions once you choose. You answer once, for your whole account.",
		cta: "Make your AI choice",
	},
	CONFIRM_SCOPE: {
		title: "Confirm your AI choice for your own questions",
		description:
			"You made your AI choice for work in a workspace. Confirm it for the questions you ask here, or choose again.",
		cta: "Review your AI choice",
	},
	AI_OFF: {
		title: "Ask Hephaestus is off for you",
		description:
			"You chose No AI, so Hephaestus does not answer your questions. Your goal and your past conversations stay.",
		cta: "Change your AI choice",
	},
	NOT_SET_UP: {
		title: "Ask Hephaestus is not set up for your own questions yet",
		description:
			"No AI model is ready for questions outside a workspace. Ask your instance operator to set one up.",
	},
} satisfies Record<PersonalReadiness, { title: string; description: string; cta?: string }>;
