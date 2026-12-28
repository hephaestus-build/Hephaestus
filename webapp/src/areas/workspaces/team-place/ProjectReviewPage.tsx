import type { ReactElement, ReactNode } from "react";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section, sectionTitleVariants } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { NotReadNote } from "@/components/practice-vocabulary/NotReadNote";
import { observationSummaryText } from "@/components/practice-vocabulary/observation-summary";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";

import { type ProjectComparisonState, ProjectReviewComparison } from "./ProjectReviewComparison";
import type {
	TeamAnchor,
	TeamCitation,
	TeamEntryData,
	TeamMemberWords,
} from "./team-place-entries";
import { EVIDENCE_GONE, type TeamThreadData, threadTitle } from "./team-threads";
import { problemAnchorId, TeamChoicePoint, type TeamChoicePointProps } from "./TeamChoicePoint";
import { TeamCitations } from "./TeamCitations";
import { TeamMemberMessage } from "./TeamMemberMessage";
import { TeamMentorMessage } from "./TeamMentorMessage";
import { TeamThreadList, type TeamThreadListState } from "./TeamThreadList";

/** Where focus goes when the discussion loads and Retry leaves, or a taken-back question takes its button along. */
export const DISCUSSION_HEADING_ID = "project-review-discussion-heading";

/** The review's title, which takes focus when a withdrawal takes its own button off the page. */
export const REVIEW_HEADING_ID = "project-review-heading";

/** One observation of the review, as plain text. The page shows no outcome badge and no severity. */
export interface ProjectObservation {
	id: string;
	practiceName: string;
	summary: string | null;
	withheld: boolean;
	/** What Hephaestus did not read of the work and of the other sources that the observation names. */
	notRead: string | null;
	problems: readonly { id: string; summary: string }[];
	/** The places in the work that the observation cites. */
	citations: readonly TeamCitation[];
}

/** `gone`: the work that the review read ended, so its observations are no longer shown. */
export type ProjectObservationsState =
	| PanelState<{ observations: readonly ProjectObservation[] }>
	| { status: "gone" };

/** The review's discussion, oldest message first. A review without a discussion has no message. */
export type ProjectDiscussionState = PanelState<{ entries: readonly TeamEntryData[] }>;

export type ProjectReviewState = PanelState<{
	review: TeamThreadData;
	observations: ProjectObservationsState;
	discussion: ProjectDiscussionState;
	/** Opens which parts of the work this review covered. */
	coverageLink: ReactElement;
	/** Shown only while the review's content is shown. */
	comparison: ProjectComparisonState;
}>;

export type ProjectProblem = ProjectObservation["problems"][number];

export interface ProjectReviewPageProps {
	state: ProjectReviewState;
	/** The team's decisions, below the observations. Only a review whose content is shown has them. */
	decisions?: ReactNode;
	/** What a member does about one problem, such as opening the form that records a decision on it. */
	problemDecision?: (problem: ProjectProblem, observation: ProjectObservation) => ReactNode;
	/** A choice can open the same form as the problem above, or link back to its draft. */
	choiceAction?: (problemId: string) => TeamChoicePointProps["decision"];
	/** Opens one cited place in the version that the review read, such as a router `Link`. */
	anchorLink: (anchor: TeamAnchor) => ReactElement;
	/** Withdraws the reviewed version. Shown only while the version's content is. */
	withdraw?: ReactElement;
	/** The form that asks Hephaestus in the discussion. Shown below the messages once they have loaded. */
	askQuestion?: ReactNode;
	/** What the reader can do with a member's message, such as taking back their own question. */
	memberMessageAction?: (message: TeamMemberWords) => ReactNode;
	/** The team project's sealed reviews. */
	reviews: TeamThreadListState;
	/** Opens one review, such as a router `Link`. */
	reviewLink: (thread: TeamThreadData) => ReactElement;
	/** Opens the team's page, which lists every version that the team submitted, also one without a review. */
	teamLink: ReactElement;
}

/** One sealed review of a team's work and its observations, with the team's other reviews beside it. */
export function ProjectReviewPage({
	state,
	withdraw,
	reviews,
	reviewLink,
	teamLink,
	...body
}: ProjectReviewPageProps) {
	const ready = state.status === "ready";
	const shown = ready && state.review.contentState === "SHOWN";
	return (
		<PageLayout className="@container/review">
			<PageHeader
				back={<PageBackLink render={teamLink}>Back to the team</PageBackLink>}
				title={ready ? threadTitle(state.review) : "Project review"}
				headingId={REVIEW_HEADING_ID}
				description={
					ready && (
						<span className="flex flex-wrap gap-x-4 gap-y-1">
							<span>
								Reviewed <RelativeTime value={state.review.sealedAt} />
							</span>
							{shown && (
								<InlineLink render={state.coverageLink}>See what this review covered</InlineLink>
							)}
						</span>
					)
				}
				actions={shown && state.observations.status !== "gone" ? withdraw : undefined}
			/>
			<div className="grid grid-cols-1 items-start gap-6 @4xl/review:grid-cols-[minmax(0,1fr)_16rem] @4xl/review:gap-8">
				<div className="flex min-w-0 flex-col gap-6">
					<ReviewBody state={state} {...body} />
				</div>
				<nav aria-label="Project reviews" className="min-w-0 space-y-3">
					<h2 className={sectionTitleVariants()}>Project reviews</h2>
					<TeamThreadList
						state={reviews}
						selectedReviewId={ready ? state.review.reviewId : undefined}
						threadLink={reviewLink}
					/>
				</nav>
			</div>
		</PageLayout>
	);
}

function ReviewBody({
	state,
	decisions,
	problemDecision,
	choiceAction,
	anchorLink,
	askQuestion,
	memberMessageAction,
}: Omit<ProjectReviewPageProps, "withdraw" | "reviews" | "reviewLink" | "teamLink">) {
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
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.review.contentState !== "SHOWN") {
		return (
			<Alert>
				<AlertDescription>
					{EVIDENCE_GONE}. The observations of this version are no longer shown.
				</AlertDescription>
			</Alert>
		);
	}
	return (
		<>
			<ProjectReviewComparison state={state.comparison} />
			<Section title="Observations">
				<Observations
					state={state.observations}
					problemDecision={problemDecision}
					anchorLink={anchorLink}
				/>
			</Section>
			{decisions}
			{/* The server answers 404 once the reviewed version has ended, so no discussion is read or shown then. */}
			<Section
				title={
					<span id={DISCUSSION_HEADING_ID} tabIndex={-1} className="focus-visible:outline-hidden">
						Discussion
					</span>
				}
				description="Only current team members can read this discussion."
			>
				<Discussion
					state={state.discussion}
					choiceAction={choiceAction}
					anchorLink={anchorLink}
					askQuestion={askQuestion}
					memberMessageAction={memberMessageAction}
				/>
			</Section>
		</>
	);
}

function Discussion({
	state,
	choiceAction,
	anchorLink,
	askQuestion,
	memberMessageAction,
}: { state: ProjectDiscussionState } & Pick<
	ProjectReviewPageProps,
	"choiceAction" | "anchorLink" | "askQuestion" | "memberMessageAction"
>) {
	const keepFocusOnDiscussion = useFocusOnLeave(DISCUSSION_HEADING_ID);
	switch (state.status) {
		case "loading": {
			return <Skeleton aria-hidden className="h-24 w-full" />;
		}
		case "error": {
			return (
				<QueryErrorAlert
					error={state.error}
					title="The discussion could not load"
					retryRef={keepFocusOnDiscussion}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			);
		}
		case "ready": {
			return (
				<div className="flex flex-col gap-6">
					{state.entries.length === 0 ? (
						<p className="text-sm text-muted-foreground">No messages in this review yet.</p>
					) : (
						// A div list, as the settings lists are: Safari drops the role of a marker-less native list.
						<div role="list" className="flex flex-col gap-4">
							{state.entries.map((entry, index) => (
								<div key={entry.message.id} role="listitem">
									{entry.kind === "MEMBER" ? (
										<TeamMemberMessage
											message={entry.message}
											action={
												entry.message.deleted ? undefined : memberMessageAction?.(entry.message)
											}
										/>
									) : (
										<TeamMentorMessage
											subject={`Team discussion message ${index + 1}`}
											message={entry.message}
											anchorLink={anchorLink}
										>
											{entry.message.choicePoint !== undefined && (
												<TeamChoicePoint
													choicePoint={entry.message.choicePoint}
													decision={choiceAction?.(entry.message.choicePoint.problemId)}
													anchorLink={anchorLink}
												/>
											)}
										</TeamMentorMessage>
									)}
								</div>
							))}
						</div>
					)}
					{askQuestion}
				</div>
			);
		}
	}
}

function Observations({
	state,
	problemDecision,
	anchorLink,
}: { state: ProjectObservationsState } & Pick<
	ProjectReviewPageProps,
	"problemDecision" | "anchorLink"
>) {
	switch (state.status) {
		case "loading": {
			return <Skeleton aria-hidden className="h-24 w-full" />;
		}
		case "error": {
			return (
				<QueryErrorAlert
					error={state.error}
					title="Observations could not load"
					pending={state.pending}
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
							<p className="text-sm whitespace-pre-line" dir="auto">
								{observationSummaryText(observation)}
							</p>
							<NotReadNote notRead={observation.notRead} />
							{observation.problems.length > 0 && (
								<ul className="list-disc ps-5 text-sm">
									{observation.problems.map((problem) => (
										<li key={problem.id}>
											<span
												id={problemAnchorId(problem.id)}
												tabIndex={-1}
												dir="auto"
												className="scroll-mt-24 rounded-sm focus:ring-2 focus:ring-ring focus-visible:outline-hidden"
											>
												{problem.summary}
											</span>
											{problemDecision !== undefined && (
												<div className="my-2">{problemDecision(problem, observation)}</div>
											)}
										</li>
									))}
								</ul>
							)}
							<TeamCitations citations={observation.citations} anchorLink={anchorLink} />
						</li>
					))}
				</ul>
			);
		}
	}
}
