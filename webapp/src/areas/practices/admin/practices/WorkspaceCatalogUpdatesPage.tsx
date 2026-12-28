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
import { Button } from "@/components/ui/button";
import { RadioGroup, RadioGroupCard } from "@/components/ui/radio-group";
import { Select, SelectTrigger, SelectValue, SelectContent } from "@/components/ui/select";
import type { PanelState } from "@/lib/panel-state";
import { WorkspaceReleaseDecision, type WorkspaceReleaseActions } from "./WorkspaceReleaseDecision";

export interface WorkspaceCatalogUpdatesPageProps extends Pick<
	PracticeReleaseReviewProps,
	"pending"
> {
	workspaceSlug: string;
	state: PanelState<{ proposals: PracticeReleaseProposal[] }>;
	decision: WorkspaceReleaseActions;
	includeDeclined: boolean;
	onShowAgain: (show: boolean) => void;
	onDecline: (proposal: PracticeReleaseProposal) => void;
}

/** Review one pending update at a time. Each decision applies to this workspace. */
export function WorkspaceCatalogUpdatesPage({
	workspaceSlug,
	state,
	pending,
	decision,
	includeDeclined,
	onShowAgain,
	onDecline,
}: WorkspaceCatalogUpdatesPageProps) {
	return (
		<PageLayout>
			<PageHeader
				title="Catalog updates"
				description="Choose which catalog changes to apply to this workspace."
				back={
					<PageBackLink
						render={
							<Link
								to="/w/$workspaceSlug/practices"
								params={{ workspaceSlug }}
								search={{ view: "workspace" }}
							/>
						}
					>
						Back to workspace practices
					</PageBackLink>
				}
				actions={
					<Button
						variant="outline"
						disabled={pending !== null}
						onClick={() => onShowAgain(!includeDeclined)}
					>
						{includeDeclined ? "Show pending updates" : "Review again"}
					</Button>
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
				<CatalogUpdateList
					proposals={state.proposals}
					pending={pending}
					decision={decision}
					onDecline={onDecline}
				/>
			)}
		</PageLayout>
	);
}

function CatalogUpdateList({
	proposals,
	pending,
	decision,
	onDecline,
}: { proposals: PracticeReleaseProposal[] } & Pick<
	WorkspaceCatalogUpdatesPageProps,
	"pending" | "decision" | "onDecline"
>) {
	const [selectedSlug, setSelectedSlug] = useState<string | null>(null);
	const selected =
		proposals.find((proposal) => proposal.practiceSlug === selectedSlug) ?? proposals[0];
	if (selected === undefined) {
		return (
			<EmptyState
				icon={<Inbox />}
				title="No updates to review"
				description="Catalog changes appear here. Choose Review again to see updates you can reconsider."
			/>
		);
	}
	return (
		<div className="grid gap-6 lg:grid-cols-[15rem_minmax(0,1fr)]">
			<nav aria-label="Catalog updates" className="min-w-0">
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
							<span className="font-medium">{proposal.offered.name}</span>
							{!proposal.pending && (
								<span className="text-xs text-muted-foreground">Available again</span>
							)}
							<span className="text-xs text-muted-foreground">
								{proposal.fields.length} changed {proposal.fields.length === 1 ? "field" : "fields"}
							</span>
						</RadioGroupCard>
					))}
				</RadioGroup>
			</nav>
			<PracticeReleaseReview
				key={selected.practiceSlug}
				proposal={selected}
				pending={pending}
				renderDecision={(choices, ready) => (
					<WorkspaceReleaseDecision
						offer={selected}
						choices={choices}
						ready={ready}
						disabled={pending !== null}
						pending={
							pending?.practiceSlug === selected.practiceSlug && pending.etag === selected.etag
								? pending.action
								: null
						}
						decision={decision}
						onDecline={() => onDecline(selected)}
					/>
				)}
			/>
		</div>
	);
}
