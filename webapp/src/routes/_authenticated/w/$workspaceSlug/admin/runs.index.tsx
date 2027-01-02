import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { useState } from "react";
import { listRunsOptions } from "@/api/@tanstack/react-query.gen";
import { WorkflowRuns } from "@/areas/reviews/runs/admin/WorkflowRuns";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { entryLabel } from "@/domain/navigation/navigation-labels";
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
			<WorkflowRuns workspaceSlug={workspaceSlug} rows={data.content} total={data.totalElements} />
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
