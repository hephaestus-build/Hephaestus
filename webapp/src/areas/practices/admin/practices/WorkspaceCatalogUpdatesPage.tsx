import { Link } from "@tanstack/react-router";
import { Inbox } from "lucide-react";
import { useState } from "react";

import type { PracticeReleaseProposal } from "@/api/types.gen";
import {
	PracticeReleaseReview,
	type PracticeReleaseReviewProps,
} from "@/areas/practices/admin/practices/PracticeReleaseReview";
import {
	PracticeListSkeleton,
	PracticeReleaseSkeleton,
} from "@/areas/practices/admin/practices/PracticeSkeletons";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { RadioGroup, RadioGroupCard } from "@/components/ui/radio-group";
import { Select, SelectTrigger, SelectValue, SelectContent } from "@/components/ui/select";
import type { PanelState } from "@/lib/panel-state";

export interface WorkspaceCatalogUpdatesPageProps extends Pick<
	PracticeReleaseReviewProps,
	"pending" | "onDecide"
> {
	workspaceSlug: string;
	state: PanelState<{ proposals: PracticeReleaseProposal[] }>;
}

/** Review one pending update at a time. Each decision applies to this workspace. */
export function WorkspaceCatalogUpdatesPage({
	workspaceSlug,
	state,
	pending,
	onDecide,
}: WorkspaceCatalogUpdatesPageProps) {
	return (
		<PageLayout>
			<PageHeader
				title="Catalog updates"
				description="Choose which catalog changes to apply to this workspace."
				back={
					<PageBackLink
						render={<Link to="/w/$workspaceSlug/admin/practices" params={{ workspaceSlug }} />}
					>
						Back to practice setup
					</PageBackLink>
				}
			/>
			{state.status === "loading" && (
				<div className="grid gap-6 lg:grid-cols-[15rem_minmax(0,1fr)]">
					<PracticeListSkeleton rows={2} />
					<PracticeReleaseSkeleton rows={3} />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load catalog updates"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<CatalogUpdateList proposals={state.proposals} pending={pending} onDecide={onDecide} />
			)}
		</PageLayout>
	);
}

function CatalogUpdateList({
	proposals,
	pending,
	onDecide,
}: { proposals: PracticeReleaseProposal[] } & Pick<
	WorkspaceCatalogUpdatesPageProps,
	"pending" | "onDecide"
>) {
	const [selectedSlug, setSelectedSlug] = useState<string | null>(null);
	const selected =
		proposals.find((proposal) => proposal.practiceSlug === selectedSlug) ?? proposals[0];
	if (selected === undefined) {
		return (
			<EmptyState
				icon={<Inbox />}
				title="No updates to review"
				description="Catalog changes to your practices appear here. Accepted and declined versions do not return unless the catalog changes again. Reset to catalog stays available on each practice."
			/>
		);
	}
	return (
		<div className="grid gap-6 lg:grid-cols-[15rem_minmax(0,1fr)]">
			<nav aria-label="Pending catalog updates" className="min-w-0">
				<Select
					items={proposals.map((proposal) => ({
						value: proposal.practiceSlug,
						label: proposal.offered.name,
					}))}
					value={selected.practiceSlug}
					onValueChange={setSelectedSlug}
					disabled={pending !== null}
				>
					<SelectTrigger aria-label="Update to review" className="w-full lg:hidden">
						<SelectValue />
					</SelectTrigger>
					<SelectContent aria-label="Updates to review" />
				</Select>
				<RadioGroup
					className="hidden lg:grid"
					aria-label="Update to review"
					value={selected.practiceSlug}
					onValueChange={setSelectedSlug}
					disabled={pending !== null}
				>
					{proposals.map((proposal) => (
						<RadioGroupCard key={proposal.practiceSlug} value={proposal.practiceSlug}>
							<span className="min-w-0 pe-7 wrap-anywhere">
								<span className="block font-medium">{proposal.offered.name}</span>
								<span className="text-xs text-muted-foreground">
									{proposal.fields.length} changed{" "}
									{proposal.fields.length === 1 ? "field" : "fields"}
								</span>
							</span>
						</RadioGroupCard>
					))}
				</RadioGroup>
			</nav>
			<PracticeReleaseReview
				key={`${selected.practiceSlug}:${selected.etag}`}
				proposal={selected}
				pending={pending}
				declineNote="Declining keeps your practice as it is until the catalog changes again. Reset to catalog stays available on the practice."
				onDecide={onDecide}
			/>
		</div>
	);
}
