import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { ItemGroup } from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { ItemScope } from "@/integrations/items/ItemReference";

import {
	type ActivityWorkLogState,
	WorkLogRow,
	WorkLogRowsSkeleton,
	workLogReferences,
} from "./ActivityWorkLog";

export interface LatestActivityProps {
	/** The first page of the timeline of the same people, repositories and range. */
	state: ActivityWorkLogState;
}

const ROWS = 5;

/**
 * The latest activity in the range, one row per pull request or issue, newest first.
 * An empty range shows no section: the people below it already say that there was no activity. Only a
 * refresh that failed still shows, because the range may no longer be empty.
 */
export function LatestActivity({ state }: LatestActivityProps) {
	if (state.status === "ready" && state.items.length === 0 && state.refreshFailure === undefined) {
		return;
	}
	return (
		<Section size="lg" title="Latest activity">
			{state.status === "loading" && (
				<LoadingRegion label="Loading recent activity…">
					<WorkLogRowsSkeleton rows={ROWS} />
				</LoadingRegion>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load recent activity"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<>
					{state.refreshFailure !== undefined && (
						<QueryErrorAlert
							error={state.refreshFailure.error}
							title="We could not refresh recent activity"
							pending={state.refreshFailure.pending}
							onRetry={state.refreshFailure.onRetry}
						/>
					)}
					{state.items.length > 0 && (
						<ItemScope items={workLogReferences(state.items)}>
							<ItemGroup
								variant="outline"
								render={<ol />}
								aria-label="Latest activity"
								aria-busy={state.stale || undefined}
								data-stale={state.stale}
							>
								{state.items.slice(0, ROWS).map((item) => (
									<WorkLogRow
										key={item.id}
										item={item}
										subject={{ people: "several" }}
										when={
											// Wide enough for "about 23 hours ago", so what stands before it lines up.
											<span className="inline-block sm:min-w-28">
												<RelativeTime value={item.lastOccurredAt} />
											</span>
										}
									/>
								))}
							</ItemGroup>
						</ItemScope>
					)}
				</>
			)}
		</Section>
	);
}
