import type { ReactNode } from "react";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { WorkspaceStatus, type WorkspaceStatusProps } from "./WorkspaceStatus";

export type WorkspaceOverviewState =
	| { status: "loading" }
	| { status: "error"; error: unknown }
	| WorkspaceStatusProps["state"];

interface WorkspaceOverviewPageProps extends Omit<WorkspaceStatusProps, "state"> {
	state: WorkspaceOverviewState;
	reviewActivity?: ReactNode;
	now?: ReactNode;
}

/** Workspace health, current operations and activity in the selected period. */
export function WorkspaceOverviewPage({
	reviewActivity,
	now,
	...status
}: WorkspaceOverviewPageProps) {
	const { setupComplete, setupDetails, state, retrying, onRetry } = status;

	const onboarding =
		state.status === "ready" &&
		state.overview.hasRuns === false &&
		state.overview.firstReviewAvailable === false &&
		setupComplete !== true &&
		setupDetails != null;
	return (
		<PageLayout>
			<PageHeader title={PAGE_LABELS["workspace-overview"]} />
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
					<WorkspaceStatus {...status} state={state} />
					{!onboarding && now}
					{!onboarding && reviewActivity}
				</>
			)}
		</PageLayout>
	);
}
