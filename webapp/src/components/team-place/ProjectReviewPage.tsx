import type { ReactElement } from "react";

import { InlineLink } from "@/components/common/InlineLink";
import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { RelativeTime } from "@/components/common/RelativeTime";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { Section } from "@/components/layout/Section";
import { StandardPageSurface } from "@/components/layout/StandardPageSurface";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Skeleton } from "@/components/ui/skeleton";
import { formatNumber } from "@/lib/numbers";

import { EVIDENCE_GONE, type TeamThreadData, threadTitle } from "./team-threads";
import { TeamThreadList, type TeamThreadListState } from "./TeamThreadList";

/** One observation of the review, as plain text. The page shows no outcome badge and no severity. */
export interface ProjectObservation {
	id: string;
	practiceName: string;
	summary: string | null;
	problems: readonly { id: string; summary: string }[];
}

/** A problem that is new, changed or no longer found since the last review of the same work. */
export interface ProjectProblemChange {
	problemId: string;
	change: "NEW" | "UPDATED" | "ABSENT";
	practiceName: string;
	summary: string;
}

/** `gone`: the work that the review read ended, so its observations are no longer shown. */
export type ProjectObservationsState =
	| PanelState<{ observations: readonly ProjectObservation[]; more: boolean }>
	| { status: "gone" };

/** `first`: the work has no earlier review. `not-comparable`: the two reviews cannot be compared, for no cause shown. */
export type ProjectChangesState =
	| PanelState<{ changes: readonly ProjectProblemChange[]; unchanged: number }>
	| { status: "first" }
	| { status: "not-comparable" };

export type ProjectReviewState = PanelState<{
	review: TeamThreadData;
	observations: ProjectObservationsState;
	changes: ProjectChangesState;
	/** Opens which parts of the work this review covered. */
	coverageLink: ReactElement;
}>;

export interface ProjectReviewPageProps {
	state: ProjectReviewState;
	/** The team project's sealed reviews. */
	reviews: TeamThreadListState;
	/** Opens one review, such as a router `Link`. */
	reviewLink: (thread: TeamThreadData) => ReactElement;
}

const CHANGE_LABEL = {
	NEW: "New",
	UPDATED: "Changed",
	ABSENT: "No longer found",
} as const satisfies Record<ProjectProblemChange["change"], string>;

/**
 * The project review page: one sealed review of a team's work, with its observations and what changed since the last
 * review. The team's other reviews are beside it.
 */
export function ProjectReviewPage({ state, reviews, reviewLink }: ProjectReviewPageProps) {
	return (
		<StandardPageSurface>
			<PageLayout className="grid gap-6 space-y-0 lg:grid-cols-[16rem_minmax(0,1fr)]">
				<div className="flex min-w-0 flex-col gap-6">
					<ReviewBody state={state} />
				</div>
				<nav aria-label="Project reviews" className="lg:order-first">
					<TeamThreadList
						state={reviews}
						selectedReviewId={state.status === "ready" ? state.review.reviewId : undefined}
						threadLink={reviewLink}
					/>
				</nav>
			</PageLayout>
		</StandardPageSurface>
	);
}

function ReviewBody({ state }: { state: ProjectReviewState }) {
	if (state.status === "loading") {
		return (
			<div aria-hidden className="flex flex-col gap-4">
				<Skeleton className="h-8 w-2/3" />
				<Skeleton className="h-4 w-1/3" />
				<Skeleton className="h-32 w-full" />
			</div>
		);
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="This review could not load"
				onRetry={state.onRetry}
			/>
		);
	}
	const { review } = state;
	return (
		<>
			<div className="flex flex-col gap-1">
				<PageHeader title={threadTitle(review)} />
				{/* Not the header's description: that is a paragraph, and the time's tooltip is not phrasing content. */}
				<div className="text-sm text-muted-foreground">
					Reviewed <RelativeTime value={review.sealedAt} />
				</div>
			</div>
			{review.contentState === "SHOWN" ? (
				<>
					<p className="text-sm">
						<InlineLink render={state.coverageLink}>See what this review covered</InlineLink>
					</p>
					<Section title="Observations">
						<Observations state={state.observations} />
					</Section>
					<Section title="What changed since the last review">
						<Changes state={state.changes} />
					</Section>
				</>
			) : (
				<Alert>
					<AlertDescription>
						{EVIDENCE_GONE}. The observations of this version are no longer shown.
					</AlertDescription>
				</Alert>
			)}
		</>
	);
}

function Observations({ state }: { state: ProjectObservationsState }) {
	switch (state.status) {
		case "loading": {
			return <Skeleton aria-hidden className="h-24 w-full" />;
		}
		case "error": {
			return (
				<QueryErrorAlert
					error={state.error}
					title="Observations could not load"
					onRetry={state.onRetry}
				/>
			);
		}
		case "gone": {
			return <p className="text-sm text-muted-foreground">{EVIDENCE_GONE}</p>;
		}
		case "ready": {
			if (state.observations.length === 0) {
				return (
					<p className="text-sm text-muted-foreground">This review recorded no observations.</p>
				);
			}
			return (
				<>
					<ul className="flex flex-col gap-4">
						{state.observations.map((observation) => (
							<li
								key={observation.id}
								id={`observation-${observation.id}`}
								className="flex flex-col gap-1"
							>
								<h3 className="font-medium" dir="auto">
									{observation.practiceName}
								</h3>
								{observation.summary !== null && (
									<p className="text-sm whitespace-pre-line" dir="auto">
										{observation.summary}
									</p>
								)}
								{observation.problems.length > 0 && (
									<ul className="list-disc ps-5 text-sm">
										{observation.problems.map((problem) => (
											<li key={problem.id} dir="auto">
												{problem.summary}
											</li>
										))}
									</ul>
								)}
							</li>
						))}
					</ul>
					{state.more && (
						<p className="text-sm text-muted-foreground">
							This review has more observations than this page shows.
						</p>
					)}
				</>
			);
		}
	}
}

function Changes({ state }: { state: ProjectChangesState }) {
	switch (state.status) {
		case "loading": {
			return <Skeleton aria-hidden className="h-16 w-full" />;
		}
		case "error": {
			return (
				<QueryErrorAlert
					error={state.error}
					title="Changes could not load"
					onRetry={state.onRetry}
				/>
			);
		}
		case "first": {
			return (
				<p className="text-sm text-muted-foreground">
					This is the first review of this work, so there is nothing to compare yet.
				</p>
			);
		}
		case "not-comparable": {
			return (
				<p className="text-sm text-muted-foreground">
					This review cannot be compared with the last one.
				</p>
			);
		}
		case "ready": {
			const unchanged =
				state.unchanged === 0
					? undefined
					: `${formatNumber(state.unchanged)} ${state.unchanged === 1 ? "problem is" : "problems are"} unchanged since the last review.`;
			if (state.changes.length === 0) {
				return (
					<p className="text-sm text-muted-foreground">
						No problem is new, changed or no longer found since the last review.
						{unchanged !== undefined && ` ${unchanged}`}
					</p>
				);
			}
			return (
				<>
					<ul className="flex flex-col gap-2 text-sm">
						{state.changes.map((change) => (
							<li key={`${change.change}-${change.problemId}`} className="flex flex-col">
								<span className="font-medium">
									{CHANGE_LABEL[change.change]}: <bdi>{change.practiceName}</bdi>
								</span>
								<span dir="auto">{change.summary}</span>
							</li>
						))}
					</ul>
					{unchanged !== undefined && <p className="text-sm text-muted-foreground">{unchanged}</p>}
				</>
			);
		}
	}
}
