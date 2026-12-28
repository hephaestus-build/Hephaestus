import { Link } from "@tanstack/react-router";
import { type ReactElement, useId } from "react";
import { Section } from "@/components/patterns/page/Section";

import { WORKSPACE_SETUP_STATUS_DEFS } from "@/areas/workspaces/vocabulary/workspace-setup-status-defs";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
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

import {
	type WorkspaceSetupFacts,
	type WorkspaceSetupRow,
	type WorkspaceSetupRowId,
	workspaceSetupRows,
} from "./workspace-setup";

export type WorkspaceSetupSummaryState = PanelState<{ facts: WorkspaceSetupFacts }>;

export interface WorkspaceSetupSummaryProps {
	workspaceSlug: string;
	sourceControl?: "GITHUB" | "GITLAB";
	state: WorkspaceSetupSummaryState;
}

/** The page that changes each fact. */
function rowLink(
	id: WorkspaceSetupRowId,
	{ workspaceSlug, sourceControl }: Omit<WorkspaceSetupSummaryProps, "state">,
): ReactElement {
	const params = { workspaceSlug };
	switch (id) {
		case "repositories": {
			const to =
				sourceControl === "GITLAB"
					? "/w/$workspaceSlug/integrations/gitlab"
					: sourceControl === "GITHUB"
						? "/w/$workspaceSlug/integrations/github"
						: "/w/$workspaceSlug/integrations";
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
					to="/w/$workspaceSlug/models"
					params={params}
					search={{ purpose: "PRACTICE_REVIEW" }}
				/>
			);
		}
		case "feedbackMode": {
			return <Link to="/w/$workspaceSlug/admin/practices/review" params={params} />;
		}
		case "firstReview": {
			return <Link to="/w/$workspaceSlug/admin/practices/reviews" params={params} />;
		}
	}
}

/** Links each setup step to its settings. The server state determines which steps are complete. */
export function WorkspaceSetupSummary({
	workspaceSlug,
	sourceControl,
	state,
}: WorkspaceSetupSummaryProps) {
	const id = "setup-summary";
	return (
		<Section size="lg" title="Setup summary" id={id}>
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
						: workspaceSetupRows(state.facts).map((setupRow) => (
								<SetupRow
									key={setupRow.id}
									row={setupRow}
									workspaceSlug={workspaceSlug}
									sourceControl={sourceControl}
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
	...scope
}: { row: WorkspaceSetupRow } & Omit<WorkspaceSetupSummaryProps, "state">) {
	const summaryId = useId();
	const statusId = useId();
	return (
		<Item render={<li />} variant="row">
			<ItemContent>
				<ItemTitle>
					<InlineLink
						render={rowLink(row.id, scope)}
						className="inline-flex min-h-6 items-center"
						aria-describedby={`${summaryId} ${statusId}`}
					>
						{row.title}
					</InlineLink>
				</ItemTitle>
				<ItemDescription id={summaryId}>{row.summary}</ItemDescription>
				{row.id === "firstReview" && row.status === "to-do" && (
					<RecentWorkNote workspaceSlug={scope.workspaceSlug} />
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
			. Members see results on their Practice profiles. Hephaestus withholds feedback on merged
			work.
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
