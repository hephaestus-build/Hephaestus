import { useSuspenseQuery } from "@tanstack/react-query";
import { createFileRoute, Link, useLocation } from "@tanstack/react-router";
import { createInputController } from "@ui-sdk/core/input";
// oxlint-disable-next-line no-restricted-imports -- React detaches and reattaches a ref callback whose identity changes. The observer must survive a render.
import { useCallback, useState } from "react";
import { conversationSearchSchema } from "@/areas/mentor/lib/conversation-search";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import { cn } from "cn";
import { getMemberOnboardingOptions } from "@/api/@tanstack/react-query.gen";
import { ConversationMenu } from "@/areas/mentor/conversation/ConversationMenu";
import { pixelsPerRem, ThreadPanel } from "@/areas/mentor/conversation/ThreadPanel";
import { useDeleteConversation } from "@/areas/mentor/hooks/use-conversation";
import { useConversationLive } from "@/areas/mentor/hooks/use-conversation-live";
import { WorkspaceConversationNotice } from "@/areas/workspaces/onboarding/WorkspaceConversationNotice";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PAGE_GUTTERS } from "@/components/patterns/page/StandardPageSurface";
import { RemovableToken } from "@/components/patterns/results/RemovableToken";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { conversationNotice } from "@/lib/conversation-availability";
import { pageHead } from "@/lib/page-title";
import { useSearchState } from "@/lib/search-params";

import { MainConversation, ThreadConversation } from "@/routes/-ConversationView";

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
	remountDeps: ({ params }) => params.workspaceSlug,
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

function feedbackReturn(discussion: { id: string; returnTo?: string }, workspacePath: string) {
	const to = discussion.returnTo;
	if (to?.startsWith("/home/feedback?") === true) {
		return { path: to, name: "All feedback" };
	}
	if (to?.startsWith(`${workspacePath}/practices?`) === true) {
		return { path: to, name: "Practices" };
	}
	const id = encodeURIComponent(discussion.id);
	return { path: `/home?feedback=${id}#${id}`, name: "Home" };
}

/** The signed-in developer's conversation. A thread opens beside it from `?thread=`. */
function ConversationPage() {
	const { workspaceSlug } = Route.useParams();
	const { workspace } = Route.useRouteContext();
	const { isAdmin } = useWorkspaceAccess();
	const preference = useSuspenseQuery(getMemberOnboardingOptions({ path: { workspaceSlug } }));
	const notice = conversationNotice(preference.data);
	const { thread, entry } = Route.useSearch();
	const { href: returnTo, state } = useLocation();
	const setSearch = useSearchState();
	const [removed, setRemoved] = useState(false);
	const discussion = state.feedbackDiscussion;
	const context =
		discussion && !removed
			? {
					label: discussion.label,
					chip: (
						<RemovableToken
							label={`About ${discussion.label}`}
							removeLabel="Remove feedback context"
							onRemove={() => setRemoved(true)}
						/>
					),
				}
			: undefined;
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
	const livePaused = useConversationLive(workspaceSlug);
	const replyInThread = (id: string) => {
		void setSearch((previous) => ({ ...previous, thread: id, entry: undefined }), {
			state: { replyInThread: true },
		});
	};
	const closeThread = () => {
		void setSearch((previous) => ({ ...previous, thread: undefined, entry: undefined }));
	};
	const deletion = useDeleteConversation(workspaceSlug, closeThread);
	const canAsk = notice === undefined;
	const workspacePath = `/w/${encodeURIComponent(workspaceSlug)}`;
	const home = { path: workspacePath, name: "workspace home" };
	const profile =
		workspace?.practicesEnabled === true
			? { path: `${workspacePath}/practices`, name: "Practices" }
			: undefined;
	const preferProfile = entry !== undefined && profile !== undefined;
	const previousPage = preferProfile ? profile : home;
	const back = discussion ? feedbackReturn(discussion, workspacePath) : previousPage;

	return (
		<div ref={host} className="flex min-h-0 flex-1">
			<div className="flex min-h-0 min-w-0 flex-1 flex-col">
				<div className={cn("flex items-center justify-between gap-2 pt-2", PAGE_GUTTERS)}>
					<PageBack parent={back} alternateParent={preferProfile ? home : profile} />
					<div className="max-w-sm min-w-0">
						<ConversationMenu status={deletion.status} onDelete={deletion.onDelete} />
					</div>
				</div>
				{notice ? (
					<WorkspaceConversationNotice
						workspaceSlug={workspaceSlug}
						returnTo={returnTo}
						notice={notice}
						isAdmin={isAdmin}
					/>
				) : (
					<h1 className="sr-only">Ask Hephaestus</h1>
				)}
				<h2 className="sr-only">Your conversation</h2>
				<MainConversation
					workspaceSlug={workspaceSlug}
					canAsk={canAsk}
					pageContext={context}
					livePaused={livePaused}
					jumpTo={thread === undefined ? entry : undefined}
					threadActions={(id) => ({
						link: (
							<Link
								to="/w/$workspaceSlug/conversation"
								params={{ workspaceSlug }}
								search={{ thread: id }}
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
					<ThreadConversation
						workspaceSlug={workspaceSlug}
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
