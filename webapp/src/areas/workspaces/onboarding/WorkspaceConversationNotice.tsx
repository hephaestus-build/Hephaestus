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
import { CONVERSATION_NOTICE_COPY, type ConversationNotice } from "@/lib/conversation-availability";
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
