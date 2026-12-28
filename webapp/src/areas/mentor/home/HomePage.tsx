import { ArrowRight } from "lucide-react";
import type { ReactElement, ReactNode } from "react";
import type { ResultList } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { PracticeWorkStrip } from "@/components/practice-vocabulary/PracticeWorkStrip";
import { InlineLink } from "@/components/ui/inline-link";
import { formatDate } from "@/lib/dates";
import { itemName } from "@/lib/item-kinds";

import { FeedbackCardsInfo } from "@/areas/mentor/feedback/FeedbackCardsInfo";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { rendersContent } from "@/lib/react-node";
import { hasText } from "@/lib/text";

interface HomePageProps {
	feedback?: ReactNode;
	feedbackLink?: ReactElement;
	steps?: ReactNode;
	plansLink?: ReactElement;
	goal?: ReactNode;
	plansFirst?: boolean;
	firstSteps?: ReactNode;
	progress?: ReactNode;
	ask?: ReactNode;
	empty?: ReactNode;
}

export function HomePage({
	feedback,
	feedbackLink,
	steps,
	plansLink,
	goal,
	plansFirst = false,
	firstSteps,
	progress,
	ask,
	empty,
}: HomePageProps) {
	const plans = rendersContent(steps) && (
		<Section key="plans" title="Your plans" actions={plansLink}>
			{steps}
		</Section>
	);
	return (
		<PageLayout width="reading">
			<PageHeader
				title="Home"
				actions={
					<>
						{!rendersContent(feedback) && feedbackLink}
						{!rendersContent(steps) && plansLink}
						{ask}
					</>
				}
			/>
			{empty}
			{plansFirst && plans}
			{rendersContent(feedback) && (
				<Section title="Your feedback" info={<FeedbackCardsInfo />} actions={feedbackLink}>
					{feedback}
				</Section>
			)}
			{progress}
			{firstSteps}
			{!plansFirst && plans}
			{rendersContent(goal) && (
				<Section id="goal" title="Your goal">
					{goal}
				</Section>
			)}
		</PageLayout>
	);
}

export type HomeResult = Pick<
	ResultList,
	"id" | "item" | "outcome" | "recordedAt" | "summary" | "practiceName" | "reviewId"
>;

function ResultExample({
	result,
	onOpen,
}: {
	result: HomeResult;
	onOpen: (result: HomeResult) => void;
}) {
	return (
		<div className="min-w-0 space-y-2 p-4 text-sm">
			<div className="flex flex-wrap items-center justify-between gap-2">
				<StatusBadge def={definitionFor(OUTCOME_DEFS, result.outcome)} />
				<time className="text-xs text-muted-foreground" dateTime={result.recordedAt.toISOString()}>
					{formatDate(result.recordedAt)}
				</time>
			</div>
			<InlineLink tone="action" onClick={() => onOpen(result)}>
				{itemName(result.item)} {result.item.title}
				<ArrowRight className="size-3.5" aria-hidden />
			</InlineLink>
			{hasText(result.summary) && <p className="wrap-anywhere">{result.summary}</p>}
		</div>
	);
}

/** Results come from one workspace and practice, newest first. Show the recorded words of each review. */
export function HomeComparison({
	results,
	workspace,
	history,
	onOpen,
}: {
	results: readonly HomeResult[];
	workspace?: string;
	history: ReactNode;
	onOpen: (result: HomeResult) => void;
}) {
	const latest = results[0];
	if (!latest) {
		return null;
	}
	const earlier =
		results.find(
			(result) => result.outcome !== latest.outcome && result.item.id !== latest.item.id,
		) ?? results.find((result) => result.item.id !== latest.item.id);
	return (
		<div className="@container/comparison overflow-hidden rounded-xl border">
			<div className="flex flex-wrap items-center justify-between gap-2 border-b bg-muted/30 px-4 py-2.5">
				<h3 className="text-sm font-semibold">{latest.practiceName}</h3>
				{hasText(workspace) && <span className="text-xs text-muted-foreground">{workspace}</span>}
			</div>
			<div
				className={
					earlier
						? "grid divide-y @lg/comparison:grid-cols-2 @lg/comparison:divide-x @lg/comparison:divide-y-0"
						: undefined
				}
			>
				{earlier && <ResultExample result={earlier} onOpen={onOpen} />}
				<ResultExample result={latest} onOpen={onOpen} />
			</div>
			<div className="border-t px-4 py-2">
				<PracticeWorkStrip
					marks={results
						.slice(0, 5)
						.reverse()
						.map(({ id, item, recordedAt, outcome }) => ({
							id,
							work: itemName(item),
							at: recordedAt,
							outcome,
						}))}
					onOpenResult={(id) => {
						const result = results.find((entry) => entry.id === id);
						if (result) {
							onOpen(result);
						}
					}}
					openHistory={history}
				/>
			</div>
		</div>
	);
}

export function GoalSummary({
	words,
	workspaceName,
	onEdit,
}: {
	words?: string;
	workspaceName?: string;
	onEdit: () => void;
}) {
	const saved = hasText(words);
	return (
		<div className="space-y-1 text-sm">
			<div className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
				<p className={saved ? "wrap-anywhere" : "text-muted-foreground"}>
					{saved ? words : "You have no goal yet."}
				</p>
				<Button size="sm" variant="outline" onClick={onEdit}>
					{saved ? "Edit" : "Set a goal"}
				</Button>
			</div>
			{saved && hasText(workspaceName) && <p className="text-muted-foreground">{workspaceName}</p>}
		</div>
	);
}
