import { CatchBoundary, useMatches, useNavigate } from "@tanstack/react-router";
import { cn } from "cn";
import { type RefObject, useEffect, useRef, useState } from "react";

import { ConversationPanel } from "@/areas/mentor/conversation/ConversationPanel";
import type { ThreadFocus } from "@/areas/mentor/conversation/ConversationTimeline";
import { useConversationLive } from "@/areas/mentor/hooks/use-conversation-live";
import { ModelLinkHostsContext } from "@/components/patterns/content/model-links";
import { RemovableToken } from "@/components/patterns/results/RemovableToken";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { isRecord } from "@/lib/is-record";
import { withoutAppName } from "@/lib/page-title";
import { hasText } from "@/lib/text";

import { showConversationUnavailable } from "./-conversation-unavailable";
import { MainConversation, ThreadConversation } from "./-ConversationView";

const NO_HOSTS: readonly string[] = [];

interface GlobalConversationPanelProps {
	returnFocus: RefObject<HTMLElement | null>;
	workspaceSlug: string;
	/** A typed question returns to the main conversation. An empty request resumes the open thread. */
	request?: { draft: boolean; feedback?: { label: string; id: string } };
	onClose: () => void;
}

export default function GlobalConversationPanel({
	returnFocus,
	workspaceSlug,
	request,
	onClose,
}: GlobalConversationPanelProps) {
	const { workspaces } = useActiveWorkspaceSlug();
	const linkHosts = workspaces.find(
		(workspace) => workspace.workspaceSlug === workspaceSlug,
	)?.linkHosts;
	// The draft, thread and page-sharing choice must survive a failed render.
	const [failed, setFailed] = useState(false);
	const [retried, setRetried] = useState(false);
	useEffect(() => {
		if (!failed) {
			return;
		}
		return showConversationUnavailable(
			retried
				? { again: true }
				: {
						again: false,
						retry: () => {
							setRetried(true);
							setFailed(false);
						},
					},
		);
	}, [failed, retried]);
	const navigate = useNavigate();
	// A new answer updates the sidebar while the panel is closed.
	const livePaused = useConversationLive(workspaceSlug);
	const [thread, setThread] = useState<PanelThread>();
	// The control that opened the thread, which Back gives focus back to.
	const opener = useRef<HTMLElement>(null);
	const [pageContextRemoved, setPageContextRemoved] = useState(false);
	const [previous, setPrevious] = useState(request);
	const [focusRequest, setFocusRequest] = useState(0);
	if (request !== previous) {
		setPrevious(request);
		setFailed(false);
		setRetried(false);
		if (request?.draft === true) {
			setThread(undefined);
			setFocusRequest((count) => count + 1);
		} else if (!request) {
			setPageContextRemoved(false);
			if (thread?.focus) {
				setThread({ parentEntryId: thread.parentEntryId });
			}
		}
	}
	return (
		<CatchBoundary
			key={retried ? "retry" : "first"}
			getResetKey={() => request}
			onCatch={() => setFailed(true)}
			errorComponent={ConversationPanelFailed}
		>
			<ModelLinkHostsContext value={linkHosts ?? NO_HOSTS}>
				<ConversationPanel
					returnFocus={returnFocus}
					open={request !== undefined}
					onOpenChange={(next) => {
						if (!next) {
							onClose();
						}
					}}
					onOpenInConversation={() => {
						void navigate({
							to: "/w/$workspaceSlug/conversation",
							params: { workspaceSlug },
							search: thread ? { thread: thread.parentEntryId } : {},
							state: { feedbackDiscussion: request?.feedback },
						});
					}}
					thread={
						thread && {
							focusTitle: thread.focus === "heading",
							opener,
							onBack: () => {
								setThread(undefined);
							},
						}
					}
				>
					<ConversationPanelBody
						workspaceSlug={workspaceSlug}
						feedbackLabel={request?.feedback?.label}
						focusComposer={request?.draft === true}
						focusRequest={focusRequest}
						livePaused={livePaused}
						thread={thread}
						onRemovePageContext={pageContextRemoved ? undefined : () => setPageContextRemoved(true)}
						onOpenThread={(parentEntryId, focus) => {
							opener.current =
								document.activeElement instanceof HTMLElement ? document.activeElement : null;
							setThread({ parentEntryId, focus });
						}}
					/>
				</ConversationPanel>
			</ModelLinkHostsContext>
		</CatchBoundary>
	);
}

function ConversationPanelFailed() {
	return null;
}

function titleOf(meta: unknown): string | undefined {
	if (!Array.isArray(meta)) {
		return undefined;
	}
	const title = meta.find(
		(tag): tag is { title: string } => isRecord(tag) && typeof tag.title === "string",
	)?.title;
	return title === undefined ? undefined : withoutAppName(title);
}

/** The open page as its title names it, such as "Practice profile", for Hephaestus to know where it is asked. */
function usePageName(): string | undefined {
	return useMatches({
		select: (matches) =>
			matches
				.map(({ meta }) => titleOf(meta))
				.reverse()
				.find(hasText),
	});
}

interface PanelThread {
	parentEntryId: string;
	focus?: ThreadFocus;
}

/** Mounted only while the panel is open. */
function ConversationPanelBody({
	workspaceSlug,
	feedbackLabel,
	focusComposer,
	focusRequest,
	livePaused,
	thread,
	onRemovePageContext,
	onOpenThread,
}: {
	workspaceSlug: string;
	feedbackLabel?: string;
	/** Focus the composer on a touch screen too. */
	focusComposer: boolean;
	focusRequest: number;
	livePaused: boolean;
	thread: PanelThread | undefined;
	onRemovePageContext: (() => void) | undefined;
	onOpenThread: (parentEntryId: string, focus: ThreadFocus) => void;
}) {
	const pageName = usePageName();
	const contextLabel = feedbackLabel ?? pageName;
	const pageContext =
		hasText(contextLabel) && onRemovePageContext !== undefined
			? {
					label: contextLabel,
					chip: (
						<RemovableToken
							label={hasText(feedbackLabel) ? `About ${contextLabel}` : `From ${contextLabel}`}
							removeLabel="Do not send this page with your message"
							onRemove={onRemovePageContext}
						/>
					),
				}
			: undefined;

	return (
		<div className="grid min-h-0 flex-1 grid-cols-1 grid-rows-1">
			{/* Hidden, not unmounted, under an open thread: Back finds the reader's place and focus as they left them. */}
			<div
				className={cn("col-start-1 row-start-1 flex min-h-0 flex-col", thread && "invisible")}
				inert={thread !== undefined}
			>
				<MainConversation
					workspaceSlug={workspaceSlug}
					canAsk
					livePaused={livePaused}
					// Not on a touch screen, where focusing the field raises the keyboard over the answer the
					// developer opened the panel to read. Reply in thread still focuses its composer there.
					focusComposer={focusComposer || window.matchMedia("(pointer: fine)").matches}
					focusRequest={focusRequest}
					threadActions={(id) => ({
						onRead: () => onOpenThread(id, "heading"),
						onReply: () => onOpenThread(id, "composer"),
					})}
					pageContext={pageContext}
				/>
			</div>
			{thread && (
				<div className="col-start-1 row-start-1 flex min-h-0 flex-col bg-background">
					<ThreadConversation
						key={thread.parentEntryId}
						workspaceSlug={workspaceSlug}
						parentEntryId={thread.parentEntryId}
						canAsk
						livePaused={livePaused}
						focusComposer={thread.focus === "composer"}
					/>
				</div>
			)}
		</div>
	);
}
