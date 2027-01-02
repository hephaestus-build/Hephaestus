import { Link } from "@tanstack/react-router";
import type { RunSummary } from "@/api/types.gen";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";

import { runState } from "@/domain/reviews/run-state";
import { formatDateTime, durationText } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";

interface WorkflowRunsProps {
	workspaceSlug: string;
	rows: readonly RunSummary[];
	total: number;
}

export function WorkflowRuns({ workspaceSlug, rows, total }: WorkflowRunsProps) {
	const runs = rows.filter((row) => row.kind === "review" || row.kind === "test");
	if (runs.length === 0) {
		return <p>{total === 0 ? "No runs yet." : "No runs on this page."}</p>;
	}
	return (
		<Table bordered stacked aria-label="Latest runs">
			<TableHeader>
				<TableRow>
					{["Run", "Requested", "State", "Time", "Cost", "Details"].map((text) => (
						<TableHead scope="col" key={text}>
							{text}
						</TableHead>
					))}
				</TableRow>
			</TableHeader>
			<TableBody>
				{runs.map((item) => {
					const { reviewId } = item;
					if (reviewId === undefined) {
						return null;
					}
					const label = item.kind === "test" ? "Test" : "Review";
					return (
						<TableRow key={item.run}>
							<TableHead scope="row">
								<InlineLink
									render={
										<ReviewLink
											workspaceSlug={workspaceSlug}
											reviewId={reviewId}
											view="workspace"
										/>
									}
								>
									{label}
								</InlineLink>
							</TableHead>
							<TableCell label="Requested">{formatDateTime(item.queuedAt)}</TableCell>
							<TableCell label="State">{runState(item.state)}</TableCell>
							<TableCell label="Time">
								{item.endedAt === undefined
									? "—"
									: durationText((item.endedAt.getTime() - item.queuedAt.getTime()) / 1000)}
							</TableCell>
							<TableCell label="Cost">{formatCostUsd(item.costUsd ?? undefined)}</TableCell>
							<TableCell label="Details">
								{item.workflow !== undefined && (
									<InlineLink
										render={
											<Link
												to="/w/$workspaceSlug/admin/runs/$reviewId/$run"
												params={{ workspaceSlug, reviewId, run: item.run }}
											/>
										}
									>
										Open Run
									</InlineLink>
								)}
							</TableCell>
						</TableRow>
					);
				})}
			</TableBody>
		</Table>
	);
}
