import { ClipboardCheckIcon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";

interface PracticePageProps {
	back: ReactNode;
	state: PanelState<{
		name: string;
		adminFacts?: ReactNode;
		actions?: ReactElement;
		tabs: ReactNode;
		nextStep?: ReactNode;
		content: ReactNode;
	}>;
}

export function PracticePage({ back, state }: PracticePageProps) {
	const isMissing =
		state.status === "error" && [403, 404].includes(problemStatusOf(state.error) ?? 0);
	return (
		<PageLayout width="focused">
			<div className="flex flex-col gap-3">
				{back}
				<PageHeader
					actions={state.status === "ready" ? state.actions : undefined}
					title={state.status === "ready" ? state.name : "Practice"}
					tabs={state.status === "ready" ? state.tabs : undefined}
				/>
			</div>
			{state.status === "loading" && (
				<div role="status" aria-busy="true" aria-label="Loading practice" className="space-y-4">
					<Skeleton className="h-8 w-64 max-w-full" />
					<Skeleton className="h-5 w-full" />
					<Skeleton className="h-5 w-3/4" />
				</div>
			)}
			{state.status === "error" &&
				(isMissing ? (
					<EmptyState
						icon={<ClipboardCheckIcon />}
						title="Couldn’t find this practice"
						description="Check the link or return to Practices."
					/>
				) : (
					<QueryErrorAlert
						title="Couldn’t load this practice"
						error={state.error}
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				))}
			{state.status === "ready" && (
				<>
					{state.adminFacts}
					{state.nextStep}
					{state.content}
				</>
			)}
		</PageLayout>
	);
}
