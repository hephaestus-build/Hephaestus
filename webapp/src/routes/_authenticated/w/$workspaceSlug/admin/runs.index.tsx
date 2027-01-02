import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { useState } from "react";
import { listRunsOptions } from "@/api/@tanstack/react-query.gen";
import { runState } from "@/areas/reviews/workflows/admin/run-history";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { entryLabel } from "@/domain/navigation/navigation-labels";
import { formatDateTime, durationText } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/runs/")({
	head: workspaceAdminHead(entryLabel("runs")),
	component: Runs,
});
function Runs() {
	const { workspaceSlug } = Route.useParams();
	const [page, go] = useState(0);
	const query = useQuery({
		...listRunsOptions({ path: { workspaceSlug }, query: { page, size: 25 } }),
		gcTime: 0,
		refetchInterval: 15_000,
	});
	const { data } = query;
	if (query.isError) {
		return (
			<QueryErrorAlert
				title="We could not load runs"
				error={query.error}
				pending={query.isFetching}
				onRetry={() => {
					void query.refetch();
				}}
			/>
		);
	}
	if (!data) {
		return <p role="status">Loading runs…</p>;
	}
	return (
		<PageLayout>
			<PageHeader title={entryLabel("runs")} />
			{data.content.length === 0 ? (
				<p>{data.totalElements === 0 ? "No runs yet." : "No runs on this page."}</p>
			) : (
				<Table bordered stacked aria-label="Latest runs">
					<TableHeader>
						<TableRow>
							{["Activity", "Requested", "State", "Time", "Cost", "Details"].map((text) => (
								<TableHead scope="col" key={text}>
									{text}
								</TableHead>
							))}
						</TableRow>
					</TableHeader>
					<TableBody>
						{data.content.map((item) => {
							const { reviewId } = item;
							const review = item.kind === "review" || item.kind === "test";
							let label = item.kind === "test" ? "Test" : "Review";
							if (!review) {
								label = item.kind === "personal" ? "Hephaestus activity" : "Calibration";
							}
							return (
								<TableRow key={item.run}>
									<TableHead scope="row">
										{review && reviewId !== undefined ? (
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
										) : (
											label
										)}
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
										{review && reviewId !== undefined && item.workflow !== undefined && (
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
			)}
			{data.totalElements > 0 && (
				<div className="flex gap-2">
					<Button variant="outline" disabled={page === 0} onClick={() => go(page - 1)}>
						Previous
					</Button>
					<Button
						variant="outline"
						disabled={page + 1 >= data.totalPages}
						onClick={() => go(page + 1)}
					>
						Next
					</Button>
				</div>
			)}
		</PageLayout>
	);
}
