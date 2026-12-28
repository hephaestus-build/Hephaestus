import { MessagesSquareIcon } from "lucide-react";
import type { ReactElement } from "react";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";
import { HIT_AREA_24 } from "@/components/ui/focus";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";

import { EVIDENCE_GONE, newestFirst, type TeamThreadData, threadTitle } from "./team-threads";

export type TeamThreadListState =
	| { status: "loading"; rows: number }
	| { status: "error"; error: unknown; pending: boolean; onRetry?: () => void }
	| { status: "ready"; threads: readonly TeamThreadData[] };

export interface TeamThreadListProps {
	state: TeamThreadListState;
	/** The review open beside the list. */
	selectedReviewId?: string;
	/** Opens a review and its discussion, such as a router `Link` that sets it in the address. */
	threadLink: (thread: TeamThreadData) => ReactElement;
}

/** A team project's reviews, with active reviews first. */
export function TeamThreadList({ state, selectedReviewId, threadLink }: TeamThreadListProps) {
	switch (state.status) {
		case "loading": {
			return (
				<ul aria-hidden className="flex flex-col gap-2">
					{Array.from({ length: state.rows }, (_, index) => (
						<li key={index}>
							<Skeleton className="h-14 w-full" />
						</li>
					))}
				</ul>
			);
		}
		case "error": {
			return (
				<QueryErrorAlert
					error={state.error}
					title="Reviews could not load"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			);
		}
		case "ready": {
			if (state.threads.length === 0) {
				return (
					<EmptyState
						icon={<MessagesSquareIcon />}
						title="No reviews yet"
						headingLevel={2}
						description="A review of your team’s work appears here when it starts."
					/>
				);
			}
			const threads = [...state.threads].sort(newestFirst);
			return (
				<CurrentList
					currentId={selectedReviewId}
					render={<ul aria-label="Reviews" className="flex flex-col gap-1" />}
				>
					{threads.map((thread) => (
						<CurrentListItem
							key={thread.reviewId}
							itemId={thread.reviewId}
							render={
								<li className="flex flex-col gap-0.5 rounded-md p-2 text-sm wrap-anywhere data-current:bg-muted" />
							}
						>
							<InlineLink render={threadLink(thread)} className={HIT_AREA_24}>
								<bdi>{threadTitle(thread)}</bdi>
							</InlineLink>
							<span className="flex flex-wrap gap-x-2 text-muted-foreground">
								{thread.contentState === "UNAVAILABLE" && <span>{EVIDENCE_GONE}</span>}
								{thread.contentState === "OPEN" ? (
									<>
										{thread.status === "QUEUED" ? "Waiting" : "Running"} ·{" "}
										<RelativeTime value={thread.createdAt} />
									</>
								) : (
									<RelativeTime value={thread.sealedAt} />
								)}
							</span>
						</CurrentListItem>
					))}
				</CurrentList>
			);
		}
	}
}
