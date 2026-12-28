import { useQueries, type UseQueryResult } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import { getLlmUsageReportOptions } from "@/api/@tanstack/react-query.gen";
import type { WorkspaceLlmUsageReport } from "@/api/types.gen";
import {
	addMonths,
	currentMonthUtc,
	formatMonthLabel,
} from "@/areas/ai-models/admin/usage/usage-utils";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { formatCostUsd } from "@/lib/money";
import { formatNumber } from "@/lib/numbers";

export function ChatUsage({ workspaceSlug }: { workspaceSlug: string }) {
	const current = currentMonthUtc();
	const months = [current, addMonths(current, -1)];
	const reports = useQueries({
		queries: months.map((month) =>
			getLlmUsageReportOptions({ path: { workspaceSlug }, query: { month } }),
		),
	});
	return (
		<Section
			title="Chat model use"
			description="Recorded model calls and spend for workspace conversations, by UTC month."
		>
			<Table aria-label="Workspace conversation model use">
				<TableHeader>
					<TableRow>
						<TableHead scope="col">Month</TableHead>
						<TableHead scope="col" className="text-right">
							Model calls
						</TableHead>
						<TableHead scope="col" className="text-right">
							Cost
						</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					{reports.map((report, index) => {
						const month = months[index] ?? current;
						return (
							<TableRow key={month}>
								<TableHead scope="row">
									<InlineLink
										render={
											<Link
												to="/w/$workspaceSlug/admin/usage"
												params={{ workspaceSlug }}
												search={{ month }}
											/>
										}
									>
										{formatMonthLabel(month)}
									</InlineLink>
								</TableHead>
								<ChatUse report={report} />
							</TableRow>
						);
					})}
				</TableBody>
			</Table>
		</Section>
	);
}

function ChatUse({ report }: { report: UseQueryResult<WorkspaceLlmUsageReport, unknown> }) {
	if (report.isError) {
		return (
			<TableCell colSpan={2}>
				<QueryErrorAlert
					title="We could not load chat use"
					error={report.error}
					pending={report.isFetching}
					onRetry={() => {
						void report.refetch();
					}}
				/>
			</TableCell>
		);
	}
	if (report.isPending) {
		return (
			<TableCell colSpan={2}>
				<Skeleton className="ms-auto h-5 w-28 max-w-full" />
			</TableCell>
		);
	}
	const conversation = report.data.byJobType.find(({ jobType }) => jobType === "CONVERSATION_TURN");
	return (
		<>
			<TableCell className="text-right tabular-nums">
				{conversation === undefined ? "—" : formatNumber(conversation.totalCalls)}
			</TableCell>
			<TableCell className="text-right tabular-nums">
				{conversation === undefined ? (
					<span className="text-muted-foreground">No usage recorded</span>
				) : (
					<>
						{formatCostUsd(
							conversation.instanceTotalCostUsd + conversation.ownProviderTotalCostUsd,
						)}
						{conversation.unpricedEventCount > 0 && (
							<span className="block text-xs text-muted-foreground">
								Some model calls have no price
							</span>
						)}
					</>
				)}
			</TableCell>
		</>
	);
}
