import type { ReactElement } from "react";

import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

/** What became of a problem, compared with the last review. */
export type ProblemChangeState =
	| "NEW"
	| "UNCHANGED"
	| "UPDATED"
	| "ABSENT"
	| "WORK_AND_CHECK_CHANGED";

/** One problem of the comparison, as plain text. The page shows no severity. */
export interface ProblemChange {
	id: string;
	practiceName: string;
	summary: string;
	state: ProblemChangeState;
}

export type ProjectComparisonState = PanelState<
	| {
			kind: "changes";
			changes: readonly ProblemChange[];
			earlierReviewLink: ReactElement;
			currentReviewLink: ReactElement;
			/** Only some practices could be compared with the last review. */
			partial: boolean;
	  }
	| { kind: "first" }
	/** The review cannot be compared with the last one. The page names no cause. */
	| { kind: "unavailable" }
>;

export interface ProjectReviewComparisonProps {
	state: ProjectComparisonState;
}

const GROUPS: readonly { state: ProblemChangeState; title: string }[] = [
	{ state: "NEW", title: "New in this review" },
	{ state: "UPDATED", title: "Changed" },
	{ state: "UNCHANGED", title: "Still there" },
	{ state: "ABSENT", title: "No longer present" },
	{ state: "WORK_AND_CHECK_CHANGED", title: "Work and check changed" },
];

/** How a team project's review differs from the last review of the same work. */
export function ProjectReviewComparison({ state }: ProjectReviewComparisonProps) {
	return (
		<Section title="What changed since the last review">
			<ComparisonBody state={state} />
		</Section>
	);
}

function ComparisonBody({ state }: ProjectReviewComparisonProps) {
	if (state.status === "loading") {
		return <Skeleton aria-hidden className="h-16 w-full" />;
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="The comparison could not load"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	switch (state.kind) {
		case "first": {
			return (
				<p className="text-sm text-muted-foreground">This is the first review of this work.</p>
			);
		}
		case "unavailable": {
			return (
				<p className="text-sm text-muted-foreground">
					This review cannot be compared with the last review.
				</p>
			);
		}
		case "changes": {
			if (state.changes.length === 0) {
				return (
					<p className="text-sm text-muted-foreground">There are no problem changes to show.</p>
				);
			}
			return (
				<>
					<p className="text-sm">
						<InlineLink render={state.earlierReviewLink}>Earlier review</InlineLink>
						{" · "}
						<InlineLink render={state.currentReviewLink}>This review</InlineLink>
					</p>
					{state.partial && (
						<p className="text-sm text-muted-foreground">
							Only some practices can be compared with the last review.
						</p>
					)}
					{GROUPS.map(({ state: group, title }) => {
						const changes = state.changes.filter((change) => change.state === group);
						return changes.length === 0 ? null : (
							<div key={group} className="flex flex-col gap-1">
								<h3 className="text-sm font-medium">
									{title} ({changes.length})
								</h3>
								<ul className="list-disc ps-5 text-sm">
									{changes.map((change) => (
										<li key={change.id} dir="auto">
											<span className="font-medium">{change.practiceName}</span>: {change.summary}
										</li>
									))}
								</ul>
							</div>
						);
					})}
				</>
			);
		}
	}
}
