import { Link } from "@tanstack/react-router";
import { ChevronRight, CircleCheck, CircleDashed, CircleHelp, Clock } from "lucide-react";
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
	ItemMedia,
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
	if (overview && complete) {
		return (
			<span className="inline-flex items-center gap-1.5 text-sm text-muted-foreground">
				<CircleCheck className="size-4" aria-hidden />
				Setup complete
			</span>
		);
	}
	const remaining = facts.filter((row) => row.status !== "done");
	return (
		<Section
			size="md"
			title={overview ? "Set up this workspace" : "Setup details"}
			actions={
				overview && state.status === "ready" ? (
					<span className="text-sm text-muted-foreground">
						{facts.length - remaining.length} of {facts.length} complete
					</span>
				) : undefined
			}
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
					{state.status === "loading" &&
						Array.from({ length: SETUP_ROW_COUNT }, (_, index) => <SetupRowSkeleton key={index} />)}
					{overview &&
						state.status === "ready" &&
						remaining.map((row, index) => (
							<SetupAction
								primary={index === 0}
								key={row.id}
								row={row}
								facts={state.facts}
								workspaceSlug={workspaceSlug}
							/>
						))}
					{!overview &&
						state.status === "ready" &&
						facts.map((setupRow) => (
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

function SetupAction({
	primary,
	row,
	facts,
	workspaceSlug,
}: {
	primary: boolean;
	row: WorkspaceSetupRow;
	facts: WorkspaceSetupFacts;
	workspaceSlug: string;
}) {
	const { source } = facts;
	const recent =
		row.id === "firstReview" &&
		row.status === "to-do" &&
		(source === undefined || isScmProvider(source.kind));
	const repositoryAction = () => {
		switch (facts.repositories.status) {
			case "not-connected": {
				return source ? `Connect ${source.name}` : "Connect a source";
			}
			case "empty": {
				return `Add a ${source && !isScmProvider(source.kind) ? "source" : "repository"}`;
			}
			case "problem": {
				return `Check ${source?.name ?? "the connection"}`;
			}
			case "receiving-events":
			case "synced":
			case "syncing":
			case "unknown":
			case "waiting":
			case "waiting-for-event": {
				return row.title;
			}
		}
	};
	const actions = {
		repositories: repositoryAction(),
		practiceReviews: "Turn on reviews",
		practices: "Choose practices",
		reviewModel: "Choose a review model",
		feedbackMode: "Choose a feedback mode",
		firstReview: recent ? "Review recent work" : "Check the first review",
	};
	const unknown = row.status === "unknown";
	const pendingIcon = row.status === "in-progress" ? Clock : CircleDashed;
	const Icon = unknown ? CircleHelp : pendingIcon;
	const action = unknown ? `Check ${row.title.toLowerCase()}` : actions[row.id];
	let target = rowLink(row.id, workspaceSlug, source?.kind);
	if (row.id === "repositories" && source === undefined) {
		target = <Link to="/w/$workspaceSlug/admin/integrations" params={{ workspaceSlug }} />;
	}
	if (recent) {
		target = (
			<Link
				to="/w/$workspaceSlug/admin/practices/review"
				params={{ workspaceSlug }}
				search={{ section: "past-work" }}
			/>
		);
	}
	const purpose = {
		repositories: source
			? `Choose the work Hephaestus can read in ${source.name}.`
			: "Bring in work from GitHub, GitLab, Slack or Figma.",
		practiceReviews: "Run reviews automatically or let members request them.",
		practices: "Choose what Hephaestus checks in each review.",
		reviewModel: "Select the AI model that checks the work.",
		feedbackMode: "Decide when to send comments and practice cards.",
		firstReview: recent
			? "Check a recent change against your practices."
			: "See whether the first review has finished.",
	};
	const description = unknown || row.status === "in-progress" ? row.summary : purpose[row.id];
	return (
		<li>
			<Item
				variant="row"
				aria-current={primary ? "step" : undefined}
				render={target}
			>
				<ItemMedia
					className={
						primary
							? "rounded-full bg-primary p-1 text-primary-foreground"
							: "text-muted-foreground"
					}
				>
					<Icon className="size-4" aria-hidden />
				</ItemMedia>
				<ItemContent>
					<ItemTitle>{primary ? <strong>{action}</strong> : action}</ItemTitle>
					<ItemDescription>{description}</ItemDescription>
				</ItemContent>
				<ItemActions>
					<ChevronRight aria-hidden className="size-4 text-muted-foreground" />
				</ItemActions>
			</Item>
		</li>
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
