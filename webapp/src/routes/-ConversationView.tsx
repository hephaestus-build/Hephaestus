import { lazy, type ReactNode, Suspense, useState } from "react";

import { ConversationComposer } from "@/components/conversation/ConversationComposer";
import {
	ConversationMessage,
	type MessageAuthor,
} from "@/components/conversation/ConversationMessage";
import {
	ConversationTimeline,
	type ConversationTimelineState,
	type TimelineThreads,
} from "@/components/conversation/ConversationTimeline";
import { ConversationTimelineSkeleton } from "@/components/conversation/ConversationTimelineSkeleton";
import { Greeting } from "@/components/conversation/Greeting";
import { ThreadGone } from "@/components/conversation/ThreadPanel";
import { liveTurnOf } from "@/components/conversation/timeline-rows";
import { WeeklyDigestCard } from "@/components/conversation/WeeklyDigestCard";
import type { SupportShareDialogProps } from "@/components/support-share/SupportShareDialog";
import { Marker, MarkerContent } from "@/components/ui/marker";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import {
	type ConversationActions,
	useConversationActions,
	useConversationThread,
	useConversationTimeline,
	useMarkConversationRead,
} from "@/hooks/use-conversation";
import { useSupportShare } from "@/hooks/use-support-share";
import { rememberCarriedPage, useCarriedPages } from "@/lib/carried-pages";
import { copyToClipboard } from "@/lib/clipboard";
import { mainConversationDraftKey, useHasDraft, writeDraft } from "@/lib/composer-drafts";
import { hadUsefulInteraction } from "@/lib/first-agreement";
import { firstNonBlank } from "@/lib/text";
import { useAuth } from "@/runtime/auth/AuthContext";

/**
 * The containers of the developer's Hephaestus conversation, shared by the conversation page and the Hephaestus panel:
 * they read the conversation through the hooks and hand the components plain props.
 */

const copy = (text: string) => copyToClipboard(text, "Message copied");

// A person shares a question with support rarely, so the dialog's code loads on its first open, not with the
// conversation.
const SupportShareDialog = lazy(async () => {
	const { SupportShareDialog: dialog } =
		await import("@/components/support-share/SupportShareDialog");
	return { default: dialog };
});

// **Attach this page** shows only while `PAGE_TOOLS` is on, so its toggle's code loads with the first
// page that offers it, not with every conversation.
const AttachPageToggle = lazy(async () => {
	const { AttachPageToggle: toggle } = await import("@/components/conversation/AttachPageToggle");
	return { default: toggle };
});

// The first agreement card shows once for each person, after a Helpful answer, so its reads and its code
// load then, not with every conversation.
const FirstAgreementOfferContainer = lazy(async () => import("./-FirstAgreementOfferContainer"));

function LazySupportShareDialog(props: SupportShareDialogProps) {
	return props.open ? (
		<Suspense fallback={null}>
			<SupportShareDialog {...props} />
		</Suspense>
	) : null;
}

/**
 * The name of the workspace whose conversation this is, for the AI disclosure. The workspace list is
 * the reader's own, so a workspace it does not hold leaves the name unknown.
 */
function useWorkspaceName(workspaceSlug: string): string | undefined {
	const { workspaces } = useActiveWorkspaceSlug();
	return workspaces.find((workspace) => workspace.workspaceSlug === workspaceSlug)?.displayName;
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
 * the developer cannot ask Hephaestus. A question already asked can always be shared with support.
 */
function offeredActions(
	actions: ConversationActions,
	canAsk: boolean,
	onShareWithSupport: (turnId: string) => void,
) {
	return canAsk
		? { ...actions, onShareWithSupport }
		: { ...actions, ask: undefined, onShareWithSupport };
}

/**
 * What stands in for a conversation with no message. Where the developer cannot ask, the notice
 * above the conversation already says why and what to do, so a second empty state under it would
 * only repeat that nothing is there.
 */
function emptyConversation(canAsk: boolean, onAsk: ((question: string) => void) | undefined) {
	return canAsk ? <Greeting onAsk={onAsk} /> : undefined;
}

/** The turn the composer's Stop ends: the live one. */
function stoppableTurn(state: ConversationTimelineState): string | undefined {
	return state.status === "ready" ? liveTurnOf(state.turns)?.id : undefined;
}

/** Who may do what, as the page that shows the conversation decides it. */
interface ConversationAccess {
	/** A composer to ask in. */
	canAsk: boolean;
}

export interface MainConversationProps extends ConversationAccess {
	workspaceSlug: string;
	livePaused: boolean;
	threads: TimelineThreads;
	/** The page the developer asks from, sent with each message while the chip stays. */
	pageContext?: { label: string; chip: ReactNode };
	/**
	 * The page that a question can carry, on an attachable page while `PAGE_TOOLS` is on (ADR 0170
	 * decision 6): the composer offers **Attach this page**.
	 */
	attachablePage?: { name: string };
	jumpTo?: string;
	/** The Hephaestus panel was just opened, so its composer takes focus. */
	focusComposer?: boolean;
	/** The palette asked to focus the main composer. */
	focusRequest?: number;
}

export function MainConversation({
	workspaceSlug,
	canAsk,
	livePaused,
	threads,
	pageContext,
	attachablePage,
	jumpTo,
	focusComposer = false,
	focusRequest = 0,
}: MainConversationProps) {
	const developer = useDeveloper();
	const workspaceName = useWorkspaceName(workspaceSlug);
	const state = useConversationTimeline(workspaceSlug);
	const actions = useConversationActions(workspaceSlug);
	const support = useSupportShare(workspaceSlug);
	// Reading the conversation here, on the conversation page or in the Hephaestus panel, clears the
	// header button's dot, for answers in its threads too.
	useMarkConversationRead(workspaceSlug);
	const stoppable = stoppableTurn(state);
	const offersFirstAgreement =
		canAsk && state.status === "ready" && hadUsefulInteraction(state.entries);
	const draftKey = mainConversationDraftKey(workspaceSlug);
	const drafting = useHasDraft(draftKey);
	const [exampleFocusRequest, setExampleFocusRequest] = useState(0);
	// Each question chooses again: the page goes only with the question it was attached to.
	const [attached, setAttached] = useState(false);
	const carriedPages = useCarriedPages();
	const askExample = (question: string) => {
		writeDraft(draftKey, question);
		setExampleFocusRequest((request) => request + 1);
	};
	return (
		<>
			<ConversationTimeline
				label="Your conversation"
				workspaceSlug={workspaceSlug}
				workspaceName={workspaceName}
				state={state}
				developer={developer}
				onCopy={copy}
				threads={threads}
				livePaused={livePaused}
				jumpTo={jumpTo}
				carriedPages={carriedPages}
				actions={offeredActions(actions, canAsk, support.open)}
				empty={emptyConversation(canAsk, drafting ? undefined : askExample)}
				trail={
					offersFirstAgreement ? (
						<Suspense fallback={null}>
							<FirstAgreementOfferContainer />
						</Suspense>
					) : undefined
				}
				composer={
					canAsk ? (
						<ConversationComposer
							label="Message Hephaestus"
							placeholder="Message Hephaestus"
							focusOnMount={focusComposer || exampleFocusRequest > 0}
							focusRequest={focusRequest + exampleFocusRequest}
							draftKey={draftKey}
							context={
								attachablePage ? (
									<div className="flex min-w-0 flex-wrap items-center gap-1 *:min-w-0">
										{pageContext?.chip}
										<Suspense fallback={null}>
											<AttachPageToggle attached={attached} onAttachedChange={setAttached} />
										</Suspense>
									</div>
								) : (
									pageContext?.chip
								)
							}
							onSend={(text) => {
								const requestId = actions.send(text, { pageContext: pageContext?.label });
								// The page snapshot goes with the question once the model side reads it.
								if (attachablePage && attached) {
									rememberCarriedPage(requestId, attachablePage.name);
									setAttached(false);
								}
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
			<LazySupportShareDialog {...support.dialog} />
		</>
	);
}

export interface ThreadConversationProps extends ConversationAccess {
	workspaceSlug: string;
	parentEntryId: string;
	livePaused: boolean;
	/** The thread opened to reply in, so its composer takes focus. */
	focusComposer: boolean;
	jumpTo?: string;
}

export function ThreadConversation({
	workspaceSlug,
	parentEntryId,
	canAsk,
	livePaused,
	focusComposer,
	jumpTo,
}: ThreadConversationProps) {
	const developer = useDeveloper();
	const workspaceName = useWorkspaceName(workspaceSlug);
	const thread = useConversationThread(workspaceSlug, parentEntryId);
	const actions = useConversationActions(workspaceSlug);
	const support = useSupportShare(workspaceSlug);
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
					onCopy={copy}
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
				<>
					<ConversationTimeline
						label="Thread"
						workspaceSlug={workspaceSlug}
						workspaceName={workspaceName}
						state={timeline}
						developer={developer}
						onCopy={copy}
						livePaused={livePaused}
						jumpTo={jumpTo}
						lead={
							<div className="flex flex-col gap-4">
								<ConversationMessage
									message={parent}
									developer={developer}
									workspaceSlug={workspaceSlug}
								>
									{parent.kind === "DIGEST" && !parent.deleted && (
										<WeeklyDigestCard digest={parent.digest} workspaceSlug={workspaceSlug} />
									)}
								</ConversationMessage>
								{replies > 0 && (
									<Marker variant="separator">
										<MarkerContent>
											{replies === 1 ? "1 reply" : `${replies} replies`}
										</MarkerContent>
									</Marker>
								)}
							</div>
						}
						actions={offeredActions(actions, canAskHere, support.open)}
						composer={
							canAskHere ? (
								<ConversationComposer
									label="Reply in thread"
									placeholder="Reply in thread"
									focusOnMount={focusComposer}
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
					<LazySupportShareDialog {...support.dialog} />
				</>
			);
		}
	}
}
