import { CircleCheck } from "lucide-react";
import { type ReactNode, useId } from "react";
import { definitionFor } from "@/components/patterns/status/status-def";
import { LoadingRegion } from "@/components/ui/loading-region";
import { ProviderLink } from "@/integrations/items/ProviderLink";

import type { ProductFeedbackCleanupAction, ProductFeedbackNeedsAction } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { AlertDialog, AlertDialogTrigger } from "@/components/ui/alert-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { GitHubReference } from "@/integrations/github/components/Reference";
import { hasText } from "@/lib/text";

import { FEEDBACK_KIND_DEFS } from "@/areas/operations/product-feedback/feedback-kind-defs";

export type AdminProductFeedbackNeedsActionState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			items: ProductFeedbackNeedsAction[];
			/** Erased reports whose GitHub issues only a maintainer can finish removing. */
			cleanups: ProductFeedbackCleanupAction[];
	  };

export interface AdminProductFeedbackNeedsActionListProps {
	state: AdminProductFeedbackNeedsActionState;
	/** Reports with a retry, and cleanup steps with a confirmation, in flight. */
	pendingIds: ReadonlySet<string>;
	onRetryFiling: (item: ProductFeedbackNeedsAction) => void;
	onConfirmCleanup: (cleanup: ProductFeedbackCleanupAction) => void;
}

const ROUTE_WORDS: Record<ProductFeedbackNeedsAction["route"], string> = {
	PUBLIC: "Public issue",
	PRIVATE: "Private issue",
	ADMINS: "Instance admins in Reports",
};

const SKELETON_ROWS = 2;

/**
 * What waits for an admin: reports that failed to file, with Retry, and erased reports whose GitHub
 * issue a maintainer must finish removing, with Confirm done. Confirming deletes the issue locator,
 * so it asks first.
 */
export function AdminProductFeedbackNeedsActionList({
	state,
	pendingIds,
	onRetryFiling,
	onConfirmCleanup,
}: AdminProductFeedbackNeedsActionListProps) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load the reports that need action"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading reports that need attention…">
				<ul className="flex flex-col divide-y rounded-lg border">
					{Array.from({ length: SKELETON_ROWS }, (_, index) => (
						<li key={index} className="flex flex-col gap-2 p-3">
							<Skeleton className="h-5 w-40" />
							<Skeleton className="h-4 w-2/3" />
						</li>
					))}
				</ul>
			</LoadingRegion>
		);
	}
	if (state.items.length === 0 && state.cleanups.length === 0) {
		return <EmptyState icon={<CircleCheck />} title="Nothing needs action" />;
	}
	return (
		<ul className="flex flex-col divide-y rounded-lg border">
			{state.items.map((item) => (
				<NeedsActionRow
					key={item.id}
					item={item}
					pending={pendingIds.has(item.id)}
					onRetryFiling={onRetryFiling}
				/>
			))}
			{state.cleanups.map((cleanup) => (
				<CleanupRow
					key={cleanup.id}
					cleanup={cleanup}
					pending={pendingIds.has(cleanup.id)}
					onConfirm={onConfirmCleanup}
				/>
			))}
		</ul>
	);
}

function NeedsActionRow({
	item,
	pending,
	onRetryFiling,
}: {
	item: ProductFeedbackNeedsAction;
	pending: boolean;
	onRetryFiling: (item: ProductFeedbackNeedsAction) => void;
}) {
	const id = useId();
	return (
		<li className="flex flex-wrap items-center justify-between gap-3 p-3 text-sm">
			<div id={`${id}-summary`} className="flex min-w-0 flex-col gap-1">
				<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
					<StatusBadge def={definitionFor(FEEDBACK_KIND_DEFS, item.kind)} />
					<span className="text-muted-foreground">
						Sent <RelativeTime value={item.createdAt} /> · stopped{" "}
						<RelativeTime value={item.stoppedAt} />
					</span>
				</div>
				<p className="break-words">{item.reason}</p>
				<p className="break-words text-muted-foreground">
					{ROUTE_WORDS[item.route]}
					{hasText(item.repository) && (
						<>
							{" "}
							in{" "}
							<GitHubReference
								place={{ kind: "repository", name: item.repository }}
								register="compact"
							/>
						</>
					)}
				</p>
			</div>
			<Button
				pending={pending}
				type="button"
				variant="outline"
				size="sm"
				aria-describedby={`${id}-summary`}
				onClick={() => onRetryFiling(item)}
			>
				{pending ? "Retrying…" : "Retry"}
			</Button>
		</li>
	);
}

function CleanupRow({
	cleanup,
	pending,
	onConfirm,
}: {
	cleanup: ProductFeedbackCleanupAction;
	pending: boolean;
	onConfirm: (cleanup: ProductFeedbackCleanupAction) => void;
}) {
	const id = useId();
	const repository = (
		<GitHubReference place={{ kind: "repository", name: cleanup.repository }} register="compact" />
	);
	const issue =
		cleanup.issueNumber === undefined ? undefined : (
			<ProviderLink href={cleanup.issueUrl}>
				<GitHubReference
					place={{ kind: "number", repository: cleanup.repository, number: cleanup.issueNumber }}
					register="compact"
				/>
			</ProviderLink>
		);
	let task: ReactNode;
	if (cleanup.step === "EDIT_HISTORY") {
		task = (
			<>
				Delete the closed issue {issue ?? repository}. Its edit history still shows the erased text.
				Deleting individual revisions leaves the original title in the timeline.
			</>
		);
	} else if (issue === undefined) {
		task = (
			<>
				An issue in {repository} may still show the erased text, but Hephaestus could not find it.
				Look for an issue whose body contains <code className="break-all">{cleanup.marker}</code>,
				or that has the same title as the report’s other issues. Steps with the same erasure date
				can link to them, and the timeline of an erased issue shows its earlier title. Remove the
				issue if it exists.
			</>
		);
	} else {
		task = (
			<>
				Hephaestus could not finish removing {issue} within 30 days. Transfer it to a private
				repository, remove its text and edit history, and close it, or delete the issue.
			</>
		);
	}
	return (
		<li className="flex flex-wrap items-center justify-between gap-3 p-3 text-sm">
			<div id={`${id}-summary`} className="flex min-w-0 flex-col gap-1">
				<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
					<Badge variant="outline">Erased report</Badge>
					<span className="text-muted-foreground">
						Erased <RelativeTime value={cleanup.erasedAt} /> · waiting since{" "}
						<RelativeTime value={cleanup.since} />
					</span>
				</div>
				<p className="break-words">{task}</p>
			</div>
			<AlertDialog>
				<AlertDialogTrigger
					render={
						<Button
							pending={pending}
							type="button"
							variant="outline"
							size="sm"
							aria-describedby={`${id}-summary`}
						>
							{pending ? "Confirming…" : "Confirm done"}
						</Button>
					}
				/>
				<ConfirmDialogContent
					title="Is the erased text gone from GitHub?"
					description="Hephaestus will forget the issue’s location and can no longer show you the link."
					confirmVariant="default"
					confirmLabel="Confirm done"
					onConfirm={() => onConfirm(cleanup)}
				/>
			</AlertDialog>
		</li>
	);
}
