import { ChevronRight, CircleAlert } from "lucide-react";

import type { PracticeRepositorySync, PracticeSyncResult } from "@/api/types.gen";
import { PracticeFileProblemList } from "@/areas/practices/admin/practices/PracticeFileProblemList";
import {
	PRACTICE_SYNC_STATUS_DEFS,
	PRACTICE_SYNC_UNTRIED_DEF,
	type PracticeSyncStatusDef,
	practiceSyncStatusDef,
	UNKNOWN_PRACTICE_SYNC_STATUS_DEF,
} from "@/areas/practices/vocabulary/practice-sync-status-defs";
import { StatusBadge } from "@/components/common/StatusBadge";
import { DetailStackLink } from "@/components/layout/detail-drawer/DetailStackLink";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { formatNumber } from "@/lib/numbers";
import { andList, capitalise } from "@/lib/text";

export interface WorkspacePracticeSyncReportProps {
	report: PracticeRepositorySync;
	/** The slugs of the workspace's practices: a slug in the report links to its practice. */
	practiceSlugs: ReadonlySet<string>;
}

interface StatusGroup {
	def: PracticeSyncStatusDef;
	entries: PracticeSyncResult[];
}

/** The entries by status, in the registry's order; every status this build does not know comes last. */
function statusGroups(entries: readonly PracticeSyncResult[]): StatusGroup[] {
	return [...Object.values(PRACTICE_SYNC_STATUS_DEFS), UNKNOWN_PRACTICE_SYNC_STATUS_DEF]
		.map((def) => ({
			def,
			entries: entries.filter((entry) => practiceSyncStatusDef(entry.status) === def),
		}))
		.filter((group) => group.entries.length > 0);
}

const tally = (count: number, def: PracticeSyncStatusDef) => `${formatNumber(count)} ${def.tally}`;

/**
 * What the last sync of the practice repository did. A problem with the directory means that the
 * sync changed nothing, so it stands out on its own. Otherwise one line counts each status, and the
 * report opens to list each folder under its status, which the registry explains once.
 */
export function WorkspacePracticeSyncReport({
	report,
	practiceSlugs,
}: WorkspacePracticeSyncReportProps) {
	if (report.problems.length > 0) {
		return (
			<Alert variant="warning" role="note">
				<CircleAlert />
				<AlertTitle>The last sync changed nothing</AlertTitle>
				<AlertDescription>
					<PracticeFileProblemList problems={report.problems} label="Problems in the directory" />
				</AlertDescription>
			</Alert>
		);
	}
	if (report.practices.length === 0) {
		return (
			<p className="text-sm text-muted-foreground">
				The directory held no practice folders at that commit.
			</p>
		);
	}

	const groups = statusGroups(report.practices);
	const untried = report.practices.filter((entry) => entry.untried).length;
	const summary = andList.format(groups.map((group) => tally(group.entries.length, group.def)));

	return (
		<div className="space-y-1">
			<p className="text-sm">
				{capitalise(summary)}.
				{untried > 0 && ` ${capitalise(tally(untried, PRACTICE_SYNC_UNTRIED_DEF))}.`}
			</p>
			<Collapsible>
				<CollapsibleTrigger render={<Button variant="ghost" size="sm" className="group -ml-2.5" />}>
					<ChevronRight
						aria-hidden
						className="size-4 transition-transform group-aria-expanded:rotate-90 motion-reduce:transition-none"
					/>
					Report by folder
				</CollapsibleTrigger>
				<CollapsibleContent className="space-y-4 pt-2">
					{groups.map((group) => (
						<StatusGroupSection key={group.def.label} group={group} practiceSlugs={practiceSlugs} />
					))}
				</CollapsibleContent>
			</Collapsible>
		</div>
	);
}

function StatusGroupSection({
	group: { def, entries },
	practiceSlugs,
}: {
	group: StatusGroup;
	practiceSlugs: ReadonlySet<string>;
}) {
	return (
		<div className="space-y-1 text-sm">
			<h3 className="flex items-center gap-2 font-medium">
				<StatusBadge def={def} />{" "}
				<span className="text-muted-foreground tabular-nums">{formatNumber(entries.length)}</span>
			</h3>
			<p className="text-muted-foreground">{def.description}</p>
			<ul className="space-y-1">
				{entries.map((entry) => (
					<li key={entry.slug} className="min-w-0 space-y-1">
						<span className="flex flex-wrap items-center gap-2">
							{practiceSlugs.has(entry.slug) ? (
								<DetailStackLink
									entry={{ kind: "practice", id: entry.slug }}
									className="break-all underline underline-offset-4 hover:text-foreground"
								>
									<code>{entry.slug}</code>
								</DetailStackLink>
							) : (
								<code className="break-all">{entry.slug}</code>
							)}
							{entry.untried && <StatusBadge def={PRACTICE_SYNC_UNTRIED_DEF} />}
						</span>
						{entry.problems.length > 0 && (
							<PracticeFileProblemList
								problems={entry.problems}
								label={`Problems in ${entry.slug}`}
							/>
						)}
					</li>
				))}
			</ul>
		</div>
	);
}
