import { Link } from "@tanstack/react-router";
import type { ProfileReview, ResultList } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { reviewChange } from "@/components/practice-vocabulary/review-change";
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
	if (history.length < 2) {
		return null;
	}
	const practices = new Map<string, string>();
	const columns = history.map(({ review, results, positionOnWork, totalOnWork }) => {
		const answers = new Map<string, ResultList[]>();
		for (const result of results) {
			const { practiceSlug, practiceName } = result;
			if (!practices.has(practiceSlug)) {
				practices.set(practiceSlug, practiceName);
			}
			const entries = answers.get(practiceSlug) ?? [];
			entries.push(result);
			answers.set(practiceSlug, entries);
		}
		return {
			review,
			label: positionOnWork === totalOnWork ? "Most recent" : `Review ${positionOnWork}`,
			answers,
			when: formatDayTime(review.createdAt, today),
			params: { workspaceSlug, reviewId: review.id },
		};
	});
	const rows = [...practices]
		.map(([slug, name]) => {
			const latest = columns[0]?.answers.get(slug);
			const previous = columns[1]?.answers.get(slug);
			return { slug, name, change: reviewChange(previous ?? [], latest ?? []) };
		})
		.sort((a, b) => a.change.order - b.change.order);
	return (
		<Table bordered aria-label="Practices by review">
			<TableHeader>
				<TableRow variant="static">
					<TableHead scope="col" className="sticky start-0 z-10 bg-card">
						Practice
					</TableHead>
					{columns.map(({ review, params, when, label }) => (
						<TableHead scope="col" key={review.id}>
							<InlineLink
								render={
									<Link
										to="/w/$workspaceSlug/reviews/$reviewId"
										params={params}
										search={{ mine: true }}
									/>
								}
							>
								<span className="block">{label}</span>
								<time
									className="text-xs font-normal text-muted-foreground"
									dateTime={review.createdAt.toISOString()}
								>
									{when}
								</time>
							</InlineLink>
						</TableHead>
					))}
				</TableRow>
			</TableHeader>
			<TableBody>
				{rows.map(({ slug, name, change }) => (
					<TableRow key={slug}>
						<TableHead scope="row" variant="body" className="sticky start-0 z-10 bg-card">
							<div className="w-28 wrap-anywhere sm:w-auto sm:min-w-44">
								{name}
								<span className="block text-xs font-normal text-muted-foreground">
									{change.label}
								</span>
							</div>
						</TableHead>
						{columns.map(({ review, params, answers, when }) => {
							const entries = answers.get(slug);
							return (
								<TableCell key={review.id}>
									{entries ? (
										<div className="flex flex-col items-start gap-1">
											{entries.map((result) => {
												const def = definitionFor(OUTCOME_DEFS, result.outcome);
												return (
													<StatusBadge
														key={result.id}
														def={def}
														aria-label={`${def.label} ${name}, ${when}`}
														render={
															<Link
																to="/w/$workspaceSlug/reviews/$reviewId"
																params={params}
																search={{ result: result.id, mine: true }}
															/>
														}
													/>
												);
											})}
										</div>
									) : (
										<span className="text-muted-foreground">No result</span>
									)}
								</TableCell>
							);
						})}
					</TableRow>
				))}
			</TableBody>
		</Table>
	);
}
