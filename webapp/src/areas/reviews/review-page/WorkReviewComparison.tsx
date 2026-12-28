import { Link } from "@tanstack/react-router";
import { ArrowRightIcon } from "lucide-react";
import type { ProfileReview } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { useNow } from "@/hooks/use-now";
import { formatDayTime } from "@/lib/dates";

export function WorkReviewComparison({
	workspaceSlug,
	reviews,
}: {
	workspaceSlug: string;
	reviews: readonly ProfileReview[];
}) {
	const today = new Date(useNow());
	const history = reviews
		.filter((entry) => entry.results.length > 0)
		.sort((a, b) => b.review.createdAt.getTime() - a.review.createdAt.getTime());
	const [latest, previous] = history;
	if (!latest || !previous) {
		return null;
	}
	const practices = new Map<string, string>();
	for (const { results } of history) {
		for (const result of results) {
			if (!practices.has(result.practiceSlug)) {
				practices.set(result.practiceSlug, result.practiceName);
			}
		}
	}
	const rows = [...practices]
		.map(([slug, name]) => {
			const answers = history.map(({ results }) =>
				results.filter((row) => row.practiceSlug === slug),
			);
			const [after, before] = answers;
			const same =
				after?.length === before?.length &&
				after !== undefined &&
				after.length <= 1 &&
				after[0]?.outcome === before?.[0]?.outcome;
			return { slug, name, answers, same };
		})
		.sort((a, b) => Number(a.same) - Number(b.same));
	return (
		<Table aria-label="Practices by review">
			<TableHeader>
				<TableRow>
					<TableHead scope="col">Practice</TableHead>
					<TableHead scope="col">Since the previous review</TableHead>
					{history.slice(2).map(({ review }) => (
						<TableHead scope="col" key={review.id}>
							<InlineLink
								render={
									<Link
										to="/w/$workspaceSlug/reviews/$reviewId"
										params={{ workspaceSlug, reviewId: review.id }}
										search={{ mine: true }}
									/>
								}
							>
								<time dateTime={review.createdAt.toISOString()}>
									{formatDayTime(review.createdAt, today)}
								</time>
							</InlineLink>
						</TableHead>
					))}
				</TableRow>
			</TableHeader>
			<TableBody>
				{rows.map(({ slug, name, answers, same }) => {
					function results(index: number) {
						const entries = answers[index];
						const review = history[index]?.review;
						if (entries === undefined || entries.length === 0 || !review) {
							return (
								<span className="text-muted-foreground">
									{index === 0 ? "Not reviewed this time" : "No earlier result"}
								</span>
							);
						}
						return entries.map((result) => {
							const { label } = definitionFor(OUTCOME_DEFS, result.outcome);
							const when = formatDayTime(review.createdAt, today);
							return (
								<InlineLink
									key={result.id}
									tone={index === 0 && !same ? "action" : "muted"}
									title={when}
									aria-label={`${label} ${name}, ${when}`}
									render={
										<Link
											to="/w/$workspaceSlug/reviews/$reviewId"
											params={{ workspaceSlug, reviewId: review.id }}
											search={{ result: result.id, mine: true }}
										/>
									}
								>
									{label}
								</InlineLink>
							);
						});
					}
					return (
						<TableRow key={slug}>
							<TableHead scope="row" variant="body" className="whitespace-normal">
								{name}
							</TableHead>
							<TableCell>
								<div className="flex flex-wrap items-center gap-2">
									{same ? (
										<>
											{results(0)}
											<span className="text-xs text-muted-foreground">Unchanged</span>
										</>
									) : (
										<>
											{results(1)}
											<ArrowRightIcon className="size-4 text-muted-foreground" aria-hidden />
											<span className="sr-only">to</span>
											{results(0)}
										</>
									)}
								</div>
							</TableCell>
							{history.slice(2).map(({ review }, i) => (
								<TableCell key={review.id}>{results(i + 2)}</TableCell>
							))}
						</TableRow>
					);
				})}
			</TableBody>
		</Table>
	);
}
