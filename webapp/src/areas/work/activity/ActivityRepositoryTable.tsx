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
		<Table bordered aria-label="Repositories">
			<TableHeader>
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
			<TableBody>
				{rows.map((row) => {
					const { repository, counts } = row;
					return (
						<TableRow key={row.rowKey} variant="static">
							<TableCell className="sticky left-0 z-20 bg-card pl-3 font-medium">
								<span className="block min-w-36 wrap-anywhere whitespace-normal">
									{repositoryLink ? (
										<InlineLink render={repositoryLink(repository.key)}>
											{repository.key}
										</InlineLink>
									) : (
										repository.key
									)}
								</span>
							</TableCell>
							<TableCell numeric className="font-semibold">
								{counts.contributions === 0 ? <NoneMark /> : counts.contributions}
							</TableCell>
							{CATEGORIES.map((category) => (
								<TableCell key={category} numeric className="last:pr-3">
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
