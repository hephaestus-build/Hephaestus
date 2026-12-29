import type { ReactElement } from "react";
import type { UserInfo } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import type { ProviderType } from "@/lib/provider/provider-terms";

import {
	type ActivityWorkLogState,
	ActivityWorkLog,
	type ActivityWorkLogProps,
	WorkLogRowsSkeleton,
} from "./ActivityWorkLog";

export interface LatestActivityProps {
	/** The first page of the timeline of the same people, repositories and range. */
	state: ActivityWorkLogState;
	workEvents?: ActivityWorkLogProps["workEvents"];
	providerType: ProviderType;
	personLink?: (person: UserInfo) => ReactElement;
}

const ROWS = 5;

/**
 * The latest activity in the range, one row per pull request or issue, newest first.
 * An empty range shows no section: the people below it already say that there was no activity. Only a
 * refresh that failed still shows, because the range may no longer be empty.
 */
export function LatestActivity({
	state,
	providerType,
	personLink,
	workEvents,
}: LatestActivityProps) {
	if (state.status === "ready" && state.items.length === 0 && state.refreshFailure === undefined) {
		return;
	}
	return (
		<Section size="lg" title="Latest activity">
			{state.status === "loading" && (
				<div aria-busy="true">
					<span className="sr-only">Loading recent activity…</span>
					<div aria-hidden>
						<WorkLogRowsSkeleton rows={ROWS} />
					</div>
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="Couldn’t load recent activity"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<>
					{state.refreshFailure !== undefined && (
						<QueryErrorAlert
							error={state.refreshFailure.error}
							title="Couldn’t refresh recent activity"
							pending={state.refreshFailure.pending}
							onRetry={state.refreshFailure.onRetry}
						/>
					)}
					{state.items.length > 0 && (
						<div role="group" aria-label="Latest activity" aria-busy={state.stale || undefined}>
							<ActivityWorkLog
								state={{
									...state,
									refreshFailure: undefined,
									items: state.items.slice(0, ROWS),
									hasMore: false,
									isLoadingMore: false,
									loadMoreError: undefined,
								}}
								providerType={providerType}
								subject={{ people: "several" }}
								personLink={personLink}
								workEvents={workEvents}
							/>
						</div>
					)}
				</>
			)}
		</Section>
	);
}
