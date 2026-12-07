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
import { DeleteConversationAction } from "@/components/conversation/DeleteConversationAction";
import { Greeting } from "@/components/conversation/Greeting";
import { PersonalConversationNotice } from "@/components/conversation/PersonalConversationNotice";
import { ThreadGone } from "@/components/conversation/ThreadPanel";
import { liveTurnOf } from "@/components/conversation/timeline-rows";
import { WeeklyDigestCard } from "@/components/conversation/WeeklyDigestCard";
import type { SupportShareDialogProps } from "@/components/support-share/SupportShareDialog";
import { Marker, MarkerContent } from "@/components/ui/marker";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import {
	type ConversationActions,
	useConversationActions,
	useConversationGate,
	useConversationThread,
	useConversationTimeline,
	useDeleteConversation,
	useMarkConversationRead,
} from "@/hooks/use-conversation";
import { useSupportShare } from "@/hooks/use-support-share";
import { rememberCarriedPage, useCarriedPages } from "@/lib/carried-pages";
import { copyToClipboard } from "@/lib/clipboard";
import {
	mainConversationDraftKey,
	readDraft,
	useHasDraft,
	writeDraft,
} from "@/lib/composer-drafts";
import type { PersonalReadiness } from "@/lib/conversation-availability";
import { type ConversationPlace, workspaceOf, workspacePlace } from "@/lib/conversation-place";
import { problemDetailOf } from "@/lib/problem-detail";
import { firstNonBlank } from "@/lib/text";
import { useAuth } from "@/runtime/auth/AuthContext";

/**
 * The containers of the developer's Hephaestus conversation, shared by the conversation page and the Hephaestus panel:
 * they read the conversation through the hooks and hand the components plain props.
 */

const copy = (text: string) => copyToClipboard(text, "Message copied");

const NOT_DELETED = "We could not delete your conversation. Try again.";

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
function useWorkspace(
	workspaceSlug: string | undefined,
): { slug: string; name?: string } | undefined {
	const { workspaces } = useActiveWorkspaceSlug();
	if (workspaceSlug === undefined) {
		return undefined;
	}
	const name = workspaces.find(
		(workspace) => workspace.workspaceSlug === workspaceSlug,
	)?.displayName;
	return { slug: workspaceSlug, name };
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
	onShareWithSupport: ((turnId: string) => void) | undefined,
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

/**
 * In the person's own place, once the conversation is read, asking that the server does not take yet
 * shows the not-set-up notice where the composer would be. Its history stays to read and delete.
 */
function notAskable(place: ConversationPlace, state: ConversationTimelineState) {
	return place.kind === "personal" && state.status === "ready" ? (
		<PersonalConversationNotice readiness="NOT_SET_UP" />
	) : undefined;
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
	place: ConversationPlace;
	livePaused: boolean;
	/** Threads to open beside the conversation; none in the person's own place. */
	threads?: TimelineThreads;
	/** The page the developer asks from, sent with each message while the chip stays. */
	pageContext?: { label: string; chip: ReactNode };
	/**
	 * The page that a question can carry, on an attachable page while `PAGE_TOOLS` is on (ADR 0170
	 * decision 6): the composer offers **Attach this page**.
	 */
	attachablePage?: { name: string };
	jumpTo?: string;
	/** The turn whose question comes into view once it is loaded, as **Open in app** names it. */
	jumpToTurn?: string;
	/** The Hephaestus panel was just opened, so its composer takes focus. */
	focusComposer?: boolean;
	/** The palette asked to focus the main composer. */
	focusRequest?: number;
}

export function MainConversation({
	place,
	canAsk: pageAllowsAsking,
	livePaused,
	threads,
	pageContext,
	attachablePage,
	jumpTo,
	jumpToTurn,
	focusComposer = false,
	focusRequest = 0,
}: MainConversationProps) {
	const developer = useDeveloper();
	const workspaceSlug = workspaceOf(place);
	const workspace = useWorkspace(workspaceSlug);
	const state = useConversationTimeline(place);
	// The page's own reason, such as the workspace's AI choice, and the server's switch-on gate must
	// both allow asking.
	const gate = useConversationGate(place);
	const canAsk = pageAllowsAsking && gate.canAsk;
	const draftKey = mainConversationDraftKey(place);
	const drafting = useHasDraft(draftKey);
	const [exampleFocusRequest, setExampleFocusRequest] = useState(0);
	// Each question chooses again: the page goes only with the question it was attached to.
	const [attached, setAttached] = useState(false);
	const carriedPages = useCarriedPages();
	// An example question goes into an empty draft, and the composer takes focus. Examples show only
	// while nothing is typed, so one never replaces the developer's words.
	const putInDraft = (text: string) => {
		writeDraft(draftKey, text);
		setExampleFocusRequest((request) => request + 1);
	};
	// In the person's own place, a send refused because their AI is not ready keeps its words: they
	// go back into the composer, before anything typed since, under the reason and its next step.
	const [refusal, setRefusal] = useState<PersonalReadiness>();
	const actions = useConversationActions(
		place,
		place.kind === "personal"
			? {
					onRefused: (readiness, text) => {
						const typed = readDraft(draftKey).trim();
						putInDraft(typed === "" ? text : `${text}\n\n${typed}`);
						setRefusal(readiness);
					},
				}
			: {},
	);
	// Share with support is a workspace's (ADR 0164): the person's own place offers none.
	const support = useSupportShare(workspaceSlug);
	// Reading the conversation here, on the conversation page or in the Hephaestus panel, clears the
	// header button's dot, for answers in its threads too. The person's own place has no read marker.
	useMarkConversationRead(place);
	// Once the conversation is deleted, the empty one shows and its composer takes focus, so the
	// person can ask again at once.
	const [deleting, setDeleting] = useState(false);
	const deletion = useDeleteConversation(place, () => {
		setDeleting(false);
		setRefusal(undefined);
		setExampleFocusRequest((request) => request + 1);
	});
	const hasMessages =
		state.status === "ready" && (state.entries.length > 0 || state.pending.length > 0);
	const stoppable = stoppableTurn(state);
	const question =
		state.status === "ready" && jumpToTurn !== undefined
			? state.entries.find((entry) => entry.kind === "USER" && entry.turnId === jumpToTurn)?.id
			: undefined;
	return (
		<>
			{hasMessages && gate.canDeleteConversation && (
				<div className="flex shrink-0 justify-end px-4 pt-2">
					<DeleteConversationAction
						open={deleting}
						onOpenChange={(open) => {
							deletion.reset();
							setDeleting(open);
						}}
						pending={deletion.isPending}
						failure={deletion.isError ? problemDetailOf(deletion.error, NOT_DELETED) : undefined}
						onConfirm={() => deletion.mutate()}
					/>
				</div>
			)}
			<ConversationTimeline
				label="Your conversation"
				workspace={workspace}
				state={state}
				developer={developer}
				onCopy={copy}
				threads={threads}
				livePaused={livePaused}
				jumpTo={jumpTo ?? question}
				carriedPages={carriedPages}
				actions={offeredActions(actions, canAsk, support?.open)}
				empty={emptyConversation(canAsk, drafting ? undefined : putInDraft)}
				composer={
					canAsk ? (
						<>
							{refusal !== undefined && <PersonalConversationNotice readiness={refusal} />}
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
									setRefusal(undefined);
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
						</>
					) : (
						notAskable(place, state)
					)
				}
			/>
			{support && <LazySupportShareDialog {...support.dialog} />}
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
	const workspace = useWorkspace(workspaceSlug);
	const thread = useConversationThread(workspaceSlug, parentEntryId);
	const actions = useConversationActions(workspacePlace(workspaceSlug));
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
					workspace={workspace}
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
						workspace={workspace}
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
						actions={offeredActions(actions, canAskHere, support?.open)}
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
					{support && <LazySupportShareDialog {...support.dialog} />}
				</>
			);
		}
	}
}
