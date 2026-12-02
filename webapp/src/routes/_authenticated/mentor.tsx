import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, retainSearchParams } from "@tanstack/react-router";
import { z } from "zod";

import { getPersonalConversationTurnOptions } from "@/api/@tanstack/react-query.gen";
import { RequestUnavailable } from "@/components/conversation/RequestUnavailable";
import { buttonVariants } from "@/components/ui/button";
import { useConversationLive } from "@/hooks/use-conversation-live";
import { PERSONAL_PLACE } from "@/lib/conversation-place";
import { mentorSearchSchema } from "@/lib/conversation-search";
import { pageHead } from "@/lib/page-title";
import { problemStatusOf } from "@/lib/problem-detail";
import type { Route as RootRoute } from "@/routes/__root";

import { MainConversation } from "@/routes/-ConversationView";

const turnId = z.uuid();

/** Where the reader is, for a member who also has a workspace conversation in the header panel. */
const PERSONAL_PLACE_LINE = "This conversation is yours alone and belongs to no workspace.";

export const Route = createFileRoute("/_authenticated/mentor")({
	head: pageHead("Ask Hephaestus"),
	staticData: { surface: "fullscreen" },
	validateSearch: mentorSearchSchema,
	search: {
		middlewares: [retainSearchParams<typeof RootRoute.types.fullSearchSchema>(["chromeWorkspace"])],
	},
	component: MentorPage,
});

/**
 * The person's own conversation with Hephaestus, which needs no workspace. `?request=` brings one
 * request into view, as **Open in app** links it; a request the reader cannot open shows one
 * unavailable view, whatever the reason.
 */
function MentorPage() {
	const { request } = Route.useSearch();
	const livePaused = useConversationLive(PERSONAL_PLACE);
	const named = request === undefined ? undefined : turnId.safeParse(request);
	const turn = useQuery({
		...getPersonalConversationTurnOptions({ path: { turnId: named?.data ?? "" } }),
		enabled: named?.success === true,
		// A missing request stays missing; only a failure to reach the server is worth reading again.
		retry: (failures: number, error: unknown) => problemStatusOf(error) !== 404 && failures < 3,
	});
	const unavailable =
		named !== undefined && (!named.success || problemStatusOf(turn.error) === 404);

	return (
		<div className="flex min-h-0 flex-1 flex-col">
			<header className="px-4 pt-4 text-center">
				<h1 className="text-sm font-medium tracking-tight">Ask Hephaestus</h1>
				<p className="text-xs text-muted-foreground">{PERSONAL_PLACE_LINE}</p>
			</header>
			{unavailable ? (
				<RequestUnavailable
					action={
						<Link to="/mentor" search={{}} className={buttonVariants({ variant: "outline" })}>
							Open your conversation
						</Link>
					}
				/>
			) : (
				<>
					<h2 className="sr-only">Your conversation</h2>
					<MainConversation
						place={PERSONAL_PLACE}
						canAsk
						livePaused={livePaused}
						jumpToTurn={turn.data?.id}
					/>
				</>
			)}
		</div>
	);
}
