import { Link } from "@tanstack/react-router";
import type { PracticeFeedbackActivity } from "@/api/types.gen";
import type { FeedbackSearch } from "@/areas/reviews/admin/practice-reviews/review-search";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableHead,
	TableHeader,
	TableRow,
	TableBody,
	TableCell,
} from "@/components/ui/table";
import { formatCalendarDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

interface FeedbackByPracticeProps {
	workspaceSlug: string;
	search: Partial<FeedbackSearch>;
	state: PanelState<{ weeks: PracticeFeedbackActivity[] }>;
}

function weekWindow(week: string, search: Partial<FeedbackSearch>) {
	const end = new Date(week);
	end.setUTCDate(end.getUTCDate() + 6);
	const last = end.toISOString().slice(0, 10);
	return {
		from: search.from !== undefined && search.from > week ? search.from : week,
		to: search.to !== undefined && search.to < last ? search.to : last,
		utcDates: true as const,
	};
}

function sumWeeks(weeks: PracticeFeedbackActivity[]) {
	const totals = {
		answered: 0,
		addressed: 0,
		disagree: 0,
		delivered: 0,
		met: 0,
		notMet: 0,
		withheld: 0,
		pieces: 0,
	};
	for (const week of weeks) {
		totals.delivered += week.delivered;
		totals.answered += week.answered;
		totals.addressed += week.addressed;
		totals.disagree += week.disagree;
		totals.met += week.met;
		totals.notMet += week.notMet;
		totals.withheld += week.withheld;
		totals.pieces += week.pieces;
	}
	return totals;
}

function SubsequentWork({ counts }: { counts: ReturnType<typeof sumWeeks> }) {
	const { met, notMet, delivered } = counts;
	const reviewed = met + notMet;
	if (delivered === 0) {
		return <span className="text-muted-foreground">No deliveries</span>;
	}
	return (
		<div className="min-w-40 space-y-1">
			<div aria-hidden className="flex h-2 overflow-hidden rounded-full bg-muted">
				<span
					className="w-(--share) bg-success"
					style={{ "--share": `${(100 * met) / delivered}%` }}
				/>
				<span
					className="w-(--share) bg-warning"
					style={{ "--share": `${(100 * notMet) / delivered}%` }}
				/>
			</div>
			<span className="text-xs tabular-nums">
				{reviewed === 0 ? (
					"No later review"
				) : (
					<>
						<strong className="font-medium text-success">
							{formatNumber(met)} of {formatNumber(reviewed)}
						</strong>{" "}
						met
					</>
				)}
			</span>
		</div>
	);
}

export function FeedbackByPractice({ state, workspaceSlug, search }: FeedbackByPracticeProps) {
	if (state.status === "loading") {
		return (
			<div role="region" aria-busy="true" aria-label="Loading practices">
				<Skeleton className="h-28 w-full" />
			</div>
		);
	}
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load feedback by practice" {...state} />;
	}
	if (state.weeks.length === 0) {
		return null;
	}
	const practices = new Map<string, PracticeFeedbackActivity[]>();
	for (const week of state.weeks) {
		const existing = practices.get(week.practiceSlug);
		if (existing) {
			existing.push(week);
		} else {
			practices.set(week.practiceSlug, [week]);
		}
	}
	const rows = Array.from(practices, ([slug, weeks]) => ({
		slug,
		name: weeks[0]?.practiceName ?? slug,
		weeks,
		counts: sumWeeks(weeks),
	})).sort((a, b) => b.counts.pieces - a.counts.pieces || a.name.localeCompare(b.name));
	return (
		<Section title="Feedback by practice">
			<Table aria-label="Feedback by practice" bordered>
				<TableHeader className="max-md:sr-only">
					<TableRow>
						<TableHead scope="col">Practice</TableHead>
						<TableHead scope="col" numeric>
							Withheld
						</TableHead>
						<TableHead scope="col" numeric>
							Delivered
						</TableHead>
						<TableHead scope="col">Answers</TableHead>
						<TableHead scope="col">Next review</TableHead>
						<TableHead scope="col" numeric>
							Not met
						</TableHead>
						<TableHead scope="col" numeric>
							No later review
						</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					{rows.map(({ slug, name, weeks, counts }) => {
						const target = (
							delivery?: FeedbackSearch["state"],
							assessment?: FeedbackSearch["assessment"],
							week?: string,
							answer?: FeedbackSearch["answer"],
						) => (
							<Link
								to="/w/$workspaceSlug/admin/practices/reviews/feedback"
								params={{ workspaceSlug }}
								search={{
									...search,
									practiceSlug: [slug],
									state: delivery ?? search.state,
									assessment: assessment ?? search.assessment,
									answer: answer ?? search.answer,
									...(week === undefined ? {} : weekWindow(week, search)),
								}}
								hash="feedback-history"
							/>
						);
						const answers = (row: typeof counts, week?: string) => {
							if (row.answered === 0) {
								return <span className="text-muted-foreground">No visible answers</span>;
							}
							const answerLink = (answer: NonNullable<FeedbackSearch["answer"]>, label: string) => (
								<InlineLink
									render={target(["DELIVERED"], undefined, week, answer)}
									aria-label={`${label} for ${name}`}
									className={answer === "DISAGREE" ? "font-medium text-warning" : undefined}
								>
									{label}
								</InlineLink>
							);
							return (
								<div className="flex flex-wrap gap-x-3 gap-y-1 tabular-nums">
									{answerLink(
										search.answer ?? "ANSWERED",
										`${formatNumber(row.answered)} answered`,
									)}
									{row.disagree > 0 &&
										answerLink(
											"DISAGREE",
											row.disagree === 1
												? "1 disagreement"
												: `${formatNumber(row.disagree)} disagreements`,
										)}
									{row.addressed > 0 &&
										answerLink("ADDRESSED", `${formatNumber(row.addressed)} addressed`)}
								</div>
							);
						};
						return (
							<TableRow key={slug} className="max-md:grid max-md:grid-cols-2">
								<TableCell className="min-w-48 whitespace-normal max-md:col-span-2">
									<InlineLink render={target()}>{name}</InlineLink>
									{weeks.length > 1 && (
										<Collapsible>
											<CollapsibleSummary>By week</CollapsibleSummary>
											<CollapsibleContent>
												<ul aria-label={`Feedback by week for ${name}`} className="space-y-3">
													{[...weeks].reverse().map((week) => (
														<li key={week.week} className="space-y-1 text-xs">
															<time dateTime={week.week}>
																Week of {formatCalendarDate(new Date(week.week))}
															</time>
															{(search.from === undefined || search.utcDates) &&
																answers(week, week.week)}
															<SubsequentWork counts={week} />
															{/* A local day can straddle two UTC weeks. The date picker cannot express that intersection. */}
															{week.delivered === 0 ||
															(search.from !== undefined && !search.utcDates) ? (
																<span>{formatNumber(week.delivered)} delivered</span>
															) : (
																<InlineLink
																	render={target(["DELIVERED"], search.assessment, week.week)}
																>
																	{formatNumber(week.delivered)} delivered
																</InlineLink>
															)}
														</li>
													))}
												</ul>
											</CollapsibleContent>
										</Collapsible>
									)}
								</TableCell>
								<TableCell numeric className="max-md:text-left">
									<span className="me-1 text-xs text-muted-foreground md:hidden">Withheld</span>
									{counts.withheld > 0 ? (
										<InlineLink
											render={target(
												search.state?.filter(
													(value) => value === "WITHHELD" || value === "REJECTED",
												) ?? ["WITHHELD", "REJECTED"],
											)}
											aria-label={`${formatNumber(counts.withheld)} withheld for ${name}`}
										>
											{formatNumber(counts.withheld)}
										</InlineLink>
									) : (
										"0"
									)}
								</TableCell>
								<TableCell numeric className="max-md:text-left">
									<span className="me-1 text-xs text-muted-foreground md:hidden">Delivered</span>
									{counts.delivered > 0 ? (
										<InlineLink
											render={target(["DELIVERED"])}
											aria-label={`${formatNumber(counts.delivered)} delivered for ${name}`}
										>
											{formatNumber(counts.delivered)}
										</InlineLink>
									) : (
										"0"
									)}
								</TableCell>
								<TableCell className="whitespace-normal max-md:col-span-2 md:max-w-44">
									{answers(counts)}
								</TableCell>
								<TableCell className="max-md:col-span-2">
									<span className="block text-xs text-muted-foreground md:hidden">Next review</span>
									{counts.met > 0 ? (
										<InlineLink render={target(["DELIVERED"], "MET")}>
											<SubsequentWork counts={counts} />
											<span className="sr-only"> at the next review for {name}</span>
										</InlineLink>
									) : (
										<SubsequentWork counts={counts} />
									)}
								</TableCell>
								<TableCell numeric className="max-md:text-left">
									<span className="me-1 text-xs text-muted-foreground md:hidden">Not met</span>
									{counts.notMet === 0 ? (
										"0"
									) : (
										<InlineLink
											render={target(["DELIVERED"], "NOT_MET")}
											aria-label={`${formatNumber(counts.notMet)} not met at the next review for ${name}`}
										>
											{formatNumber(counts.notMet)}
										</InlineLink>
									)}
								</TableCell>
								<TableCell numeric className="max-md:text-left">
									<span className="me-1 text-xs text-muted-foreground md:hidden">
										No later review
									</span>
									{counts.delivered === counts.met + counts.notMet ? (
										"0"
									) : (
										<InlineLink
											render={target(["DELIVERED"], "NONE")}
											aria-label={`${formatNumber(counts.delivered - counts.met - counts.notMet)} with no later review for ${name}`}
										>
											{formatNumber(counts.delivered - counts.met - counts.notMet)}
										</InlineLink>
									)}
								</TableCell>
							</TableRow>
						);
					})}
				</TableBody>
			</Table>
		</Section>
	);
}
