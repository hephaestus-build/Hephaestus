import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { listWorkflowsOptions } from "@/api/@tanstack/react-query.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { entryLabel } from "@/domain/navigation/navigation-labels";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/workflows/")({
	head: workspaceAdminHead(entryLabel("workflows")),
	component: Workflows,
});
function Workflows() {
	const { workspaceSlug } = Route.useParams();
	const query = useQuery({
		...listWorkflowsOptions({ path: { workspaceSlug } }),
		gcTime: 0,
		staleTime: 0,
	});
	if (query.isError) {
		return (
			<QueryErrorAlert
				title="We could not load workflows"
				error={query.error}
				pending={query.isFetching}
				onRetry={() => {
					void query.refetch();
				}}
			/>
		);
	}
	if (!query.data) {
		return <p role="status">Loading workflows…</p>;
	}
	return (
		<PageLayout>
			<PageHeader title={entryLabel("workflows")} />
			{query.data.length === 0 && <p>No workflows.</p>}
			<ul className="divide-y border-y">
				{query.data.map((item) => (
					<li key={item.key} className="flex flex-wrap gap-3 py-4 text-sm">
						<InlineLink
							className="me-auto"
							render={
								<Link
									to="/w/$workspaceSlug/admin/workflows/$workflow"
									params={{ workspaceSlug, workflow: item.key }}
								/>
							}
						>
							{item.name}
						</InlineLink>
						{item.active !== undefined && <span>In use</span>}
						{item.draft !== undefined && <span>Draft</span>}
					</li>
				))}
			</ul>
		</PageLayout>
	);
}
