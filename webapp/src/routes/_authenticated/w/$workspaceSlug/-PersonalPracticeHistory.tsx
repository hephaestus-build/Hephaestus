import { Link } from "@tanstack/react-router";
import { useState } from "react";
import type { ResultDetail, ResultList } from "@/api/types.gen";
import { ObservationFeedback } from "@/areas/mentor/feedback/ObservationFeedback";
import { PracticeReviewPair } from "@/areas/reviews/practice-profile/PracticeReviewPair";
import { PracticeWorkReviewHistory } from "@/areas/reviews/practice-profile/PracticeWorkReviewHistory";
import { ReviewResultDetails } from "@/areas/reviews/profile/ReviewResultRow";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { Section } from "@/components/patterns/page/Section";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, statusValues } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS, type Outcome } from "@/components/practice-vocabulary/outcome-defs";
import { reviewLevel } from "@/components/practice-vocabulary/practice-profile-address";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import { Skeleton } from "@/components/ui/skeleton";
import { Toggle } from "@/components/ui/toggle";
import { formatShortDay } from "@/lib/dates";
import type { LoadState } from "@/lib/panel-state";

import { useOwnPracticeResult } from "./-workspace-practices-reads";

export const PRACTICE_FEEDBACK_VIEWS = ["history", "feedback", "observations"] as const;
export type PracticeFeedbackView = (typeof PRACTICE_FEEDBACK_VIEWS)[number];

export function PersonalPracticeHistory({
	view,
	state,
	results,
	feedback,
	selected,
	onSelect,
	more,
	children,
}: {
	view: PracticeFeedbackView;
	state: LoadState;
	results: ResultList[];
	feedback: React.ComponentProps<typeof PracticeWorkReviewHistory>["feedback"];
	selected: string | undefined;
	onSelect: (id: string) => void;
	more: React.ReactNode;
	children: React.ReactNode;
}) {
	if (view === "history") {
		return (
			<>
				<PracticeWorkReviewHistory
					state={state.status === "ready" ? { ...state, results } : state}
					{...{ feedback, selected, onSelect, more }}
				/>
				{children}
			</>
		);
	}
	if (view === "observations") {
		return (
			<PersonalPracticeObservations {...{ state, results, selected, onSelect, more, children }} />
		);
	}
	return null;
}

function PersonalPracticeObservations({
	state,
	results,
	selected,
	onSelect,
	more,
	children,
}: {
	state: LoadState;
	results: ResultList[];
	selected: string | undefined;
	onSelect: (id: string) => void;
	more: React.ReactNode;
	children: React.ReactNode;
}) {
	const [text, setText] = useState("");
	const [outcomes, setOutcomes] = useState<Outcome[]>([]);
	const query = text.trim().toLowerCase();
	const filtered = results.filter(
		({ id, outcome, item, summary }) =>
			id === selected ||
			((outcomes.length === 0 || outcomes.includes(outcome)) &&
				`${item.label} ${item.title ?? ""} ${summary ?? ""}`.toLowerCase().includes(query)),
	);
	const hasFilter = query.length > 0 || outcomes.length > 0;
	return (
		<Section level={3} title="Observations">
			<FilterToolbar
				hasFilter={hasFilter}
				onReset={() => {
					setText("");
					setOutcomes([]);
				}}
			>
				<SearchInput
					aria-label="Search observations"
					placeholder="Search words or work, such as #15"
					value={text}
					onChange={(event) => setText(event.currentTarget.value)}
				/>
				{statusValues(OUTCOME_DEFS).map((outcome) => (
					<Toggle
						key={outcome}
						size="sm"
						variant="outline"
						pressed={outcomes.includes(outcome)}
						onPressedChange={(pressed) =>
							setOutcomes(
								pressed ? [...outcomes, outcome] : outcomes.filter((choice) => choice !== outcome),
							)
						}
					>
						{definitionFor(OUTCOME_DEFS, outcome).label}
					</Toggle>
				))}
			</FilterToolbar>
			{state.status === "loading" && <Skeleton className="h-24 w-full" />}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load your observations"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && filtered.length === 0 && (
				<p className="text-sm text-muted-foreground">
					{hasFilter
						? "No matching observations in the reviews shown."
						: "No observations in this period."}
				</p>
			)}
			{state.status === "ready" &&
				filtered.map((result) => (
					<div key={result.id} className="space-y-2 border-b pb-3">
						<div className="flex flex-wrap items-center gap-2">
							<Button
								variant={selected === result.id ? "outline" : "ghost"}
								onClick={() => onSelect(result.id)}
							>
								{result.item.label} · {formatShortDay(result.recordedAt)}
							</Button>
							<StatusBadge def={definitionFor(OUTCOME_DEFS, result.outcome)} />
						</div>
						{selected === result.id && children}
					</div>
				))}
			{selected !== undefined && !filtered.some(({ id }) => id === selected) && children}
			{more}
		</Section>
	);
}

export function SelectedPracticeResults({
	workspaceSlug,
	practiceId,
	practiceSlug,
	firstId,
	secondId,
	results,
	onCompare,
}: {
	workspaceSlug: string;
	practiceId: string;
	practiceSlug: string;
	firstId: string;
	secondId: string | undefined;
	results: ResultList[];
	onCompare: (id: string | undefined) => void;
}) {
	const first = useOwnPracticeResult(workspaceSlug, firstId);
	const second = useOwnPracticeResult(workspaceSlug, secondId);
	if (first.isError || second.isError) {
		const failure = first.isError ? first : second;
		return (
			<QueryErrorAlert
				title="We could not load this observation"
				error={failure.error}
				pending={failure.isFetching}
				onRetry={() => {
					void failure.refetch();
				}}
			/>
		);
	}
	if (first.isPending || (secondId !== undefined && second.isPending)) {
		return <Skeleton className="h-28 w-full" />;
	}
	if (
		first.data.practiceSlug !== practiceSlug ||
		(second.data !== undefined && second.data.practiceSlug !== practiceSlug)
	) {
		return <p className="text-sm">This observation belongs to another practice.</p>;
	}
	const openReview = (result: ResultDetail) => (
		<InlineLink
			render={
				<Link
					to="/w/$workspaceSlug/practices"
					params={{ workspaceSlug }}
					search={{ view: "yours", detail: [detailStackKey(reviewLevel(result.reviewId))] }}
				/>
			}
		>
			Open review of {result.item.label} · {formatShortDay(result.recordedAt)}
		</InlineLink>
	);
	const compare = (
		<ResultComparisonChoices earlier={first.data} results={results} onCompare={onCompare} />
	);
	if (second.data !== undefined) {
		return (
			<>
				{compare}
				<PracticeReviewPair first={first.data} second={second.data} openReview={openReview} />
				<Button variant="ghost" onClick={() => onCompare(undefined)}>
					Close comparison
				</Button>
			</>
		);
	}
	return (
		<Section
			level={3}
			title={first.data.item.title ?? first.data.item.label}
			description={formatShortDay(first.data.recordedAt)}
		>
			{compare}
			<ReviewResultDetails
				result={first.data}
				renderFeedback={(feedback) => (
					<ObservationFeedback
						feedback={feedback}
						links={{
							practicePage: (feedbackCard) => (
								<Link
									to="/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}"
									params={{ workspaceSlug, practiceId, practiceTab: "feedback" }}
									search={{ feedbackCard, feedbackView: "feedback", historyResult: firstId }}
									resetScroll={false}
								/>
							),
							conversation: <Link to="/w/$workspaceSlug/conversation" params={{ workspaceSlug }} />,
						}}
					/>
				)}
			/>
			{openReview(first.data)}
		</Section>
	);
}

function ResultComparisonChoices({
	earlier,
	results,
	onCompare,
}: {
	earlier: ResultDetail;
	results: ResultList[];
	onCompare: (id: string) => void;
}) {
	const ordered = results
		.filter(({ id }) => id !== earlier.id)
		.sort((left, right) => left.recordedAt.getTime() - right.recordedAt.getTime());
	const same = ordered.filter(({ item }) => item.id === earlier.item.id);
	const next = same.find(({ recordedAt }) => recordedAt > earlier.recordedAt);
	const different = ordered.filter(({ item }) => item.id !== earlier.item.id);
	return (
		<div className="flex flex-wrap gap-2">
			{next && (
				<Button variant="outline" size="sm" onClick={() => onCompare(next.id)}>
					Compare with next review
				</Button>
			)}
			{same.map(({ id, recordedAt }) => (
				<Button key={id} size="sm" variant="ghost" onClick={() => onCompare(id)}>
					Same work · {formatShortDay(recordedAt)}
				</Button>
			))}
			{different.map(({ id, item, recordedAt }) => (
				<Button key={id} size="sm" variant="ghost" onClick={() => onCompare(id)}>
					Different work · {item.label} · {formatShortDay(recordedAt)}
				</Button>
			))}
		</div>
	);
}
