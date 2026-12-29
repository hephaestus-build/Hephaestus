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
import { formatNumber } from "@/lib/numbers";
import { capitalise } from "@/lib/text";
import { repositoryNoun } from "./activity-options";

import { NoneMark } from "./ActionChip";
import type { PersonCounts } from "./activity-people-rows";
import { ActivityCountCell, ActivityCountHeader, type CountedCategory } from "./ActivityCountCell";

/** Displayed counts with their actual stable row identity, from either supported read. */
export interface ActivityRepositoryRow {
	rowKey: string;
	repository: Pick<ActivityRepository, "key" | "reference">;
	counts: PersonCounts;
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
	const noun = repositoryNoun(rows.map(({ repository }) => repository));
	return (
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
							<TableRow key={row.rowKey} variant="static">
								<TableCell className="sticky left-0 z-20 bg-card pl-3 font-medium">
									<span className="block w-36 wrap-anywhere whitespace-normal @xl/repositories:w-auto @xl/repositories:min-w-36">
										<ItemReference to={repository.reference} level="placed" />
									</span>
								</TableCell>
								<TableCell numeric className="font-semibold">
									{counts.contributions === 0 ? <NoneMark /> : formatNumber(counts.contributions)}
								</TableCell>
								{CATEGORIES.map((category) => (
									<TableCell key={category} numeric className="last:pr-3">
										<ActivityCountCell category={category} counts={counts} />
									</TableCell>
								))}
							</TableRow>
						);
					})}
				</TableBody>
			</Table>
		</ItemScope>
	);
}
