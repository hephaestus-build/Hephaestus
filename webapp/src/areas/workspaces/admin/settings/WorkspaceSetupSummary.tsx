import { Link } from "@tanstack/react-router";
import { CircleCheck } from "lucide-react";
import { type ReactElement, useId } from "react";
import { Section } from "@/components/patterns/page/Section";
import { useSectionOpen } from "@/components/patterns/page/section-folds";

import { WORKSPACE_SETUP_STATUS_DEFS } from "@/areas/workspaces/vocabulary/workspace-setup-status-defs";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { InlineLink } from "@/components/ui/inline-link";
import {
	ItemGroup,
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemTitle,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";
import { DETAIL_ROUTE } from "@/lib/provider/integration-routes";
import { isScmProvider } from "@/lib/provider/provider-terms";

import {
	type WorkspaceSetupFacts,
	type WorkspaceSetupRow,
	type WorkspaceSetupRowId,
	workspaceSetupRows,
} from "./workspace-setup";

export type WorkspaceSetupSummaryState = PanelState<{ facts: WorkspaceSetupFacts }>;

export interface WorkspaceSetupSummaryProps {
	workspaceSlug: string;
	state: WorkspaceSetupSummaryState;
	preferenceKey?: string;
	overview?: boolean;
}

/** The page that changes each fact. */
function rowLink(
	id: WorkspaceSetupRowId,
	workspaceSlug: string,
	sourceKind?: string,
): ReactElement {
	const params = { workspaceSlug };
	switch (id) {
		case "repositories": {
			const to =
				sourceKind === undefined
					? "/w/$workspaceSlug/admin/integrations/scm"
					: (definitionFor(DETAIL_ROUTE, sourceKind, undefined) ??
						"/w/$workspaceSlug/admin/integrations");
			return <Link to={to} params={params} />;
		}
		case "practiceReviews": {
			return (
				<Link
					to="/w/$workspaceSlug/admin/practices/review"
					params={params}
					search={{ section: "automated-review" }}
				/>
			);
		}
		case "practices": {
			return <Link to="/w/$workspaceSlug/admin/practices" params={params} />;
		}
		case "reviewModel": {
			return (
				<Link
					to="/w/$workspaceSlug/admin/models"
					params={params}
					search={{ purpose: "PRACTICE_REVIEW" }}
				/>
			);
		}
		case "feedbackMode": {
			return <Link to="/w/$workspaceSlug/admin/practices/review" params={params} />;
		}
		case "firstReview": {
			return <Link to="/w/$workspaceSlug/admin/practices/reviews/overview" params={params} />;
		}
	}
}

/** Links each setup step to its settings. The server state determines which steps are complete. */
export function WorkspaceSetupSummary({
	workspaceSlug,
	state,
	preferenceKey,
	overview = false,
}: WorkspaceSetupSummaryProps) {
	const id = useId();
	const facts = state.status === "ready" ? workspaceSetupRows(state.facts) : [];
	const sourceKind = state.status === "ready" ? state.facts.source?.kind : undefined;
	const complete = facts.length > 0 && facts.every(({ status }) => status === "done");
	const [open, onOpenChange] = useSectionOpen(
		state.status === "ready" ? (preferenceKey ?? `setup-details:${workspaceSlug}`) : undefined,
		{ defaultOpen: !complete },
	);
	const completeLayout = open ? "w-full" : "space-y-0 self-end";
	const overviewTitle = complete ? (
		<span className="inline-flex items-center gap-1 text-muted-foreground">
			<CircleCheck className="size-4" aria-hidden />
			Setup complete
		</span>
	) : (
		"Set up this workspace"
	);
	return (
		<Section
			size={overview && complete ? "sm" : "lg"}
			className={overview && complete ? completeLayout : undefined}
			title={overview ? overviewTitle : "Setup details"}
			id={id}
			fold={{ open, onOpenChange }}
		>
			{state.status === "error" ? (
				<QueryErrorAlert
					error={state.error}
					title="We could not load the setup summary"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			) : (
				<ItemGroup
					variant="outline"
					render={<ul />}
					aria-labelledby={`${id}-title`}
					aria-busy={state.status === "loading"}
				>
					{state.status === "loading"
						? Array.from({ length: SETUP_ROW_COUNT }, (_, index) => (
								<SetupRowSkeleton key={index} />
							))
						: facts.map((setupRow) => (
								<SetupRow
									key={setupRow.id}
									row={setupRow}
									workspaceSlug={workspaceSlug}
									sourceKind={sourceKind}
								/>
							))}
				</ItemGroup>
			)}
		</Section>
	);
}

const SETUP_ROW_COUNT = 6;

function SetupRow({
	row,
	workspaceSlug,
	sourceKind,
}: {
	row: WorkspaceSetupRow;
	workspaceSlug: string;
	sourceKind?: string;
}) {
	const summaryId = useId();
	const statusId = useId();
	return (
		<Item render={<li />} variant="row">
			<ItemContent>
				<ItemTitle>
					<InlineLink
						render={rowLink(row.id, workspaceSlug, sourceKind)}
						className="inline-flex min-h-6 items-center"
						aria-describedby={`${summaryId} ${statusId}`}
					>
						{row.title}
					</InlineLink>
				</ItemTitle>
				<ItemDescription id={summaryId}>{row.summary}</ItemDescription>
				{row.id === "firstReview" &&
					row.status === "to-do" &&
					(sourceKind === undefined || isScmProvider(sourceKind)) && (
						<RecentWorkNote workspaceSlug={workspaceSlug} />
					)}
			</ItemContent>
			<ItemActions>
				<StatusBadge id={statusId} def={WORKSPACE_SETUP_STATUS_DEFS[row.status]} />
			</ItemActions>
		</Item>
	);
}

/** The one next step before the first review, and what it does and does not do. */
function RecentWorkNote({ workspaceSlug }: { workspaceSlug: string }) {
	return (
		<ItemDescription>
			Only an admin can start{" "}
			<InlineLink
				render={
					<Link
						to="/w/$workspaceSlug/admin/practices/review"
						params={{ workspaceSlug }}
						search={{ section: "past-work" }}
					/>
				}
				tone="prose"
			>
				Review recent work
			</InlineLink>
			. Members see results on their Practices pages. Hephaestus withholds feedback on merged work.
		</ItemDescription>
	);
}

function SetupRowSkeleton() {
	return (
		<Item render={<li />} variant="row">
			<ItemContent>
				<Skeleton className="h-4 w-32" />
				<Skeleton className="h-4 w-64 max-w-full" />
			</ItemContent>
			<ItemActions>
				<Skeleton className="h-5 w-20 rounded-full" />
			</ItemActions>
		</Item>
	);
}
