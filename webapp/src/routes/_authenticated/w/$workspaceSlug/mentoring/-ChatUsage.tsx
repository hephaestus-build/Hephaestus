import { useQueries } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import { getLlmUsageReportOptions } from "@/api/@tanstack/react-query.gen";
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
			title="Chat use"
			description="Model usage for workspace conversation attempts by month. One attempt can call a model several times."
		>
			<Table aria-label="Workspace conversation usage">
				<TableHeader>
					<TableRow>
						<TableHead scope="col">Month</TableHead>
						<TableHead scope="col" className="text-right">
							Attempts
						</TableHead>
						<TableHead scope="col" className="text-right">
							Model calls
						</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					{reports.map((report, index) => {
						const month = months[index] ?? current;
						const conversation = report.data?.byJobType.find(
							({ jobType }) => jobType === "CONVERSATION_TURN",
						);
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
								{report.isError ? (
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
								) : report.isPending ? (
									<TableCell colSpan={2}>
										<Skeleton className="h-5 w-28 max-w-full" />
									</TableCell>
								) : conversation === undefined ? (
									<TableCell colSpan={2} className="text-right text-muted-foreground">
										No usage recorded
									</TableCell>
								) : (
									<>
										<TableCell className="text-right tabular-nums">
											{formatNumber(conversation.events)}
										</TableCell>
										<TableCell className="text-right tabular-nums">
											{formatNumber(conversation.totalCalls)}
										</TableCell>
									</>
								)}
							</TableRow>
						);
					})}
				</TableBody>
			</Table>
		</Section>
	);
}
