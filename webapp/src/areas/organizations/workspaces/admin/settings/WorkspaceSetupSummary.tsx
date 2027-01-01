import { Link } from "@tanstack/react-router";
import { type ReactElement, useId } from "react";
import { Section } from "@/components/patterns/page/Section";
import { ItemReference, ItemScope } from "@/domain/items/ItemReference";
import { isVisibleReference, refKey } from "@/domain/items/item-reference";

import { WORKSPACE_SETUP_STATUS_DEFS } from "@/areas/organizations/workspaces/vocabulary/workspace-setup-status-defs";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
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

import { SettingsRowLink } from "./SettingsRowLink";
import {
	type WorkspaceSetupFacts,
	type WorkspaceSetupRow,
	workspaceSetupRows,
} from "./workspace-setup";

export type WorkspaceSetupSummaryState = PanelState<{ facts: WorkspaceSetupFacts }>;

export interface WorkspaceSetupSummaryProps {
	workspaceSlug: string;
	state: WorkspaceSetupSummaryState;
}

/** The page that changes each fact, and the words of its link. */
function rowDestination(
	{ id, status }: WorkspaceSetupRow,
	workspaceSlug: string,
): { link: ReactElement; label: string } {
	const params = { workspaceSlug };
	switch (id) {
		case "sources": {
			return {
				link: <Link to="/w/$workspaceSlug/admin/integrations" params={params} />,
				label: "Integrations",
			};
		}
		case "practiceReviews": {
			return {
				link: (
					<Link
						to="/w/$workspaceSlug/admin/practices/review"
						params={params}
						search={{ section: "automated-review" }}
					/>
				),
				label: "Review settings",
			};
		}
		case "practices": {
			return {
				link: <Link to="/w/$workspaceSlug/admin/practices" params={params} />,
				label: "Practice setup",
			};
		}
		case "reviewModel": {
			return {
				link: (
					<Link
						to="/w/$workspaceSlug/admin/models"
						params={params}
						search={{ purpose: "PRACTICE_REVIEW" }}
					/>
				),
				label: "AI models",
			};
		}
		case "feedbackMode": {
			return {
				link: <Link to="/w/$workspaceSlug/admin/practices/review" params={params} />,
				label: "Review settings",
			};
		}
		case "firstReview": {
			// Before the first review, the one next step is to start one on recent work.
			return status === "to-do"
				? {
						link: (
							<Link
								to="/w/$workspaceSlug/admin/practices/review"
								params={params}
								search={{ section: "past-work" }}
							/>
						),
						label: "Review recent work",
					}
				: {
						link: <Link to="/w/$workspaceSlug/admin/practices/reviews/overview" params={params} />,
						label: "Review overview",
					};
		}
	}
}

/** Each setup step with the page that changes it. The server state determines which steps are complete. */
export function WorkspaceSetupSummary({ workspaceSlug, state }: WorkspaceSetupSummaryProps) {
	const id = useId();
	const peers =
		state.status === "ready" ? (state.facts.sources?.map((source) => source.reference) ?? []) : [];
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
					{state.status === "loading" ? (
						Array.from({ length: SETUP_ROW_COUNT }, (_, index) => <SetupRowSkeleton key={index} />)
					) : (
						<ItemScope items={peers}>
							{workspaceSetupRows(state.facts).map((setupRow, index) => (
								<SetupRow
									key={
										setupRow.reference && isVisibleReference(setupRow.reference)
											? refKey(setupRow.reference)
											: `${setupRow.id}-${index}`
									}
									row={setupRow}
									workspaceSlug={workspaceSlug}
								/>
							))}
						</ItemScope>
					)}
				</ItemGroup>
			)}
		</Section>
	);
}

const SETUP_ROW_COUNT = 6;

function SetupRow({ row, workspaceSlug }: { row: WorkspaceSetupRow; workspaceSlug: string }) {
	const { link, label } = rowDestination(row, workspaceSlug);
	return (
		<Item render={<li />} variant="row">
			<ItemContent measure="sentence">
				<ItemTitle>
					<span className="inline-flex min-h-6 flex-wrap items-center">
						{row.reference && (
							<ItemReference to={row.reference} level="named" interactive={false} />
						)}
						{/* A flex container drops a bare space between its items. */}
						{row.reference && row.title && <span className="whitespace-pre"> </span>}
						{row.title}
					</span>
					<StatusBadge def={WORKSPACE_SETUP_STATUS_DEFS[row.status]} />
				</ItemTitle>
				<ItemDescription>{row.summary}</ItemDescription>
				{row.id === "firstReview" && row.status === "to-do" && (
					<ItemDescription>
						Only an admin can start a review of recent work. Members see results on their Practices
						pages. Hephaestus withholds feedback on merged work.
					</ItemDescription>
				)}
			</ItemContent>
			<ItemActions>
				<SettingsRowLink link={link}>{label}</SettingsRowLink>
			</ItemActions>
		</Item>
	);
}

function SetupRowSkeleton() {
	return (
		<Item render={<li />} variant="row">
			<ItemContent measure="sentence">
				<Skeleton className="h-4 w-44" />
				<Skeleton className="h-4 w-64 max-w-full" />
			</ItemContent>
			<ItemActions>
				<Skeleton className="h-4 w-24" />
			</ItemActions>
		</Item>
	);
}
