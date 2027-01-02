import { CatchBoundary, useNavigate } from "@tanstack/react-router";
import { cn } from "cn";
import { type RefObject, useEffect, useRef, useState } from "react";

import type { WorkspaceListItem } from "@/api/types.gen";
import { useActiveWorkspaceSlug } from "@/app/access/use-active-workspace";
import { ConversationPanel } from "@/areas/mentoring/conversations/ConversationPanel";
import type { ThreadFocus } from "@/areas/mentoring/conversations/ConversationTimeline";
import { MainConversationContainer } from "@/areas/mentoring/conversations/MainConversationContainer";
import {
	type AskedSubject,
	useAskedSubject,
} from "@/areas/mentoring/conversations/question-subject";
import { ThreadConversationContainer } from "@/areas/mentoring/conversations/ThreadConversationContainer";
import { useConversationLive } from "@/areas/mentoring/conversations/use-conversation-live";
import { ModelLinkHostsContext } from "@/components/patterns/content/model-links";

import { showConversationUnavailable } from "./-conversation-unavailable";

const NO_HOSTS: readonly string[] = [];

interface GlobalConversationPanelProps {
	returnFocus: RefObject<HTMLElement | null>;
	workspaceSlug: string;
	/** A typed question returns to the main conversation. An empty request resumes the open thread. */
	request?: { draft: boolean };
	onClose: () => void;
}

export default function GlobalConversationPanel({
	returnFocus,
	workspaceSlug,
	request,
	onClose,
}: GlobalConversationPanelProps) {
	const { workspaces } = useActiveWorkspaceSlug();
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	// The draft, the thread and a removed subject must survive a failed render.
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
	const { subject, onRestore } = useAskedSubject(workspaceSlug);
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
			onRestore();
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
			<ModelLinkHostsContext value={workspace?.linkHosts ?? NO_HOSTS}>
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
						workspace={workspace}
						focusComposer={request?.draft === true}
						focusRequest={focusRequest}
						livePaused={livePaused}
						thread={thread}
						subject={subject}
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

interface PanelThread {
	parentEntryId: string;
	focus?: ThreadFocus;
}

/** Mounted only while the panel is open. */
function ConversationPanelBody({
	workspaceSlug,
	workspace,
	focusComposer,
	focusRequest,
	livePaused,
	thread,
	subject,
	onOpenThread,
}: {
	workspaceSlug: string;
	/** Left out until the reader's list answers, or where it does not hold the workspace. */
	workspace: WorkspaceListItem | undefined;
	/** Focus the composer on a touch screen too. */
	focusComposer: boolean;
	focusRequest: number;
	livePaused: boolean;
	thread: PanelThread | undefined;
	subject: AskedSubject | undefined;
	onOpenThread: (parentEntryId: string, focus: ThreadFocus) => void;
}) {
	return (
		<div className="grid min-h-0 flex-1 grid-cols-1 grid-rows-1">
			{/* Hidden, not unmounted, under an open thread: Back finds the reader's place and focus as they left them. */}
			<div
				className={cn("col-start-1 row-start-1 flex min-h-0 flex-col", thread && "invisible")}
				inert={thread !== undefined}
			>
				<MainConversationContainer
					workspaceSlug={workspaceSlug}
					workspaceName={workspace?.displayName}
					practiceReviews={workspace?.practicesEnabled ?? false}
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
					subject={subject}
				/>
			</div>
			{thread && (
				<div className="col-start-1 row-start-1 flex min-h-0 flex-col bg-background">
					<ThreadConversationContainer
						key={thread.parentEntryId}
						workspaceSlug={workspaceSlug}
						workspaceName={workspace?.displayName}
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
