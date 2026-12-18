import { ListChecksIcon } from "lucide-react";
import type { ReactElement } from "react";

import { EmptyState } from "@/components/common/EmptyState";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { Skeleton } from "@/components/ui/skeleton";

import { decisionsByProblem, type TeamDecisionData } from "./team-decisions";
import { TeamDecisionRecord } from "./TeamDecisionRecord";

/** Where Retry sends focus when the decisions load and the button leaves. */
const DECISIONS_HEADING_ID = "team-decisions-heading";

/** A read of the decisions that failed. One Retry reads every failed read again. */
export interface TeamDecisionReadFailure {
	error: unknown;
	pending: boolean;
	onRetry?: () => void;
}

/**
 * `loading` and `error`: no read has answered yet. `ready` lists the records that have arrived. Some reads can be
 * outstanding beside them: `loadingRows` still load, `failure` failed, and `unavailable` means the server will not show
 * the decisions of a problem. The list claims "no decisions" only when none of the three holds.
 */
export type TeamDecisionListState =
	| { status: "loading"; rows: number }
	| ({ status: "error" } & TeamDecisionReadFailure)
	| {
			status: "ready";
			records: readonly TeamDecisionData[];
			loadingRows?: number;
			failure?: TeamDecisionReadFailure;
			unavailable?: boolean;
	  };

export interface TeamDecisionListProps {
	state: TeamDecisionListState;
	/** Opens a decision's entry in its thread. */
	questionLink?: (decision: TeamDecisionData) => ReactElement;
}

/**
 * The team's current decisions, one per problem, with the records each superseded. Every current member reads them,
 * whatever their join date; the list says so before anyone records one.
 */
export function TeamDecisionList({ state, questionLink }: TeamDecisionListProps) {
	return (
		<section aria-labelledby={DECISIONS_HEADING_ID} className="flex flex-col gap-3">
			<div className="flex flex-col gap-0.5">
				<h2
					id={DECISIONS_HEADING_ID}
					tabIndex={-1}
					className="text-base font-semibold focus-visible:outline-hidden"
				>
					Team decisions
				</h2>
				<p className="text-sm text-muted-foreground">
					Every current member of the team sees these records and who recorded them.
				</p>
			</div>
			<DecisionListBody state={state} questionLink={questionLink} />
		</section>
	);
}

function DecisionListBody({ state, questionLink }: TeamDecisionListProps) {
	switch (state.status) {
		case "loading": {
			return <LoadingRows rows={state.rows} />;
		}
		case "error": {
			return <ReadFailureAlert failure={state} />;
		}
		case "ready": {
			const problems = decisionsByProblem(state.records);
			const { loadingRows = 0, failure, unavailable = false } = state;
			if (problems.length === 0 && loadingRows === 0 && failure === undefined && !unavailable) {
				return (
					<EmptyState
						icon={<ListChecksIcon />}
						title="No team decisions on this review yet"
						headingLevel={3}
						description="A member records a decision on a problem from a review. Hephaestus can propose one, but only a member records it."
					/>
				);
			}
			return (
				<>
					{problems.length > 0 && (
						<ul className="flex flex-col gap-3">
							{problems.map((decisions) => (
								<li key={decisions.current.problemId}>
									<TeamDecisionRecord
										decisions={decisions}
										questionLink={questionLink?.(decisions.current)}
									/>
								</li>
							))}
						</ul>
					)}
					{loadingRows > 0 && <LoadingRows rows={loadingRows} />}
					{failure !== undefined && <ReadFailureAlert failure={failure} />}
				</>
			);
		}
	}
}

function ReadFailureAlert({ failure }: { failure: TeamDecisionReadFailure }) {
	const keepFocusOnDecisions = useFocusOnLeave(DECISIONS_HEADING_ID);
	return (
		<QueryErrorAlert
			error={failure.error}
			title="Team decisions could not load"
			retryRef={keepFocusOnDecisions}
			pending={failure.pending}
			onRetry={failure.onRetry}
		/>
	);
}

function LoadingRows({ rows }: { rows: number }) {
	return (
		<ul aria-hidden className="flex flex-col gap-3">
			{Array.from({ length: rows }, (_, index) => (
				<li key={index}>
					<Skeleton className="h-28 w-full" />
				</li>
			))}
		</ul>
	);
}
