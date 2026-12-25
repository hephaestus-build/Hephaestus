import { cn } from "cn";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { RelativeTime } from "@/components/common/RelativeTime";
import { Section } from "@/components/layout/Section";
import type { ProviderType } from "@/lib/provider/provider-terms";

import { STALE } from "./activity-tones";
import { type ActivityWorkLogState, WorkLogRow, WorkLogRowsSkeleton } from "./ActivityWorkLog";

export interface MovedLastProps {
	/** The first page of the timeline of the same people, repositories and range. */
	state: ActivityWorkLogState;
	providerType: ProviderType;
}

const ROWS = 5;

/**
 * The work that people touched last in the range, one row per pull request or issue, newest first.
 * An empty range shows no section: the people below it already say that there was no activity. Only a
 * refresh that failed still shows, because the range may no longer be empty.
 */
export function MovedLast({ state, providerType }: MovedLastProps) {
	if (state.status === "ready" && state.items.length === 0 && state.refreshFailure === undefined) {
		return;
	}
	return (
		<Section
			size="lg"
			title="Moved last"
			description="The newest work in the range. Timeline shows all of it."
		>
			{state.status === "loading" && (
				<div aria-busy="true">
					<span className="sr-only">Loading the newest work…</span>
					<div aria-hidden>
						<WorkLogRowsSkeleton rows={ROWS} />
					</div>
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load the newest work"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<>
					{state.refreshFailure !== undefined && (
						<QueryErrorAlert
							error={state.refreshFailure.error}
							title="We could not refresh the newest work"
							pending={state.refreshFailure.pending}
							onRetry={state.refreshFailure.onRetry}
						/>
					)}
					{state.items.length > 0 && (
						<ol
							aria-label="Moved last"
							aria-busy={state.stale || undefined}
							className={cn("overflow-hidden rounded-xl border bg-card", state.stale && STALE)}
						>
							{state.items.slice(0, ROWS).map((item) => (
								<WorkLogRow
									key={item.id}
									item={item}
									providerType={providerType}
									subject={{ people: "several" }}
									when={<RelativeTime value={item.lastOccurredAt} />}
								/>
							))}
						</ol>
					)}
				</>
			)}
		</Section>
	);
}
