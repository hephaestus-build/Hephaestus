import { Link } from "@tanstack/react-router";
import type { InputController } from "@ui-sdk/core/input";
import { useState } from "react";

import { useActiveWorkspaceSlug } from "@/app/access/use-active-workspace";
import {
	mainConversationDraftKey,
	useHasDraft,
	writeDraft,
} from "@/areas/mentoring/conversations/composer-drafts";
import { ConversationComposer } from "@/areas/mentoring/conversations/ConversationComposer";
import {
	ConversationMessage,
	type MessageAuthor,
} from "@/areas/mentoring/conversations/ConversationMessage";
import {
	ConversationTimeline,
	type ConversationTimelineState,
	type ThreadActions,
} from "@/areas/mentoring/conversations/ConversationTimeline";
import { ConversationTimelineSkeleton } from "@/areas/mentoring/conversations/ConversationTimelineSkeleton";
import { Greeting } from "@/areas/mentoring/conversations/Greeting";
import { type AskedSubject, chooseSubject } from "@/areas/mentoring/conversations/question-subject";
import { ThreadGone } from "@/areas/mentoring/conversations/ThreadPanel";
import { liveTurnOf } from "@/areas/mentoring/conversations/timeline-rows";
import {
	type ConversationActions,
	useConversationActions,
	useConversationThread,
	useConversationTimeline,
	useMarkConversationRead,
} from "@/areas/mentoring/conversations/use-conversation";
import { RemovableToken } from "@/components/patterns/results/RemovableToken";
import { Marker, MarkerContent } from "@/components/ui/marker";
import { firstNonBlank } from "@/lib/text";
import { useAuth } from "@/runtime/auth/AuthContext";

/**
 * The name of the workspace whose conversation this is, for the AI disclosure. The workspace list is
 * the reader's own, so a workspace it does not hold leaves the name unknown.
 */
function useWorkspaceName(workspaceSlug: string): string | undefined {
	const { workspaces } = useActiveWorkspaceSlug();
	return workspaces.find((workspace) => workspace.workspaceSlug === workspaceSlug)?.displayName;
}

/** Whether the workspace reviews practices, so the welcome claims a review only where one can come. */
function usePracticeReviews(workspaceSlug: string): boolean {
	const { workspaces } = useActiveWorkspaceSlug();
	return (
		workspaces.find((workspace) => workspace.workspaceSlug === workspaceSlug)?.practicesEnabled ??
		false
	);
}

/** Signs the developer's messages with the signed-in account. */
function useDeveloper(): MessageAuthor {
	const { userProfile, username, getUserProfilePictureUrl } = useAuth();
	return {
		name: firstNonBlank(userProfile?.name, username) ?? "You",
		avatarUrl: getUserProfilePictureUrl(),
	};
}

/**
 * The writes the conversation offers: no asking again — Reply in thread, Try again, Retry — while
 * the developer cannot ask Hephaestus.
 */
function offeredActions(actions: ConversationActions, canAsk: boolean) {
	return canAsk ? actions : { ...actions, ask: undefined };
}

/**
 * What stands in for a conversation with no message. Where the developer cannot ask, the notice
 * above the conversation already says why and what to do, so a second empty state under it would
 * only repeat that nothing is there.
 */
function emptyConversation(
	canAsk: boolean,
	onAsk: ((question: string) => void) | undefined,
	workspaceSlug: string,
	practiceReviews: boolean,
) {
	return canAsk ? (
		<Greeting
			onAsk={onAsk}
			practiceReviews={practiceReviews}
			goalsLink={<Link to="/our-work" search={{ chromeWorkspace: workspaceSlug }} />}
		/>
	) : undefined;
}

/** The turn the composer's Stop ends: the live one. */
function stoppableTurn(state: ConversationTimelineState): string | undefined {
	return state.status === "ready" ? liveTurnOf(state.turns)?.id : undefined;
}

/** Who may do what, as the page that shows the conversation decides it. */
interface ConversationAccess {
	room?: string;
	/** A composer to ask in. */
	canAsk: boolean;
}

export interface MainConversationProps extends ConversationAccess {
	workspaceSlug: string;
	livePaused: boolean;
	threadActions: (parentEntryId: string) => ThreadActions;
	/** What the next question is about. It is sent with the question while the developer keeps it. */
	subject?: AskedSubject;
	jumpTo?: string;
	/** The Hephaestus panel was just opened, so its composer takes focus. */
	focusComposer?: boolean;
	/** The palette asked to focus the main composer. */
	focusRequest?: number;
}

export function MainConversation({
	workspaceSlug,
	room,
	canAsk,
	livePaused,
	threadActions,
	subject,
	jumpTo,
	focusComposer = false,
	focusRequest = 0,
}: MainConversationProps) {
	const developer = useDeveloper();
	const workspaceName = useWorkspaceName(workspaceSlug);
	const practiceReviews = usePracticeReviews(workspaceSlug);
	const state = useConversationTimeline(workspaceSlug, room);
	const actions = useConversationActions(workspaceSlug, room);
	// Reading the conversation here, on the conversation page or in the Hephaestus panel, clears the
	// sidebar's unread dot, for answers in its threads too.
	useMarkConversationRead(workspaceSlug, room);
	const stoppable = stoppableTurn(state);
	const draftKey =
		room === undefined
			? mainConversationDraftKey(workspaceSlug)
			: JSON.stringify([workspaceSlug, room]);
	const drafting = useHasDraft(draftKey);
	const [exampleFocusRequest, setExampleFocusRequest] = useState(0);
	const askExample = (question: string) => {
		writeDraft(draftKey, question);
		setExampleFocusRequest((request) => request + 1);
	};
	return (
		<ConversationTimeline
			label="Your conversation"
			workspaceSlug={workspaceSlug}
			workspaceName={workspaceName}
			state={state}
			developer={developer}

			threadActions={threadActions}
			livePaused={livePaused}
			jumpTo={jumpTo}
			actions={offeredActions(actions, canAsk)}
			empty={emptyConversation(
				canAsk,
				drafting ? undefined : askExample,
				workspaceSlug,
				practiceReviews,
			)}
			composer={
				canAsk ? (
					<ConversationComposer
						label="Message Hephaestus"
						placeholder="Message Hephaestus"
						focusOnMount={focusComposer || exampleFocusRequest > 0}
						focusRequest={focusRequest + exampleFocusRequest}
						draftKey={draftKey}
						context={
							subject && (
								<RemovableToken
									label={`About ${subject.label}`}
									removeLabel="Do not ask about this work"
									onRemove={subject.onRemove}
								/>
							)
						}
						onSend={(text) => {
							actions.send(text, { about: subject?.about });
							// A chosen part goes with one question. Open work stays offered.
							chooseSubject(workspaceSlug, undefined);
						}}
						stop={
							stoppable === undefined
								? undefined
								: { label: "Stop answer", onStop: () => actions.onStop(stoppable) }
						}
					/>
				) : undefined
			}
		/>
	);
}

export interface ThreadConversationProps extends ConversationAccess {
	workspaceSlug: string;
	parentEntryId: string;
	livePaused: boolean;
	/** The thread opened to reply in, so its composer takes focus. */
	focusComposer: boolean;
	replyController?: InputController;
	jumpTo?: string;
}

export function ThreadConversation({
	workspaceSlug,
	room,
	parentEntryId,
	canAsk,
	livePaused,
	focusComposer,
	replyController,
	jumpTo,
}: ThreadConversationProps) {
	const developer = useDeveloper();
	const workspaceName = useWorkspaceName(workspaceSlug);
	const thread = useConversationThread(workspaceSlug, parentEntryId, room);
	const actions = useConversationActions(workspaceSlug, room);
	switch (thread.status) {
		case "loading": {
			return <ConversationTimelineSkeleton rows={2} label="Loading the thread…" />;
		}
		case "missing": {
			return <ThreadGone />;
		}
		case "error": {
			return (
				<ConversationTimeline
					label="Thread"
					workspaceSlug={workspaceSlug}
					workspaceName={workspaceName}
					state={thread}
					developer={developer}

					livePaused={livePaused}
				/>
			);
		}
		case "ready": {
			const { parent, timeline } = thread;
			const stoppable = stoppableTurn(timeline);
			const replies = parent.thread?.replyCount ?? 0;
			// The server refuses a reply to a deleted message. Its thread stays to read, rate and delete
			// in, and a running answer keeps Stop on its own line.
			const canAskHere = canAsk && !parent.deleted;
			return (
				<ConversationTimeline
					label="Thread"
					workspaceSlug={workspaceSlug}
					workspaceName={workspaceName}
					state={timeline}
					developer={developer}

					livePaused={livePaused}
					jumpTo={jumpTo}
					lead={
						<div className="flex flex-col gap-4">
							<ConversationMessage
								message={parent}
								subject="Thread starter"
								developer={developer}
								workspaceSlug={workspaceSlug}
							/>
							{replies > 0 && (
								<Marker variant="separator">
									<MarkerContent>{replies === 1 ? "1 reply" : `${replies} replies`}</MarkerContent>
								</Marker>
							)}
						</div>
					}
					actions={offeredActions(actions, canAskHere)}
					composer={
						canAskHere ? (
							<ConversationComposer
								label="Reply in thread"
								placeholder="Reply in thread"
								focusOnMount={focusComposer}
								controller={replyController}
								draftKey={`${workspaceSlug}:thread:${parentEntryId}`}
								onSend={(text) => {
									actions.send(text, { parentEntryId: parent.id });
								}}
								stop={
									stoppable === undefined
										? undefined
										: {
												label: "Stop answer in this thread",
												onStop: () => actions.onStop(stoppable),
											}
								}
							/>
						) : undefined
					}
				/>
			);
		}
	}
}
