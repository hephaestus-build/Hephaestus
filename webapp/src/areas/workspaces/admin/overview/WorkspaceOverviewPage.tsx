import { Link } from "@tanstack/react-router";
import type { ReactNode } from "react";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { WorkspaceStatus, type WorkspaceStatusProps } from "./WorkspaceStatus";

export type { WorkspaceOverviewState } from "./WorkspaceStatus";

interface WorkspaceOverviewPageProps extends WorkspaceStatusProps {
	reviewActivity?: ReactNode;
	now?: ReactNode;
}

/** Workspace health, current operations and activity in the selected UTC period. */
export function WorkspaceOverviewPage({
	reviewActivity,
	now,
	...status
}: WorkspaceOverviewPageProps) {
	const { workspaceSlug, setupComplete, setupDetails, state, retrying, onRetry } = status;
	const params = { workspaceSlug };
	const onboarding =
		state.status === "ready" &&
		state.overview.hasRuns === false &&
		state.overview.firstReviewAvailable === false &&
		setupComplete !== true &&
		setupDetails != null;
	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["workspace-overview"]}
				status={setupComplete === true ? setupDetails : undefined}
				actions={
					<>
						<Button
							variant="ghost"
							size="sm"
							render={<Link params={params} to="/w/$workspaceSlug/admin/integrations" />}
						>
							Integrations
						</Button>
						<Button
							variant="ghost"
							size="sm"
							render={<Link params={params} to="/w/$workspaceSlug/admin/settings" />}
						>
							Workspace settings
						</Button>
					</>
				}
			/>
			{state.status === "loading" && (
				<div role="region" aria-label="Workspace overview" aria-busy="true" className="space-y-5">
					<Skeleton className="h-20 w-full" aria-hidden />
					<Skeleton className="h-64 w-full" aria-hidden />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load the workspace overview"
					error={state.error}
					pending={retrying ?? false}
					onRetry={onRetry}
				/>
			)}
			{state.status === "ready" && (
				<>
					<WorkspaceStatus {...status} />
					{!onboarding && now}
					{!onboarding && reviewActivity}
				</>
			)}
		</PageLayout>
	);
}
