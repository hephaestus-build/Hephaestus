import { Link } from "@tanstack/react-router";
import type { ReactNode } from "react";

import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { memberAiChoiceTitle } from "@/components/practice-vocabulary/data-handling-defs";
import { buttonVariants } from "@/components/ui/button";
import {
	Empty,
	EmptyContent,
	EmptyDescription,
	EmptyHeader,
	EmptyMedia,
} from "@/components/ui/empty";
import type { ConversationNotice } from "@/lib/conversation-availability";
import { hasText } from "@/lib/text";

export interface WorkspaceConversationNoticeProps {
	workspaceSlug: string;
	/** The page to come back to after changing the choice; the route reads `useLocation().href`. */
	returnTo: string;
	/** Produced by `conversationNotice`, so `unavailable` always arrives with the saved choice. */
	notice: ConversationNotice;
	/** A workspace admin gets the way to the setting that is missing. */
	isAdmin: boolean;
}

/** The sentences for one notice, with the `unavailable` choice named by its card title. */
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
		cta: "Change your AI choice",
	},
	"not-set-up": {
		title: "Ask Hephaestus is not set up in this workspace yet",
		description: "Ask a workspace admin to set up a conversation model under AI models.",
		admin: "Choose a conversation model for this workspace under AI models.",
	},
	erased: {
		title: "Hephaestus cannot reply to you",
		description:
			"Your personal data was erased. If you have questions, contact the person responsible for privacy on this server.",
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
		cta?: string;
	}
>;

function noticeCopy(
	notice: ConversationNotice,
	isAdmin: boolean,
): {
	title: string;
	description: ReactNode;
	cta?: string;
	/** The model that is missing is set under AI models. */
	needsModel?: boolean;
} {
	if (notice.reason === "unavailable") {
		const { title, cta, description, admin } = CONVERSATION_NOTICE_COPY.unavailable;
		return {
			title,
			cta,
			needsModel: true,
			description: (
				<>
					{description.before}
					<em>{memberAiChoiceTitle(notice.choice)}</em>
					{isAdmin ? admin : description.after}
				</>
			),
		};
	}
	if (notice.reason === "not-set-up") {
		const { title, description, admin } = CONVERSATION_NOTICE_COPY["not-set-up"];
		return { title, description: isAdmin ? admin : description, needsModel: true };
	}
	return CONVERSATION_NOTICE_COPY[notice.reason];
}

/**
 * Why Hephaestus is not answering, in Hephaestus's own place. The title is a real `h1` rather than
 * `EmptyTitle` (a `div`): this is the only heading on the fullscreen conversation route.
 */
export function WorkspaceConversationNotice({
	workspaceSlug,
	returnTo,
	notice,
	isAdmin,
}: WorkspaceConversationNoticeProps) {
	const copy = noticeCopy(notice, isAdmin);
	const setUpModel = isAdmin && copy.needsModel === true;
	return (
		<Empty>
			<EmptyHeader>
				<EmptyMedia>
					<HephaestusMark size={64} />
				</EmptyMedia>
				<h1 className="text-sm font-medium tracking-tight">{copy.title}</h1>
				<EmptyDescription>{copy.description}</EmptyDescription>
			</EmptyHeader>
			{(setUpModel || hasText(copy.cta)) && (
				<EmptyContent>
					{setUpModel && (
						<Link
							to="/w/$workspaceSlug/admin/models"
							params={{ workspaceSlug }}
							className={buttonVariants()}
						>
							Open AI models
						</Link>
					)}
					{hasText(copy.cta) && (
						<Link
							to="/w/$workspaceSlug/onboarding"
							params={{ workspaceSlug }}
							search={{ returnTo }}
							className={buttonVariants({ variant: setUpModel ? "outline" : "default" })}
						>
							{copy.cta}
						</Link>
					)}
				</EmptyContent>
			)}
		</Empty>
	);
}
