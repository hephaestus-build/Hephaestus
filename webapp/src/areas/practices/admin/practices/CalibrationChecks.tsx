import { ClipboardCheckIcon } from "lucide-react";
import type { ReactElement } from "react";
import type { PracticeActivityRow, ReviewPracticeCounts } from "@/api/types.gen";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Table,
	TableHead,
	TableHeader,
	TableBody,
	TableRow,
	TableCell,
} from "@/components/ui/table";
import { itemKindLabel } from "@/lib/item-kinds";
import { formatCostUsd } from "@/lib/money";
import { formatNumber } from "@/lib/numbers";

interface CheckRow {
	id: string;
	name: string;
	kind: string;
	counts?: ReviewPracticeCounts;
	activity?: PracticeActivityRow;
	test: ReactElement;
	versions: ReactElement;
}

function Checks({ row }: { row: CheckRow }) {
	const { counts, activity } = row;
	const results = counts?.results;
	const decided =
		results?.met != null && results.notMet != null ? results.met + results.notMet : undefined;
	const runs = activity?.runs ?? [];
	const failed = runs.reduce((sum, r) => sum + r.failed, 0);
	const withheld = runs.reduce((sum, r) => sum + r.withheld, 0);
	const answered = activity?.answered ?? 0;
	const unknown = results?.couldNotDetermine;
	const incorrect = counts?.resultsMarkedIncorrect;
	const concerns = [
		failed > 0 && (
			<span key="failed" className="font-medium text-destructive">
				{failed} failed
			</span>
		),
		withheld > 0 && <span key="withheld">{withheld} withheld</span>,
		unknown != null && unknown > 0 && <span key="unknown">{unknown} could not determine</span>,
		incorrect != null && incorrect > 0 && <span key="incorrect">{incorrect} marked incorrect</span>,
	].filter(Boolean);
	return (
		<TableRow
			variant="static"
			className="@max-4xl:grid @max-4xl:grid-cols-[1fr_auto] @max-4xl:items-center"
		>
			<TableHead scope="row" variant="body">
				<InlineLink render={row.versions}>{row.name}</InlineLink>
				<p className="text-xs font-normal text-muted-foreground">{itemKindLabel(row.kind)}</p>
				{decided !== undefined && (
					<p className="text-xs font-normal text-muted-foreground">{decided} decided</p>
				)}
			</TableHead>
			<TableCell className="whitespace-normal tabular-nums @max-4xl:col-span-2">
				<p className="text-xs text-muted-foreground @4xl:hidden">Needs attention</p>
				<div className="flex flex-col gap-0.5">
					{concerns.length > 0 ? (
						concerns
					) : (
						<span className="text-muted-foreground">
							{unknown == null || incorrect == null ? "—" : "None"}
						</span>
					)}
				</div>
			</TableCell>
			<TableCell className="whitespace-normal tabular-nums @max-4xl:col-span-2">
				{answered === 0 ? (
					<span className="text-muted-foreground">No answers</span>
				) : (
					<>
						<p>
							{activity?.disagree} of {answered} disagree
						</p>
						<p>
							{activity?.doesNotFit} of {answered} chose “Does not fit my work”
						</p>
					</>
				)}
			</TableCell>
			<TableCell className="space-y-2 text-xs whitespace-normal text-muted-foreground tabular-nums @max-4xl:col-span-2">
				{runs.length === 0 && "—"}
				{runs.map((run) => (
					<div key={run.practices}>
						<span>
							{formatNumber(run.total)} {run.total === 1 ? "review" : "reviews"}
						</span>
						{run.medianSeconds != null && <span>, {run.medianSeconds} s median</span>}
						{run.costUsd != null && (
							<span>
								, <span>{formatCostUsd(Number(run.costUsd))}</span> total
							</span>
						)}
						{run.practices > 1 && (
							<span className="block">Shared by {run.practices} practices</span>
						)}
					</div>
				))}
			</TableCell>
			<TableCell className="@max-4xl:col-start-2 @max-4xl:row-start-1">
				<Button size="sm" variant="outline" render={row.test}>
					Test workflow
				</Button>
			</TableCell>
		</TableRow>
	);
}

export function CalibrationChecks({ rows }: { rows: CheckRow[] }) {
	if (rows.length === 0) {
		return <EmptyState icon={<ClipboardCheckIcon />} title="No practices to test" />;
	}
	return (
		<div className="@container">
			<Table bordered aria-label="Practice checks">
				<TableHeader className="@max-4xl:sr-only">
					<TableRow>
						<TableHead scope="col">Practice</TableHead>
						<TableHead scope="col">Needs attention</TableHead>
						<TableHead scope="col">Feedback answers</TableHead>
						<TableHead scope="col">Review usage</TableHead>
						<TableHead scope="col">
							<span className="sr-only">Test</span>
						</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					{rows.map((row) => (
						<Checks key={row.id} row={row} />
					))}
				</TableBody>
			</Table>
		</div>
	);
}
