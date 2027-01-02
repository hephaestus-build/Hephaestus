import type { OpenFinding } from "@/api/types.gen";
import { ItemReference } from "@/domain/items/ItemReference";

import { FindingBadge } from "./FindingBadge";
import {
	RecordedInReview,
	type ReviewLinkView,
	WorkRecordList,
	type WorkRecordListState,
} from "./WorkRecordList";

export type OpenFindingsState = WorkRecordListState<OpenFinding>;

export interface OpenFindingsProps {
	workspaceSlug: string;
	/** What the Findings are about, for the name of the list. */
	about: string;
	state: OpenFindingsState;
	view?: ReviewLinkView;
}

/** The Findings that still count, the newest first, each with the work that shows it. */
export function OpenFindings({ workspaceSlug, about, state, view }: OpenFindingsProps) {
	return (
		<WorkRecordList
			label={`Findings: ${about}`}
			items="Findings"
			empty={{
				title: "No open Findings",
				description: "A Finding appears here while it still counts for work that you can open.",
			}}
			state={state}
			renderRow={({ work, kind, severity, statement, reviewId, recordedAt }) => (
				<>
					<div className="flex flex-wrap items-center gap-x-2 gap-y-1">
						<FindingBadge kind={kind} severity={severity} />
					</div>
					<p className="font-medium wrap-anywhere">{statement}</p>
					<ItemReference to={work.reference} level="placed" />
					<RecordedInReview
						workspaceSlug={workspaceSlug}
						reviewId={reviewId}
						work={work}
						timeLabel="Recorded"
						at={recordedAt}
						view={view}
					/>
				</>
			)}
		/>
	);
}
