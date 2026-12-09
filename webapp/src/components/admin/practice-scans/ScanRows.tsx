import { Link } from "@tanstack/react-router";
import { definitionFor } from "@/components/common/status-def";

import type { ScanSummary } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { DotSeparator } from "@/components/common/DotSeparator";
import { RelativeTime } from "@/components/common/RelativeTime";
import { StatusBadge } from "@/components/common/StatusBadge";
import type { TableSkeletonColumn } from "@/components/common/TableRowsSkeleton";
import {
	showsTimes,
	UTC_DAY_TITLE,
	withheldContentWords,
} from "@/components/practice-vocabulary/review-content-state";
import { REVIEW_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import { TableBody, TableCell, TableHead, TableRow } from "@/components/ui/table";
import { formatUtcShortDay } from "@/lib/dates";

import {
	countedNothing,
	ofTotal,
	repositoryName,
	scanStartedBy,
	shortVersion,
} from "./scan-display";
import { NotCounted } from "./ScanCounts";
import type { ScanListFilters } from "./scans-search";

export const SCAN_COLUMNS = [
	"Repository",
	"Version",
	"Started by",
	"Status",
	"Practices",
	"Reviewed or reused",
	"Problems",
	"Started",
] as const;

export const SCAN_SKELETON_COLUMNS: readonly TableSkeletonColumn[] = [
	{ width: "w-40" },
	{ width: "w-24" },
	{ width: "w-28" },
	{ width: "w-20" },
	{ width: "w-8", numeric: true },
	{ width: "w-12", numeric: true },
	{ width: "w-8", numeric: true },
	{ width: "w-20" },
];

const NUMERIC_COLUMNS = new Set<string>(["Practices", "Reviewed or reused", "Problems"]);

export function ScanColumnHeads() {
	return SCAN_COLUMNS.map((column) => (
		<TableHead
			key={column}
			scope="col"
			className={NUMERIC_COLUMNS.has(column) ? "text-right" : undefined}
		>
			{column}
		</TableHead>
	));
}

export interface ScanRowsProps {
	workspaceSlug: string;
	scans: readonly ScanSummary[];
	/** The list's filters: a row offers to narrow them to its repository unless they already are. */
	filters?: ScanListFilters;
}

// Reviewed or reused counts practice-file pairs; listing must finish before a total can be shown.
export function ScanRows({ workspaceSlug, scans, filters }: ScanRowsProps) {
	return (
		<TableBody>
			{scans.map((scan) => {
				const { counts, ref, itemVersion } = scan;
				const nothing = counts === undefined || countedNothing(scan);
				const withheld = withheldContentWords(scan.contentState);
				return (
					<TableRow key={scan.id}>
						<TableCell className="max-w-xs">
							<Link
								to="/w/$workspaceSlug/admin/practices/scans/$scanId"
								params={{ workspaceSlug, scanId: scan.id }}
								className="block truncate font-medium hover:underline"
							>
								{repositoryName(scan.repository)}
							</Link>
							{withheld !== undefined && (
								<span className="block text-xs text-muted-foreground">{withheld}</span>
							)}
							{scan.repository.id !== filters?.repositoryItemId && (
								<Link
									to="/w/$workspaceSlug/admin/practices/scans"
									params={{ workspaceSlug }}
									search={{ status: filters?.status, repositoryItemId: scan.repository.id }}
									resetScroll={false}
									aria-label={`Only this repository: ${repositoryName(scan.repository)}`}
									className="text-xs text-muted-foreground hover:underline"
								>
									Only this repository
								</Link>
							)}
						</TableCell>
						<TableCell className="text-sm whitespace-nowrap">
							{withheld === undefined &&
								typeof ref === "string" &&
								typeof itemVersion === "string" && (
									<>
										{ref}
										<span className="font-mono text-xs text-muted-foreground">
											{/* Monospace spaces are wider, so the gap around the dot is too. */}
											<DotSeparator inline className="mx-[0.8em]" />
											{shortVersion(itemVersion)}
										</span>
									</>
								)}
						</TableCell>
						<TableCell className="text-sm">{scanStartedBy(scan)}</TableCell>
						<TableCell>
							<StatusBadge def={definitionFor(REVIEW_STATUS_DEFS, scan.status)} />
						</TableCell>
						<TableCell numeric className="text-right">
							{nothing ? <NotCounted /> : scan.practiceCount}
						</TableCell>
						<TableCell numeric className="text-right">
							{nothing ? <NotCounted /> : ofTotal(counts.reviewed, counts.practiceItemPairs)}
						</TableCell>
						<TableCell numeric className="text-right">
							{nothing ? <NotCounted /> : counts.problems}
						</TableCell>
						<TableCell className="text-sm text-muted-foreground">
							{showsTimes(scan.contentState) ? (
								<RelativeTime value={scan.startedAt ?? scan.createdAt} />
							) : (
								<time
									dateTime={(scan.startedAt ?? scan.createdAt).toISOString().slice(0, 10)}
									title={UTC_DAY_TITLE}
								>
									{formatUtcShortDay(scan.startedAt ?? scan.createdAt)}
								</time>
							)}
						</TableCell>
					</TableRow>
				);
			})}
		</TableBody>
	);
}
