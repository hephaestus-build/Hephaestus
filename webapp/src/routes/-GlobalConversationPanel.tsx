import { useQuery } from "@tanstack/react-query";
import { CatchBoundary, useLocation, useMatches, useNavigate } from "@tanstack/react-router";
import { cn } from "cn";
import { useEffect, useId, useRef, useState } from "react";
import { flushSync } from "react-dom";

import { getMemberOnboardingOptions } from "@/api/@tanstack/react-query.gen";
import { ModelLinkHostsContext } from "@/components/common/model-links";
import { RemovableToken } from "@/components/common/RemovableToken";
import { ConversationPanel } from "@/components/conversation/ConversationPanel";
import type { ThreadFocus } from "@/components/conversation/ConversationTimeline";
import { HeaderButtonSlot } from "@/components/layout/Header";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useConversationUnread } from "@/hooks/use-conversation";
import { useConversationAnswers } from "@/hooks/use-conversation-in-navigation";
import { useConversationLive } from "@/hooks/use-conversation-live";
import { conversationNotice } from "@/lib/conversation-availability";
import { workspacePlace } from "@/lib/conversation-place";
import { isRecord } from "@/lib/is-record";
import { withoutAppName } from "@/lib/page-title";
import { isAttachablePage } from "@/lib/page-tools/attachable-pages";
import { hasText } from "@/lib/text";
import { useAuth } from "@/runtime/auth/AuthContext";
import { useFeatureFlags } from "@/runtime/feature-flags/hooks";

import {
	dismissConversationUnavailable,
	showConversationUnavailable,
} from "./-conversation-unavailable";
import { MainConversation, ThreadConversation } from "./-ConversationView";

/**
 * Keyed on the workspace so the panel never shows another workspace's conversation, and gated on
 * the member's AI choice there: whenever Hephaestus cannot answer them, the header button hides
 * rather than letting a send fail.
 */
const NO_HOSTS: readonly string[] = [];

interface GlobalConversationPanelProps {
	/**
	 * Changes with each request to open the main conversation from elsewhere, such as Ask Hephaestus in
	 * the search. The caller puts its question in the draft first (`prefillConversationDraft`).
	 */
	openRequest: number;
}

export default function GlobalConversationPanel({ openRequest }: GlobalConversationPanelProps) {
	const { workspaceSlug, workspaces } = useActiveWorkspaceSlug();
	const { isAuthenticated, isLoading } = useAuth();
	const linkHosts = workspaces.find(
		(workspace) => workspace.workspaceSlug === workspaceSlug,
	)?.linkHosts;
	const preference = useQuery({
		...getMemberOnboardingOptions({ path: { workspaceSlug: workspaceSlug ?? "" } }),
		enabled: Boolean(workspaceSlug),
	});
	// Each Retry renders the panel again; one that fails after a retry offers a page load instead.
	const [retries, setRetries] = useState(0);
	// While the answer is not in, the button's place in the header is kept, so nothing moves when it comes.
	if (hasText(workspaceSlug) && (isLoading || (isAuthenticated && preference.isPending))) {
		return <HeaderButtonSlot />;
	}
	if (
		!hasText(workspaceSlug) ||
		isLoading ||
		!isAuthenticated ||
		!preference.isSuccess ||
		conversationNotice(preference.data)
	) {
		return null;
	}
	// Inside the gate above, so the message shows only where Hephaestus was going to show.
	return (
		<CatchBoundary
			getResetKey={() => `${workspaceSlug}/${retries}`}
			onCatch={() => {
				showConversationUnavailable(
					retries === 0
						? { again: false, retry: () => setRetries((count) => count + 1) }
						: { again: true },
				);
			}}
			errorComponent={ConversationPanelFailed}
		>
			{/* The panel sits outside the workspace layout, so it names the workspace's link hosts itself. */}
			<ModelLinkHostsContext value={linkHosts ?? NO_HOSTS}>
				<WorkspaceConversationPanel
					key={workspaceSlug}
					workspaceSlug={workspaceSlug}
					openRequest={openRequest}
				/>
			</ModelLinkHostsContext>
		</CatchBoundary>
	);
}

/** The toast from `onCatch` says what happened; the header button's place stays empty. */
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

/**
 * The open page, when a question can carry it (ADR 0170 decision 6): `PAGE_TOOLS` is on, the command
 * list declares the page attachable, and the person's AI choice lets Hephaestus answer.
 */
function useAttachablePage(pageName: string | undefined): { name: string } | undefined {
	const { flags } = useFeatureFlags();
	const answers = useConversationAnswers();
	const routeId = useMatches({ select: (matches) => matches.at(-1)?.routeId });
	return flags?.PAGE_TOOLS === true && answers && isAttachablePage(routeId) && hasText(pageName)
		? { name: pageName }
		: undefined;
}

/** The thread pushed over the conversation, and where opening it put focus until the next open. */
interface PanelThread {
	parentEntryId: string;
	focus?: ThreadFocus;
}

function WorkspaceConversationPanel({
	workspaceSlug,
	openRequest,
}: {
	workspaceSlug: string;
	openRequest: number;
}) {
	// Rendered again, as after a Retry: Hephaestus is back, so the message about it goes.
	useEffect(() => {
		dismissConversationUnavailable();
	}, []);
	const navigate = useNavigate();
	// The stream runs while the header button shows, so an answer that lands with the panel closed marks it.
	const place = workspacePlace(workspaceSlug);
	const livePaused = useConversationLive(place);
	const unread = useConversationUnread(workspaceSlug);
	const [thread, setThread] = useState<PanelThread>();
	// The control that opened the thread, which Back gives focus back to.
	const opener = useRef<HTMLElement>(null);
	// A new page closes the panel, so a link followed from an answer opens its page in front of the
	// panel rather than under it. Adjusted during render, not in an effect, so the page never paints
	// under the panel first; the stream and the open thread stay for the next open.
	const { pathname } = useLocation();
	const [open, setOpen] = useState(false);
	const [openedOn, setOpenedOn] = useState(pathname);
	const [pageContextRemoved, setPageContextRemoved] = useState(false);
	if (pathname !== openedOn) {
		setOpenedOn(pathname);
		setOpen(false);
		setPageContextRemoved(false);
	}
	// A request opens the main conversation, over an open thread too, because the draft is there.
	// Adjusted during render, not in an effect: a remount starts from the current request and opens nothing.
	const [seenOpenRequest, setSeenOpenRequest] = useState(openRequest);
	// A request puts focus in the composer on a touch screen too, including when the panel opens.
	const [draftRequested, setDraftRequested] = useState(false);
	if (openRequest !== seenOpenRequest) {
		setSeenOpenRequest(openRequest);
		setOpen(true);
		setThread(undefined);
		setDraftRequested(true);
	}
	return (
		<ConversationPanel
			open={open}
			onOpenChange={(next) => {
				setOpen(next);
				// Removing the page chip lasts while the panel stays open; the next open offers the page again.
				if (!next) {
					setPageContextRemoved(false);
				}
				// The thread stays open, but where Reply in thread put focus applied once: opening the panel
				// again is an ordinary open, which raises no keyboard on a touch screen.
				if (next) {
					setThread((kept) => kept && { parentEntryId: kept.parentEntryId });
					setDraftRequested(false);
				}
			}}
			unread={unread}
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
					onBack: () => {
						flushSync(() => setThread(undefined));
						opener.current?.focus();
					},
				}
			}
		>
			<ConversationPanelBody
				workspaceSlug={workspaceSlug}
				focusComposer={draftRequested}
				focusRequest={seenOpenRequest}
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
	);
}

/** Mounted only while the panel is open. */
function ConversationPanelBody({
	workspaceSlug,
	focusComposer,
	focusRequest,
	livePaused,
	thread,
	onRemovePageContext,
	onOpenThread,
}: {
	workspaceSlug: string;
	/** Focus the composer on a touch screen too. */
	focusComposer: boolean;
	focusRequest: number;
	livePaused: boolean;
	thread: PanelThread | undefined;
	onRemovePageContext: (() => void) | undefined;
	onOpenThread: (parentEntryId: string, focus: ThreadFocus) => void;
}) {
	const panelId = useId();
	const pageName = usePageName();
	const attachablePage = useAttachablePage(pageName);
	const pageContext =
		hasText(pageName) && onRemovePageContext !== undefined
			? {
					label: pageName,
					chip: (
						<RemovableToken
							label={`From ${pageName}`}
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
					place={workspacePlace(workspaceSlug)}
					canAsk
					livePaused={livePaused}
					// Not on a touch screen, where focusing the field raises the keyboard over the answer the
					// developer opened the panel to read. Reply in thread still focuses its composer there.
					focusComposer={focusComposer || window.matchMedia("(pointer: fine)").matches}
					focusRequest={focusRequest}
					threads={{ panelId, onOpen: onOpenThread }}
					pageContext={pageContext}
					attachablePage={attachablePage}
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
