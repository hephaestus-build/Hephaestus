import { Link } from "@tanstack/react-router";
import { HistoryIcon } from "lucide-react";

import { conversationSearchSchema } from "@/areas/mentoring/conversations/conversation-search";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDateTime } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { OPENS_CONVERSATION } from "@/modules/platform/navigation/shared/open-confirmation";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

export interface ActivityEntry {
	position: number;
	at: Date;
	/** What happened, in the server's word, such as `said` or `quiet`. */
	kind: string;
	/** What started it. `person` is the reader. */
	source: string;
	conversation?: string;
	/** Why Hephaestus sent nothing or did not finish, in the server's words. */
	reason?: string;
}

const HEPHAESTUS_DID = new Map([
	["said", "Hephaestus sent a message"],
	["pending", "An answer waits to be delivered"],
	["uncertain", "An answer was sent, but its delivery is not confirmed"],
	["quiet", "Hephaestus sent no message"],
	["stopped", "Hephaestus stopped"],
	["failed", "Hephaestus did not finish"],
]);

/**
 * The server gives one word for a message of the reader and for an answer to it, so that row says
 * only "Message". Every other row says who acted.
 */
function activityTitle({ kind, source }: ActivityEntry) {
	if (kind === "edited") {
		return "You edited a message";
	}
	if (kind === "said" && source === "person") {
		return "Message";
	}
	return HEPHAESTUS_DID.get(kind) ?? "Activity";
}

export interface ActivityLogProps {
	workspaceSlug: string;
	/** The loaded entries, newest first. The next page holds later activity. */
	state: PanelState<{ entries: ActivityEntry[] } & MorePages>;
}

/** What happened in the reader's conversations and when, without the words of a message. */
export function ActivityLog({ workspaceSlug, state }: ActivityLogProps) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load your activity"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading activity…">
				<ItemGroup variant="outline" render={<ul />} className="max-w-3xl">
					{[0, 1, 2].map((row) => (
						<Item key={row} render={<li />} variant="row">
							<ItemContent>
								<Skeleton className="h-4 w-48" />
								<Skeleton className="h-3 w-32" />
							</ItemContent>
						</Item>
					))}
				</ItemGroup>
			</LoadingRegion>
		);
	}
	const { entries, refreshFailure, ...more } = state;
	const refresh = refreshFailure && (
		<QueryErrorAlert title="Couldn’t refresh your activity" {...refreshFailure} />
	);
	if (entries.length === 0) {
		return (
			<>
				{refresh}
				<EmptyState
					icon={<HistoryIcon />}
					title="No activity yet"
					description="When you write to Hephaestus or it answers, a line appears here."
				/>
			</>
		);
	}
	return (
		<div className="flex max-w-3xl flex-col gap-4">
			{refresh}
			<p className="max-w-prose text-sm text-muted-foreground">
				What happened and when. The words of a message stay in its conversation.
			</p>
			<LoadMore {...more} items="later activity" loadOnPress />
			<ItemGroup variant="outline" render={<ol />} aria-label="Activity, newest first">
				{entries.map((entry) => {
					// A thread has no address of its own, so only a whole conversation gets a link.
					const { data: conversation } = conversationSearchSchema.shape.conversation.safeParse(
						entry.conversation,
					);
					return (
						<Item key={entry.position} render={<li />} variant="row">
							<ItemContent>
								<ItemTitle>{activityTitle(entry)}</ItemTitle>
								<ItemDescription>
									<time dateTime={entry.at.toISOString()}>{formatDateTime(entry.at)}</time>
									{entry.reason !== undefined && ` · ${entry.reason}`}
								</ItemDescription>
							</ItemContent>
							{conversation !== undefined && (
								<ItemActions>
									<InlineLink
										tone="action"
										size="sm"
										render={
											<Link
												to="/w/$workspaceSlug/conversation"
												params={{ workspaceSlug }}
												search={{ conversation }}
												data-agent-confirm={OPENS_CONVERSATION}
											/>
										}
									>
										Open conversation
									</InlineLink>
								</ItemActions>
							)}
						</Item>
					);
				})}
			</ItemGroup>
		</div>
	);
}
