import { useSuspenseQuery } from "@tanstack/react-query";
import { createFileRoute, Link, useLocation } from "@tanstack/react-router";
import { createInputController } from "@ui-sdk/core/input";
// oxlint-disable-next-line no-restricted-imports -- React detaches and reattaches a ref callback whose identity changes. The observer must survive a render.
import { useCallback, useState } from "react";
import { conversationSearchSchema } from "@/areas/mentoring/conversations/conversation-search";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import { getMemberOnboardingOptions } from "@/api/@tanstack/react-query.gen";
import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { ConversationMenu } from "@/areas/mentoring/conversations/ConversationMenu";
import { ConversationTopLine } from "@/areas/mentoring/conversations/ConversationTopLine";
import { useAskedSubject } from "@/areas/mentoring/conversations/question-subject";
import { pixelsPerRem, ThreadPanel } from "@/areas/mentoring/conversations/ThreadPanel";
import { useDeleteConversation } from "@/areas/mentoring/conversations/use-conversation";
import { useConversationLive } from "@/areas/mentoring/conversations/use-conversation-live";
import { WorkspaceConversationNotice } from "@/areas/organizations/membership/onboarding/WorkspaceConversationNotice";
import { conversationNotice } from "@/lib/conversation-availability";
import { useSearchState } from "@/lib/search-params";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";

import { MainConversationContainer } from "@/areas/mentoring/conversations/MainConversationContainer";
import { ThreadConversationContainer } from "@/areas/mentoring/conversations/ThreadConversationContainer";
import { PageSectionContainer } from "@/routes/-PageSectionContainer";

/**
 * `thread` opens the thread on that message beside the conversation, and `entry` brings a message
 * into view — in that thread when one is open — so a link from Slack lands where
 * it points.
 */

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/conversation")({
	head: pageHead(PAGE_LABELS["ask-hephaestus"]),
	staticData: { surface: "fullscreen" },
	validateSearch: conversationSearchSchema,
	// A draft, an open thread and the live stream belong to one workspace.
	remountDeps: ({ params, search }) => [params.workspaceSlug, search.conversation],
	// Usually a cache hit, since the workspace gate fetched this on the way in; when the gate's
	// fetch failed, a cold-load outage reaches the router error surface rather than a skeleton.
	loader: async ({ context, params }) =>
		context.queryClient.query({
			...getMemberOnboardingOptions({ path: params }),
			staleTime: "static",
			retry: false,
		}),
	component: ConversationPage,
});

/** The signed-in developer's conversation. A thread opens beside it from `?thread=`. */
function ConversationPage() {
	const { workspaceSlug } = Route.useParams();
	const { isAdmin, chromeWorkspace, workspaces } = useWorkspaceAccess();
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	const preference = useSuspenseQuery(getMemberOnboardingOptions({ path: { workspaceSlug } }));
	const notice = conversationNotice(preference.data);
	const { thread, entry, conversation } = Route.useSearch();
	const room = conversation === "main" ? undefined : conversation;
	const { href: returnTo, state } = useLocation();
	const setSearch = useSearchState();
	const [reply] = useState(createInputController);
	// The region the conversation and its thread share. Its width does not change with how the
	// thread shows, so the choice between a column and a drawer cannot flip back and forth, and it
	// already leaves out the sidebar, collapsed or open, and the rest of the page.
	const [availableRem, setAvailableRem] = useState<number>();
	const host = useCallback((element: HTMLDivElement | null) => {
		if (!element || typeof ResizeObserver === "undefined") {
			return;
		}
		const observer = new ResizeObserver(([measurement]) => {
			if (measurement) {
				const width = measurement.contentBoxSize[0]?.inlineSize ?? measurement.contentRect.width;
				// A text-size change can change the height while the width stays the same.
				setAvailableRem(width / pixelsPerRem());
			}
		});
		observer.observe(element);
		return () => observer.disconnect();
	}, []);
	const livePaused = useConversationLive(workspaceSlug, room);
	const replyInThread = (id: string) => {
		void setSearch((previous) => ({ ...previous, thread: id, entry: undefined }), {
			state: { replyInThread: true },
		});
	};
	const closeThread = () => {
		void setSearch((previous) => ({ ...previous, thread: undefined, entry: undefined }));
	};
	const deletion = useDeleteConversation(workspaceSlug, closeThread, room);
	const canAsk = notice === undefined;
	const { subject } = useAskedSubject(workspaceSlug);
	return (
		<div ref={host} className="flex min-h-0 flex-1">
			<div className="flex min-h-0 min-w-0 flex-1 flex-col">
				<PageSectionContainer>
					<ConversationTopLine
						activityLink={<Link to="/w/$workspaceSlug/activity" params={{ workspaceSlug }} />}
						menu={<ConversationMenu status={deletion.status} onDelete={deletion.onDelete} />}
					/>
				</PageSectionContainer>
				{notice && (
					<WorkspaceConversationNotice
						workspaceSlug={workspaceSlug}
						returnTo={returnTo}
						notice={notice}
						isAdmin={isAdmin}
						practiceReviews={chromeWorkspace?.practicesEnabled !== false}
					/>
				)}
				<h2 className="sr-only">Your conversation</h2>
				<MainConversationContainer
					room={room}
					workspaceSlug={workspaceSlug}
					workspaceName={workspace?.displayName}
					practiceReviews={workspace?.practicesEnabled ?? false}
					canAsk={canAsk}
					subject={subject}
					livePaused={livePaused}
					jumpTo={thread === undefined ? entry : undefined}
					threadActions={(id) => ({
						link: (
							<Link
								to="/w/$workspaceSlug/conversation"
								params={{ workspaceSlug }}
								search={{ thread: id, conversation }}
								resetScroll={false}
							/>
						),
						onReply: id === thread ? reply.focus : () => replyInThread(id),
					})}
				/>
			</div>
			{thread !== undefined && (
				<ThreadPanel
					key={thread}
					focusHeading={state.replyInThread !== true && entry === undefined}
					availableRem={availableRem}
					onClose={closeThread}
				>
					<ThreadConversationContainer
						room={room}
						workspaceSlug={workspaceSlug}
						workspaceName={workspace?.displayName}
						parentEntryId={thread}
						canAsk={canAsk}
						livePaused={livePaused}
						focusComposer={state.replyInThread === true}
						replyController={reply}
						jumpTo={entry}
					/>
				</ThreadPanel>
			)}
		</div>
	);
}
