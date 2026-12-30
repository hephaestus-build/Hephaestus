import type { ActivityRepository } from "@/api/types.gen";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/ladder";
import { count } from "@/integrations/items/phrasing";
import { isAvailableReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { capitalise } from "@/lib/text";
import { ActivityProvider } from "./activity-grammar";
import { repositoryNoun } from "./activity-options";

import { NoneMark } from "./ActionChip";
import type { PersonCounts } from "./activity-people-rows";
import { ActivityCountCell, ActivityCountHeader, type CountedCategory } from "./ActivityCountCell";

/** Displayed counts with their actual stable row identity, from either supported read. */
export interface ActivityRepositoryRow {
	rowKey: string;
	repository: Pick<ActivityRepository, "key" | "reference">;
	counts: PersonCounts & { comments?: number };
}

export interface ActivityRepositoryTableProps {
	repositories: readonly ActivityRepositoryRow[];
}

const CATEGORIES: readonly CountedCategory[] = ["pull-requests", "reviews", "issues"];

/**
 * One person's counts in each repository, most contributions first, in the people table's own
 * cells, so a row here reads like that person's row there.
 */
export function ActivityRepositoryTable({ repositories }: ActivityRepositoryTableProps) {
	const rows = [...repositories].sort(
		(a, b) =>
			b.counts.contributions - a.counts.contributions ||
			refText(a.repository.reference, "placed").localeCompare(
				refText(b.repository.reference, "placed"),
			),
	);
	const providers = new Set(
		rows.map(({ repository }) =>
			isAvailableReference(repository.reference) ? repository.reference.origin.provider : undefined,
		),
	);
	const [source] = providers;

	const noun = repositoryNoun(rows.map(({ repository }) => repository));
	return (
		<ActivityProvider value={providers.size === 1 ? source : undefined}>
			<ItemScope items={rows.map(({ repository }) => repository.reference)}>
				<Table
					bordered
					containerClassName="@container/repositories"
					aria-label={capitalise(noun.many)}
				>
					<TableHeader>
						<TableRow variant="static">
							<TableHead className="sticky left-0 z-20 bg-card pl-3 text-muted-foreground">
								{capitalise(noun.one)}
							</TableHead>
							<TableHead numeric className="w-px text-muted-foreground">
								Contributions
							</TableHead>
							{CATEGORIES.map((category) => (
								<TableHead key={category} numeric className="w-px text-muted-foreground last:pr-3">
									<ActivityCountHeader category={category} />
								</TableHead>
							))}
						</TableRow>
					</TableHeader>
					<TableBody>
						{rows.map((row) => {
							const { repository, counts } = row;
							return (
								<ActivityProvider
									key={row.rowKey}
									value={
										isAvailableReference(repository.reference)
											? repository.reference.origin.provider
											: undefined
									}
								>
									<TableRow variant="static">
										<TableCell className="sticky left-0 z-20 bg-card pl-3 font-medium">
											<span className="block w-36 wrap-anywhere whitespace-normal @xl/repositories:w-auto @xl/repositories:min-w-36">
												<ItemReference to={repository.reference} level="placed" />
												<span className="block text-xs font-normal text-muted-foreground">
													{count(counts.activeWeeks, { one: "active week", many: "active weeks" })}
													{counts.comments !== undefined && (
														<> · {count(counts.comments, { one: "comment", many: "comments" })}</>
													)}
												</span>
											</span>
										</TableCell>
										<TableCell numeric className="font-semibold">
											{counts.contributions === 0 ? (
												<NoneMark />
											) : (
												formatNumber(counts.contributions)
											)}
										</TableCell>
										{CATEGORIES.map((category) => (
											<TableCell key={category} numeric className="last:pr-3">
												<ActivityCountCell category={category} counts={counts} />
											</TableCell>
										))}
									</TableRow>
								</ActivityProvider>
							);
						})}
					</TableBody>
				</Table>
			</ItemScope>
		</ActivityProvider>
	);
}
