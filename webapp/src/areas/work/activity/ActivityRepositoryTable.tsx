import type { ReactElement } from "react";
import type { ActivityRepository } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import type { ProviderType } from "@/lib/provider/provider-terms";
import { activityCountLabel } from "./activity-kind-defs";

import { NoneMark } from "./ActionChip";
import type { PersonCounts } from "./activity-people-rows";
import { ActivityCountCell, ActivityCountHeader, type CountedCategory } from "./ActivityCountCell";

/** Displayed counts with their actual stable row identity, from either supported read. */
export interface ActivityRepositoryRow {
	rowKey: string;
	repository: Pick<ActivityRepository, "key" | "name">;
	counts: PersonCounts;
}

export interface ActivityRepositoryTableProps {
	repositories: readonly ActivityRepositoryRow[];
	providerType: ProviderType;
	repositoryLink?: (key: string, category?: CountedCategory) => ReactElement;
}

const CATEGORIES: readonly CountedCategory[] = ["pull-requests", "reviews", "issues"];

/**
 * One person's counts in each repository, most contributions first, in the people table's own
 * cells, so a row here reads like that person's row there.
 */
export function ActivityRepositoryTable({
	repositories,
	providerType,
	repositoryLink,
}: ActivityRepositoryTableProps) {
	const rows = [...repositories].sort(
		(a, b) =>
			b.counts.contributions - a.counts.contributions ||
			a.repository.key.localeCompare(b.repository.key),
	);
	return (
		<div className="@container">
			<Table bordered aria-label="Repositories" className="@max-lg:block">
				<TableHeader className="@max-lg:sr-only">
					<TableRow variant="static">
						<TableHead className="sticky left-0 z-20 bg-card pl-3 text-muted-foreground">
							Repository
						</TableHead>
						<TableHead numeric className="w-px text-muted-foreground">
							Contributions
						</TableHead>
						{CATEGORIES.map((category) => (
							<TableHead key={category} numeric className="w-px text-muted-foreground last:pr-3">
								<ActivityCountHeader category={category} providerType={providerType} />
							</TableHead>
						))}
					</TableRow>
				</TableHeader>
				<TableBody className="@max-lg:block">
					{rows.map((row) => {
						const { repository, counts } = row;
						return (
							<TableRow
								key={row.rowKey}
								variant="static"
								className="@max-lg:grid @max-lg:grid-cols-[minmax(0,1fr)_auto]"
							>
								<TableCell className="pl-3 font-medium @max-lg:px-3">
									<span className="block wrap-anywhere whitespace-normal @lg:min-w-36">
										{repositoryLink ? (
											<InlineLink render={repositoryLink(repository.key)}>
												{repository.key}
											</InlineLink>
										) : (
											repository.key
										)}
									</span>
								</TableCell>
								<TableCell numeric className="font-semibold @max-lg:px-3">
									<span
										className="block text-xs font-normal text-muted-foreground @lg:hidden"
										aria-hidden
									>
										Contributions
									</span>
									{counts.contributions === 0 ? <NoneMark /> : counts.contributions}
								</TableCell>
								{CATEGORIES.map((category) => (
									<TableCell
										key={category}
										numeric
										className="last:pr-3 @max-lg:col-span-2 @max-lg:flex @max-lg:items-center @max-lg:justify-between @max-lg:px-3 @max-lg:py-1"
									>
										<span aria-hidden className="text-muted-foreground @lg:hidden">
											{activityCountLabel(category, providerType)}
										</span>
										{repositoryLink && hasCount(category, counts) ? (
											<InlineLink render={repositoryLink(repository.key, category)}>
												<ActivityCountCell
													category={category}
													counts={counts}
													providerType={providerType}
												/>
											</InlineLink>
										) : (
											<ActivityCountCell
												category={category}
												counts={counts}
												providerType={providerType}
											/>
										)}
									</TableCell>
								))}
							</TableRow>
						);
					})}
				</TableBody>
			</Table>
		</div>
	);
}

function hasCount(category: CountedCategory, counts: PersonCounts) {
	switch (category) {
		case "pull-requests": {
			return counts.pullRequestsOpened + counts.pullRequestsMerged > 0;
		}
		case "reviews": {
			return counts.pullRequestsReviewed > 0;
		}
		case "issues": {
			return counts.issuesOpened > 0;
		}
	}
}
