import { ArrowRight } from "lucide-react";
import { useState, type ReactElement, type ReactNode } from "react";
import type { ResultList, PracticeStanding, ReviewResult } from "@/api/types.gen";
import { dateText } from "@/areas/mentor/plans/own-plan";
import { PRACTICE_STANDING_DEFS } from "@/areas/reviews/vocabulary/practice-group-standing-defs";
import {
	countPracticeStandings,
	STANDING_SEGMENTS,
} from "@/areas/reviews/vocabulary/standing-counts";
import { StandingSummaryBox } from "@/areas/reviews/vocabulary/StandingSummaryBox";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Select,
	SelectTrigger,
	SelectValue,
	SelectContent,
	requireSelection,
} from "@/components/ui/select";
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
	reviews?: ReactNode;
	plansLink?: ReactElement;
	goal?: ReactNode;
	plansFirst?: boolean;
	firstSteps?: ReactNode;
	progress?: ReactNode;
	ask?: ReactElement;
	empty?: ReactNode;
}

export function HomePage({
	feedback,
	feedbackLink,
	steps,
	reviews,
	plansLink,
	goal,
	plansFirst = false,
	firstSteps,
	progress,
	ask,
	empty,
}: HomePageProps) {
	const plans = rendersContent(steps) && (
		<Section key="plans" title="Your plans">
			{steps}
		</Section>
	);
	return (
		<PageLayout width="reading">
			<PageHeader
				title="Home"
				actions={ask}
				description={
					(feedbackLink ?? plansLink) && (
						<span className="flex flex-wrap items-baseline gap-5">
							{feedbackLink}
							{plansLink}
						</span>
					)
				}
			/>
			{empty}
			{firstSteps}
			{plansFirst && plans}
			{plansFirst && reviews}
			{rendersContent(feedback) && (
				<Section title="Your feedback" info={<FeedbackCardsInfo />}>
					{feedback}
				</Section>
			)}
			{(rendersContent(goal) || rendersContent(progress)) && (
				<Section title="Your progress">
					{rendersContent(goal) && (
						<div id="goal" className="space-y-1">
							<h3 className="text-sm font-semibold">Your goal</h3>
							{goal}
						</div>
					)}
					{progress}
				</Section>
			)}
			{!plansFirst && plans}
			{!plansFirst && reviews}
		</PageLayout>
	);
}

export type HomeResult = Pick<
	ResultList,
	"id" | "item" | "outcome" | "recordedAt" | "summary" | "practiceName" | "reviewId"
>;

type Evidence = (result: HomeResult) => ReactNode;

function ResultExample({
	evidence,
	result,
	onOpen,
}: {
	evidence?: Evidence;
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
			{evidence
				? evidence(result)
				: hasText(result.summary) && <p className="wrap-anywhere">{result.summary}</p>}
		</div>
	);
}

/** Results come from one workspace and practice, newest first. Show the recorded words of each review. */
export function HomeComparison({
	evidence,
	results,
	workspace,
	history,
	onOpen,
}: {
	evidence?: Evidence;
	results: readonly HomeResult[];
	workspace?: string;
	history: ReactNode;
	onOpen: (result: HomeResult) => void;
}) {
	const [baseline, setBaseline] = useState<string>();
	const latest = results[0];
	if (!latest) {
		return null;
	}
	const previous = results
		.slice(1)
		.filter((row) => formatDate(row.recordedAt) !== formatDate(latest.recordedAt));
	const earlier =
		previous.find((row) => row.id === baseline) ??
		[...previous].reverse().find((row) => row.outcome !== latest.outcome) ??
		previous.at(-1);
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
				{earlier && <ResultExample evidence={evidence} result={earlier} onOpen={onOpen} />}
				<ResultExample evidence={evidence} result={latest} onOpen={onOpen} />
			</div>
			<div className="flex flex-wrap items-center justify-between gap-2 border-t px-4 py-2">
				{previous.length > 1 && earlier && (
					<div className="flex min-w-0 flex-wrap items-center gap-2 text-xs text-muted-foreground">
						Compare with
						<Select
							items={previous.map((row) => ({
								value: row.id,
								label: `${formatDate(row.recordedAt)} · ${itemName(row.item)}`,
							}))}
							value={earlier.id}
							onValueChange={requireSelection<string>(setBaseline)}
						>
							<SelectTrigger aria-label="Compare with" size="sm">
								<SelectValue />
							</SelectTrigger>
							<SelectContent aria-label="Earlier results" />
						</Select>
					</div>
				)}
				{history}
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
		<div className="flex items-baseline justify-between gap-2 text-sm">
			<p className={saved ? "wrap-anywhere" : "text-muted-foreground"}>
				{saved ? words : "What do you want to get better at?"}
				{saved && hasText(workspaceName) && (
					<span className="ms-2 text-xs text-muted-foreground">{workspaceName}</span>
				)}
			</p>
			<Button size="sm" variant={saved ? "ghost" : "outline"} onClick={onEdit}>
				{saved ? "Edit" : "Set a goal"}
			</Button>
		</div>
	);
}

type HomeStanding = Pick<PracticeStanding, "name" | "slug" | "standing">;

export function HomeStandings({
	rows,
	footer,
	label,
	all,
	link,
}: {
	rows: readonly HomeStanding[];
	footer?: ReactNode;
	label: string;
	all: ReactNode;
	link: (slug: string) => ReactElement;
}) {
	const visible = STANDING_SEGMENTS.flatMap(({ standing }) =>
		rows.filter((row) => row.standing === standing),
	).slice(0, 5);
	return (
		<StandingSummaryBox layout="fill" counts={countPracticeStandings(rows)} label={label}>
			{all}
			<ul aria-label="Practices on Home" className="w-full divide-y border-t">
				{visible.map((row) => (
					<li
						key={row.slug}
						className="flex flex-wrap items-center justify-between gap-2 py-2 last:pb-0"
					>
						<InlineLink render={link(row.slug)} size="sm">
							{row.name}
						</InlineLink>
						<StatusBadge wrap def={definitionFor(PRACTICE_STANDING_DEFS, row.standing)} />
					</li>
				))}
			</ul>
			{footer}
		</StandingSummaryBox>
	);
}

export function ContactDetails({
	names,
	dates,
}: {
	names: readonly string[];
	dates: readonly { name: string; date: string }[];
}) {
	return (
		<div className="space-y-2 text-sm">
			{names.length > 0 && <p>{names.join(", ")}</p>}
			{dates.map((step) => (
				<div
					key={step.name + step.date}
					className="flex flex-wrap justify-between gap-2 border-t pt-2"
				>
					{step.name}
					<time dateTime={step.date} className="text-muted-foreground">
						{dateText(step.date)}
					</time>
				</div>
			))}
		</div>
	);
}

export function RecentResults({
	rows,
	link,
}: {
	rows: readonly Pick<ReviewResult, "id" | "practiceName" | "item" | "outcome" | "recordedAt">[];
	link: (id: string) => ReactElement;
}) {
	return (
		<ul className="divide-y rounded-xl border">
			{rows.map((row) => (
				<li key={row.id} className="space-y-1 p-4 text-sm">
					<div className="flex flex-wrap items-center justify-between gap-2">
						<InlineLink render={link(row.id)} tone="action">
							{row.practiceName}
						</InlineLink>
						<StatusBadge def={definitionFor(OUTCOME_DEFS, row.outcome)} />
					</div>
					<p className="text-muted-foreground">
						{itemName(row.item)} {row.item.title} · {formatDate(row.recordedAt)}
					</p>
				</li>
			))}
		</ul>
	);
}
