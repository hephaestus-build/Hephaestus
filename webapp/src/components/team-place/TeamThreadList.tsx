import { MessagesSquareIcon } from "lucide-react";
import type { ReactElement } from "react";

import { EmptyState } from "@/components/common/EmptyState";
import { HIT_AREA_24 } from "@/components/common/focus";
import { InlineLink } from "@/components/common/InlineLink";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { RelativeTime } from "@/components/common/RelativeTime";
import { Skeleton } from "@/components/ui/skeleton";

import { EVIDENCE_GONE, type TeamThreadData, threadTitle } from "./team-threads";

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

/** A team project's sealed reviews, each with its review discussion, the latest seal first. */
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
						headingLevel={3}
						description="A review of your team’s work shows here when it is done, with its discussion."
					/>
				);
			}
			const threads = [...state.threads].sort(
				(a, b) => b.sealedAt.getTime() - a.sealedAt.getTime(),
			);
			return (
				<ul aria-label="Reviews" className="flex flex-col gap-1">
					{threads.map((thread) => (
						<li
							key={thread.reviewId}
							aria-current={thread.reviewId === selectedReviewId ? "true" : undefined}
							className="flex flex-col gap-0.5 rounded-md p-2 text-sm aria-[current=true]:bg-muted"
						>
							<InlineLink render={threadLink(thread)} className={HIT_AREA_24}>
								<bdi>{threadTitle(thread)}</bdi>
							</InlineLink>
							<span className="flex flex-wrap gap-x-2 text-muted-foreground">
								{thread.contentState === "UNAVAILABLE" && <span>{EVIDENCE_GONE}</span>}
								<RelativeTime value={thread.sealedAt} />
							</span>
						</li>
					))}
				</ul>
			);
		}
	}
}
