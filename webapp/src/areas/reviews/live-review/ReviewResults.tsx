import { cn } from "cn";
import { MapPinIcon } from "lucide-react";
import {
	definitionFor,
	statusToneClass,
	type StatusDef,
} from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { Button } from "@/components/ui/button";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import {
	isOpen,
	practiceRows,
	type Check,
	type LiveReviewData,
	type Selection,
} from "./live-review";
import { NOT_REVIEWED_DEF, STEP_STATE_DEFS } from "./live-review-defs";

export function checkDef(check: Check): StatusDef {
	if (check.outcome !== undefined) {
		return definitionFor(OUTCOME_DEFS, check.outcome);
	}
	return isOpen(check.state) ? definitionFor(STEP_STATE_DEFS, check.state) : NOT_REVIEWED_DEF;
}

export interface ReviewResultsProps {
	review: Pick<LiveReviewData, "runs" | "checks">;
	selected?: Selection;
	onSelect: (selection?: Selection) => void;
}

/** One row per practice and one column per workflow, with each problem and its place in the work. */
export function ReviewResults({ review, selected, onSelect }: ReviewResultsProps) {
	const rows = practiceRows(review);
	return (
		<Table stacked aria-label="Review results">
			<TableHeader>
				<TableRow variant="static">
					<TableHead>Practice</TableHead>
					{review.runs.map((run) => (
						<TableHead key={run.id}>{run.name}</TableHead>
					))}
				</TableRow>
			</TableHeader>
			<TableBody>
				{rows.map((row) => {
					const checks = row.checks.filter((check) => check !== undefined);
					const current = checks.some(
						(check) => selected?.kind === "check" && selected.id === check.id,
					);
					return (
						<TableRow key={row.practice} variant={current ? "highlighted" : "static"}>
							<TableHead scope="row" variant="body">
								<span className="font-medium">{row.name}</span>
								{checks.flatMap((check) =>
									check.problems.map((problem) => (
										<span
											key={problem.id}
											className="flex min-w-0 flex-wrap items-baseline gap-x-2 gap-y-0.5 pt-1 font-normal"
										>
											<span className="min-w-0">{problem.summary}</span>
											{problem.place !== undefined &&
												(problem.part === undefined ? (
													<bdi className="text-xs text-muted-foreground">{problem.place}</bdi>
												) : (
													<Button
														variant="quiet"
														size="inline"
														className="text-xs"
														onClick={() => onSelect({ kind: "part", id: problem.part ?? "" })}
													>
														<MapPinIcon aria-hidden className="size-3" />
														<bdi>{problem.place}</bdi>
													</Button>
												))}
										</span>
									)),
								)}
								{checks.map(
									(check) =>
										check.reason !== undefined && (
											<span
												key={check.id}
												className="block pt-1 text-xs font-normal text-muted-foreground"
											>
												{check.reason}
											</span>
										),
								)}
							</TableHead>
							{row.checks.map((check, index) => {
								const run = review.runs[index];
								if (!check) {
									return <TableCell key={run?.id ?? index} />;
								}
								const def = checkDef(check);
								const Icon = def.icon;
								return (
									<TableCell key={check.id} label={run?.name} className="whitespace-normal">
										<Button
											variant="ghost"
											size="sm"
											className="-ms-2"
											aria-label={`${row.name} · ${run?.name ?? "Workflow"} · ${def.label}`}
											onClick={() =>
												onSelect(
													selected?.kind === "check" && selected.id === check.id
														? undefined
														: { kind: "check", id: check.id },
												)
											}
										>
											<Icon
												aria-hidden
												className={cn(
													statusToneClass(def.badgeVariant),
													check.state === "running" && "motion-safe:animate-spin",
												)}
											/>
											{def.label}
										</Button>
									</TableCell>
								);
							})}
						</TableRow>
					);
				})}
			</TableBody>
		</Table>
	);
}
