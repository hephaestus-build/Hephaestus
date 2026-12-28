import { Inbox } from "lucide-react";
import { useId } from "react";
import { definitionFor } from "@/components/patterns/status/status-def";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";

import type { FeedbackItem } from "@/api/types.gen";
import { DraftingProgress } from "@/areas/operations/product-feedback/DraftingProgress";
import { FeedbackListSkeleton } from "@/areas/operations/product-feedback/FeedbackListSkeleton";
import { FiledIssue } from "@/areas/operations/product-feedback/FiledIssue";
import { PublicHoldNotice } from "@/areas/operations/product-feedback/PublicHoldNotice";
import {
	REPORT_STATE_DEFS,
	REPORT_VISIBILITY_DEFS,
} from "@/areas/operations/product-feedback/report-state-defs";
import { ReportStatusLine } from "@/areas/operations/product-feedback/ReportStatusLine";
import { reasonSentence, SILENT_MODE_WAIT } from "@/areas/operations/product-feedback/sharing-copy";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { AlertDialog, AlertDialogTrigger } from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardFooter, CardHeader, CardTitle } from "@/components/ui/card";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { Pagination } from "@/components/ui/pagination";
import { formatDateTime } from "@/lib/dates";
import { hasText } from "@/lib/text";

import { FEEDBACK_KIND_DEFS } from "@/areas/operations/product-feedback/feedback-kind-defs";

export type FeedbackStatusFilter = "OPEN" | "IN_FLIGHT" | "ON_GITHUB" | "RESOLVED" | "ALL";

export type AdminFeedbackListState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			items: FeedbackItem[];
			/** Which slice is showing, which decides what an empty page means. */
			filter: FeedbackStatusFilter;
			page: number;
			totalPages: number;
			onPageChange: (page: number) => void;
	  };

export interface AdminFeedbackListProps {
	state: AdminFeedbackListState;
	/** Items with a triage change in flight. */
	pendingIds: ReadonlySet<string>;
	/** Items on their way to GitHub. */
	filingIds?: ReadonlySet<string>;
	onTriage: (item: FeedbackItem, resolved: boolean) => void;
	/** Sends a saved report to GitHub; offered only where the item says it can go. */
	onFile: (item: FeedbackItem) => void;
}

const EMPTY_COPY: Record<FeedbackStatusFilter, { title: string; description: string }> = {
	OPEN: {
		title: "No reports need your attention",
		description: "When a report needs an admin, you can review it here.",
	},
	IN_FLIGHT: {
		title: "Nothing on its way",
		description: "Reports appear here while Hephaestus drafts and files them.",
	},
	ON_GITHUB: {
		title: "No open issues",
		description: "Filed reports with an open issue appear here.",
	},
	RESOLVED: {
		title: "No closed reports yet",
		description:
			"Reports appear here when an admin resolves them or someone closes the GitHub issue.",
	},
	ALL: {
		title: "No feedback yet",
		description: "Members send ideas, bug reports and feedback from the header.",
	},
};

/**
 * Feedback and bug reports, one card each. Resolving is bookkeeping for the administrators —
 * nobody is notified — so it is one press and reversible.
 */
export function AdminFeedbackList({
	state,
	pendingIds,
	filingIds,
	onTriage,
	onFile,
}: AdminFeedbackListProps) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load feedback"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.status === "loading") {
		return <FeedbackListSkeleton />;
	}
	if (state.items.length === 0) {
		const copy = EMPTY_COPY[state.filter];
		return <EmptyState icon={<Inbox />} title={copy.title} description={copy.description} />;
	}
	return (
		<div className="flex flex-col gap-4">
			<ul className="flex flex-col gap-3">
				{state.items.map((item) => (
					<li key={item.id}>
						<FeedbackCard
							item={item}
							pending={pendingIds.has(item.id)}
							filing={filingIds?.has(item.id) === true}
							onTriage={onTriage}
							onFile={onFile}
						/>
					</li>
				))}
			</ul>
			<Pagination
				page={state.page + 1}
				pageCount={state.totalPages}
				onPageChange={(next) => state.onPageChange(next - 1)}
			/>
		</div>
	);
}

interface FeedbackCardProps {
	item: FeedbackItem;
	pending: boolean;
	filing: boolean;
	onTriage: (item: FeedbackItem, resolved: boolean) => void;
	onFile: (item: FeedbackItem) => void;
}

function FeedbackCard({ item, pending, filing, onTriage, onFile }: FeedbackCardProps) {
	const headingId = useId();
	const kind = definitionFor(FEEDBACK_KIND_DEFS, item.kind);
	const resolved = item.resolvedAt !== undefined;
	const visibility = definitionFor(REPORT_VISIBILITY_DEFS, item.visibility);
	let triageLabel = resolved ? "Reopen" : "Mark resolved";
	if (pending) {
		triageLabel = "Saving…";
	}
	return (
		<Card size="sm" render={<article aria-labelledby={headingId} />}>
			<CardHeader className="flex flex-wrap items-baseline justify-between">
				<div className="flex min-w-0 flex-wrap items-baseline gap-x-3 gap-y-1 wrap-anywhere">
					<CardTitle
						className="flex flex-wrap items-center gap-x-3 gap-y-1"
						render={
							<h3 id={headingId}>
								<span className="inline-flex items-center gap-2">
									<kind.icon className="size-4" aria-hidden />
									{kind.label}
								</span>
								<span className="font-medium">
									{item.account?.displayName ?? "Reporter unavailable"}
								</span>
							</h3>
						}
					/>
					{hasText(item.account?.email) && (
						<a
							href={`mailto:${item.account.email}`}
							className="break-all text-muted-foreground underline underline-offset-4 hover:text-foreground"
						>
							{item.account.email}
						</a>
					)}
					<span className="text-muted-foreground">
						{item.workspace?.displayName ?? "No workspace"}
					</span>
				</div>
				<ReportStatusLine report={item} />
			</CardHeader>
			<CardContent className="flex flex-col gap-3">
				<p className="max-w-3xl whitespace-pre-wrap">{item.message}</p>
				{item.state === "DRAFTING" && (
					<DraftingProgress
						since={item.draftingSince}
						deadline={item.draftDeadline}
						waitingForModel={item.waitingForModel}
						wantsPublic={item.route === "PUBLIC"}
						reader="admin"
					/>
				)}
				{item.heldBySilentMode ? (
					<p className="text-muted-foreground">{SILENT_MODE_WAIT}</p>
				) : (
					<PublicHoldNotice
						state={item.state}
						filedAfter={item.filedAfter}
						wantsPublic={item.route === "PUBLIC"}
						reader="admin"
					/>
				)}
				{item.state === "HELD" && hasText(item.draftTitle) && (
					<HeldDraft title={item.draftTitle} description={item.draftDescription} />
				)}
				{item.route === "PRIVATE" && item.allowPublic && (
					<p className="text-muted-foreground">The reporter allows a public issue.</p>
				)}
				{hasText(item.reason) && (
					<p className="text-muted-foreground">{reasonSentence(item.reason, item.allowPublic)}</p>
				)}
				{hasText(item.issueTitle) && hasText(item.issueText) && (
					<FiledIssue title={item.issueTitle} text={item.issueText} />
				)}
			</CardContent>
			<Collapsible>
				<CardFooter>
					<CollapsibleSummary aria-describedby={headingId}>Report details</CollapsibleSummary>
					<StatusBadge def={definitionFor(REPORT_STATE_DEFS, item.state)} />
					<StatusBadge def={visibility} />
					{item.visibility === "UNKNOWN" &&
						hasText(item.issueUrl) &&
						item.issueNumber !== undefined && (
							<InlineLink href={item.issueUrl} external tone="prose">
								Check issue #{item.issueNumber}
							</InlineLink>
						)}
					<div className="ms-auto flex min-w-0 flex-wrap items-center gap-2">
						{resolved && (
							<span className="wrap-anywhere text-muted-foreground">
								Resolved by {item.resolvedBy?.displayName ?? "a deleted account"}{" "}
								<RelativeTime value={item.resolvedAt} />
							</span>
						)}
						{item.canFile && (
							<AlertDialog>
								<AlertDialogTrigger
									render={
										<Button
											aria-describedby={headingId}
											pending={filing}
											type="button"
											variant="outline"
											size="sm"
											disabled={pending}
										>
											{filing ? "Filing…" : "File on GitHub"}
										</Button>
									}
								/>
								<ConfirmDialogContent
									title="File this report on GitHub?"
									description={
										<>
											{item.savedBeforeDisclosure
												? "It becomes a private issue with the sender’s text as written. No AI model reads it."
												: "An AI model drafts a private issue from it."}{" "}
											The text leaves this instance, and the sender’s name stays here. You cannot
											take this back.
										</>
									}
									confirmVariant="default"
									confirmLabel="File on GitHub"
									onConfirm={() => onFile(item)}
								/>
							</AlertDialog>
						)}
						{item.canTriage && (
							<Button
								aria-describedby={headingId}
								pending={pending}
								type="button"
								variant="outline"
								size="sm"
								disabled={pending || filing}
								onClick={() => onTriage(item, !resolved)}
							>
								{triageLabel}
							</Button>
						)}
					</div>
				</CardFooter>
				<CollapsibleContent>
					<CardContent>
						<ReportDetails item={item} />
					</CardContent>
				</CollapsibleContent>
			</Collapsible>
		</Card>
	);
}

/**
 * The model's draft while the report waits to become public: the title in view, the text on request.
 * `FiledIssue` puts the title inside its disclosure too, so it does not fit here.
 */
function HeldDraft({ title, description }: { title: string; description?: string }) {
	return (
		<div className="flex flex-col gap-1 rounded-lg border p-3">
			<p className="text-sm text-muted-foreground">The drafted issue</p>
			<p className="font-medium break-words">{title}</p>
			{hasText(description) && (
				<Collapsible>
					<CollapsibleSummary aria-label={`The drafted text: ${title}`}>
						The drafted text
					</CollapsibleSummary>
					<CollapsibleContent>
						<p className="mt-1 text-sm break-words whitespace-pre-wrap">{description}</p>
					</CollapsibleContent>
				</Collapsible>
			)}
		</div>
	);
}

function ReportDetails({ item }: { item: FeedbackItem }) {
	return (
		<DescriptionList variant="compact" size="sm">
			<DescriptionListRow label="Sent">{formatDateTime(item.createdAt)}</DescriptionListRow>
			{item.resolvedAt && (
				<DescriptionListRow label="Resolved">{formatDateTime(item.resolvedAt)}</DescriptionListRow>
			)}
			{hasText(item.pagePath) && (
				<DescriptionListRow label="Page">
					<code className="break-all">{item.pagePath}</code>
				</DescriptionListRow>
			)}
			{hasText(item.appVersion) && (
				<DescriptionListRow label="Version">Hephaestus {item.appVersion}</DescriptionListRow>
			)}
		</DescriptionList>
	);
}
