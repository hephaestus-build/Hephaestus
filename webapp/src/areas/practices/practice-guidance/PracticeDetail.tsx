import { Link } from "@tanstack/react-router";
import type { PracticeGuidanceDto, ReviewedPractice } from "@/api/types.gen";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { sectionTitleVariants } from "@/components/patterns/page/section-title";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { GroupPill } from "@/components/practice-vocabulary/GroupPill";
import { practiceLevel } from "@/components/practice-vocabulary/practice-profile-address";
import { practiceSetupLevel } from "@/components/practice-vocabulary/practice-setup-address";
import { PracticeDefinitionSkeleton } from "@/components/practice-vocabulary/PracticeDefinitionSkeleton";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { OPENS_PRACTICE_PROFILE } from "@/lib/agent-confirm";
import type { PanelState } from "@/lib/panel-state";
import { PracticeGuidance } from "./PracticeGuidance";

export interface PracticeDetailProps {
	workspaceSlug: string;
	practiceSlug: string;
	canManage: boolean;
	state: PanelState<{ practice?: ReviewedPractice; guidance?: PracticeGuidanceDto }>;
}

export function PracticeDetail({
	workspaceSlug,
	practiceSlug,
	canManage,
	state,
}: PracticeDetailProps) {
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading this practice…">
				<PracticeDefinitionSkeleton />
			</LoadingRegion>
		);
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title="We could not load this practice"
				error={state.error}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	const { practice, guidance } = state;
	const available = practice?.slug === practiceSlug && guidance?.practiceSlug === practiceSlug;
	return (
		<div data-agent-hidden className="flex min-w-0 flex-col gap-5 wrap-anywhere">
			{available ? (
				<header className="space-y-2">
					{practice.group && (
						<div className="flex items-center gap-1.5 text-sm text-muted-foreground">
							<GroupPill {...practice.group} />
							{practice.group.name}
						</div>
					)}
					<h2 className={sectionTitleVariants({ size: "lg" })}>{practice.name}</h2>
				</header>
			) : (
				<p className="text-sm text-muted-foreground">
					This practice is unavailable. Check the link or ask a workspace admin about this practice.
				</p>
			)}
			{(available || canManage) && (
				<div className="flex flex-wrap gap-x-4 gap-y-2 text-sm">
					{available && (
						<InlineLink
							tone="action"
							render={
								<Link
									to="/w/$workspaceSlug/practices"
									params={{ workspaceSlug }}
									search={{ view: "yours", ...detailSearch(practiceLevel(practiceSlug)) }}
									data-agent-confirm={OPENS_PRACTICE_PROFILE}
								/>
							}
						>
							View in your practice profile
						</InlineLink>
					)}
					{canManage && (
						<InlineLink
							tone="action"
							render={
								<Link
									to="/w/$workspaceSlug/admin/practices"
									params={{ workspaceSlug }}
									search={detailSearch(practiceSetupLevel(practiceSlug))}
								/>
							}
						>
							Practice setup
						</InlineLink>
					)}
				</div>
			)}
			{available && (
				<PracticeGuidance words={practice} guidance={{ status: "ready", ...guidance }} />
			)}
		</div>
	);
}
