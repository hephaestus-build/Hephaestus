import { Link } from "@tanstack/react-router";
import type { ProfileReview } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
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
		.map(({ review, results }) => {
			const byPractice = new Map<string, ProfileReview["results"]>();
			for (const result of results) {
				const group = byPractice.get(result.practiceSlug) ?? [];
				group.push(result);
				byPractice.set(result.practiceSlug, group);
			}
			return { review, byPractice };
		});
	if (history.length < 2) {
		return null;
	}
	const practices = new Map<string, string>();
	for (const { results } of reviews) {
		for (const { practiceSlug, practiceName } of results) {
			if (!practices.has(practiceSlug)) {
				practices.set(practiceSlug, practiceName);
			}
		}
	}

	return (
		<Table aria-label="Practices by review">
			<TableHeader>
				<TableRow>
					<TableHead scope="col">Practice</TableHead>
					{history.map(({ review }) => (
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
				{[...practices].map(([slug, name]) => (
					<TableRow key={slug}>
						<TableHead scope="row" variant="body" className="whitespace-normal">
							{name}
						</TableHead>
						{history.map(({ review, byPractice }) => (
							<TableCell key={review.id}>
								{byPractice.get(slug)?.map((result) => (
									<Link
										key={result.id}
										to="/w/$workspaceSlug/reviews/$reviewId"
										params={{ workspaceSlug, reviewId: review.id }}
										search={{ result: result.id, mine: true }}
										className="inline-flex"
									>
										<StatusBadge def={definitionFor(OUTCOME_DEFS, result.outcome)} />
										<span className="sr-only">
											{" "}
											{name}, {formatDayTime(review.createdAt, today)}
										</span>
									</Link>
								)) ?? (
									<span className="text-muted-foreground" aria-label="No result">
										—
									</span>
								)}
							</TableCell>
						))}
					</TableRow>
				))}
			</TableBody>
		</Table>
	);
}
