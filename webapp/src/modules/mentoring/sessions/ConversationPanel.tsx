import { keepFocus } from "@ui-sdk/core";
import { ArrowLeftIcon, SquareArrowOutUpRight, X } from "lucide-react";
import { type ReactNode, type RefObject, useEffect, useRef } from "react";

import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	Drawer,
	DrawerBody,
	DrawerClose,
	DrawerContent,
	DrawerDescription,
	DrawerHeader,
	DrawerTitle,
} from "@/components/ui/drawer";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";

export interface ConversationPanelProps {
	/** The conversation, or the thread pushed over it. */
	children: ReactNode;
	/** Opens what the panel shows on the conversation page, the open thread included. */
	onOpenInConversation: () => void;
	/** Search opens the panel with the question in the draft. */
	open: boolean;
	/** The search result disappears before the drawer opens. Return to the search button. */
	returnFocus?: RefObject<HTMLElement | null>;
	onOpenChange: (open: boolean) => void;
	/** Set while a thread is pushed over the conversation. Escape then goes back, not out. */
	thread?: {
		onBack: () => void;
		opener?: RefObject<HTMLElement | null>;
		/** Moves focus to the title, for a thread opened to read rather than to reply in. */
		focusTitle: boolean;
	};
}

/**
 * Ask about the current page from search. The conversation stays in one drawer.
 * A thread replaces the conversation until Back or Escape returns to it.
 */
export function ConversationPanel({
	children,
	onOpenInConversation,
	thread,
	returnFocus,
	open,
	onOpenChange,
}: ConversationPanelProps) {
	const titleRef = useRef<HTMLHeadingElement>(null);
	const focusTitle = thread?.focusTitle === true;
	const threadOpener = thread?.opener;
	const inThread = thread !== undefined;
	const returnTo = useRef<RefObject<HTMLElement | null> | undefined>(undefined);
	useEffect(() => {
		const opener = returnTo.current;
		returnTo.current = threadOpener;
		if (!open) {
			return;
		}
		if (focusTitle) {
			keepFocus(() => titleRef.current ?? undefined);
		} else if (!inThread && opener) {
			// Retry can replace the original summary. Keep the reader in the conversation.
			keepFocus(() =>
				opener.current?.isConnected === true ? opener.current : (titleRef.current ?? undefined),
			);
		}
	}, [focusTitle, open, threadOpener, inThread]);
	return (
		<Drawer
			swipeDirection="right"
			open={open}
			onOpenChange={(next, details) => {
				// One level per Escape, as a stack of detail drawers closes: out of a pushed thread to
				// the conversation first, and only then out of the panel.
				if (!next && thread && details.reason === "escape-key") {
					details.cancel();
					thread.onBack();
					return;
				}
				onOpenChange(next);
			}}
		>
			<DrawerContent size="panel" finalFocus={() => returnFocus?.current}>
				<DrawerHeader className="flex-row items-center justify-between gap-3 px-4 py-2">
					<div className="flex min-w-0 items-center gap-2">
						{thread && (
							<Button
								variant="ghost"
								size="icon"
								aria-label="Back to the conversation"
								onClick={thread.onBack}
							>
								<ArrowLeftIcon />
							</Button>
						)}
						{/* Back removes the focused thread title so the summary can recover focus. */}
						<DrawerTitle
							key={thread ? "thread" : "conversation"}
							ref={titleRef}
							tabIndex={-1}
							className="flex items-center gap-2"
						>
							{thread ? (
								"Thread"
							) : (
								<>
									<HephaestusMark size={24} />
									Ask Hephaestus <Badge variant="muted">AI</Badge>
								</>
							)}
						</DrawerTitle>
					</div>
					<DrawerDescription className="sr-only">
						Your conversation, the same as on the Conversation tab of Mentoring.
					</DrawerDescription>
					<div className="flex items-center gap-1">
						<Tooltip>
							<TooltipTrigger
								render={
									<Button
										variant="outline"
										size="icon"
										onClick={onOpenInConversation}
										aria-label="Open full page"
									/>
								}
							>
								<SquareArrowOutUpRight />
							</TooltipTrigger>
							<TooltipContent>Open full page</TooltipContent>
						</Tooltip>
						<Tooltip>
							<TooltipTrigger
								render={
									<DrawerClose
										render={
											<Button variant="outline" size="icon" aria-label="Close Ask Hephaestus" />
										}
									/>
								}
							>
								<X />
							</TooltipTrigger>
							<TooltipContent>Close</TooltipContent>
						</Tooltip>
					</div>
				</DrawerHeader>
				{/* Not a tab stop of its own: the conversation inside is the scroll region, and it is one. */}
				<DrawerBody className="flex flex-col p-0" tabIndex={-1}>
					{children}
				</DrawerBody>
			</DrawerContent>
		</Drawer>
	);
}
