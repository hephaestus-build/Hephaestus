import { ListChecksIcon } from "lucide-react";
import { definitionFor } from "@/components/patterns/status/status-def";

import type { ScanPracticeReport } from "@/api/types.gen";
import {
	REMOVAL_GUARD_DEFS,
	SCAN_COMPARISON_DEFS,
} from "@/areas/reviews/vocabulary/scan-baseline-defs";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { REVIEW_PRACTICE_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";

import { ofTotal, type ReportProgress, withheldSentence } from "./report-display";

export interface ReportPracticeTableProps {
	practices: readonly ScanPracticeReport[];
	progress: ReportProgress;
}

const NO_PRACTICES: Record<ReportProgress, { title: string; description?: string }> = {
	active: { title: "No practice reached yet" },
	complete: { title: "This review reached no practice" },
	stopped: {
		title: "This review reached no practice",
		description: "It stopped before it reviewed any file against a practice.",
	},
};

// Incomplete listings count only files reached, so their totals cannot describe the repository.
export function ReportPracticeTable({ practices, progress }: ReportPracticeTableProps) {
	if (practices.length === 0) {
		return <EmptyState icon={<ListChecksIcon />} headingLevel={2} {...NO_PRACTICES[progress]} />;
	}
	return (
		<Table bordered aria-label="Practices in this review">
			<TableHeader>
				<TableRow>
					<TableHead scope="col">Practice</TableHead>
					<TableHead scope="col">Status</TableHead>
					<TableHead scope="col">Comparison</TableHead>
					<TableHead scope="col" className="text-right">
						Reviewed or reused
					</TableHead>
					<TableHead scope="col" className="text-right">
						Not met
					</TableHead>
					<TableHead scope="col" className="text-right">
						Problems
					</TableHead>
					<TableHead scope="col" className="text-right">
						Withheld
					</TableHead>
					<TableHead scope="col" className="text-right">
						Not reviewed
					</TableHead>
				</TableRow>
			</TableHeader>
			<TableBody>
				{practices.map((practice) => (
					<TableRow key={practice.practiceId}>
						<TableCell className="max-w-xs">
							<span className="block truncate font-medium">{practice.practiceName}</span>
							<span className="block text-xs text-muted-foreground">
								Version {practice.number}
								{!practice.listingComplete && ` · ${REMOVAL_GUARD_DEFS.INCOMPLETE_LISTING.label}`}
							</span>
						</TableCell>
						<TableCell>
							<StatusBadge def={definitionFor(REVIEW_PRACTICE_STATUS_DEFS, practice.status)} />
							{practice.status === "WITHHELD" && (
								<span className="mt-1 block text-xs text-muted-foreground">
									{withheldSentence(practice.reason)}
								</span>
							)}
						</TableCell>
						<TableCell>
							<StatusBadge
								def={definitionFor(SCAN_COMPARISON_DEFS, practice.comparison)}
								title={definitionFor(SCAN_COMPARISON_DEFS, practice.comparison).description}
							/>
						</TableCell>
						<TableCell numeric>
							{ofTotal(practice.counts.reviewed, practice.counts.practiceItemPairs)}
						</TableCell>
						<TableCell numeric>{practice.counts.notMet}</TableCell>
						<TableCell numeric>{practice.counts.problems}</TableCell>
						<TableCell numeric>{practice.counts.withheld}</TableCell>
						<TableCell numeric>{practice.counts.notReviewed}</TableCell>
					</TableRow>
				))}
			</TableBody>
		</Table>
	);
}
