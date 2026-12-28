import { Inbox, MoreHorizontal, ChevronRight } from "lucide-react";
import { useId, useState, type ReactNode } from "react";
import { Section } from "@/components/patterns/page/Section";
import { FilterToggle } from "@/components/patterns/results/FilterToggle";
import { ResultCount } from "@/components/patterns/results/ResultCount";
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
import {
	Collapsible,
	CollapsibleContent,
	CollapsibleSummary,
	CollapsibleTrigger,
} from "@/components/ui/collapsible";
import {
	DropdownMenu,
	DropdownMenuTrigger,
	DropdownMenuContent,
	DropdownMenuItem,
} from "@/components/ui/dropdown-menu";
import { InlineLink } from "@/components/ui/inline-link";
import { Pagination } from "@/components/ui/pagination";
import { formatDate, formatTime } from "@/lib/dates";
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
			<ul className="divide-y">
				{state.items.map((item) => (
					<li key={item.id}>
						<FeedbackRow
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

interface FeedbackRowProps {
	item: FeedbackItem;
	pending: boolean;
	filing: boolean;
	onTriage: (item: FeedbackItem, resolved: boolean) => void;
	onFile: (item: FeedbackItem) => void;
}

function reportTime(date: Date) {
	return `${formatDate(date)}, ${formatTime(date)}`;
}

function FeedbackRow({ item, pending, filing, onTriage, onFile }: FeedbackRowProps) {
	const headingId = useId();
	const kind = definitionFor(FEEDBACK_KIND_DEFS, item.kind);
	const resolved = item.resolvedAt !== undefined;
	const visibility = definitionFor(REPORT_VISIBILITY_DEFS, item.visibility);
	let triageLabel = resolved ? "Reopen" : "Mark resolved";
	if (pending) {
		triageLabel = "Saving…";
	}
	const [open, setOpen] = useState(false);
	const reporter = item.account?.displayName ?? "Reporter unavailable";
	return (
		<article aria-labelledby={headingId} className="@container min-w-0 text-sm">
			<Collapsible open={open} onOpenChange={setOpen}>
				<div className="flex items-start gap-2">
					<CollapsibleTrigger
						aria-label="Report details"
						aria-describedby={headingId}
						className="group flex min-w-0 flex-1 items-start gap-2 rounded-md py-3 text-start hover:bg-muted/40 focus-visible:outline-2 focus-visible:outline-ring"
					>
						<ChevronRight
							className="mt-0.5 size-4 shrink-0 text-muted-foreground group-data-open:rotate-90"
							aria-hidden
						/>
						<span className="grid min-w-0 flex-1 grid-cols-[minmax(0,1fr)_auto] items-start gap-x-4 gap-y-1 @3xl:grid-cols-[7rem_minmax(0,1fr)_10rem_8rem]">
							<span id={headingId} className="inline-flex items-center gap-2 font-medium">
								<kind.icon className="size-4" aria-hidden />
								{kind.label}
								<span className="sr-only"> from {reporter}</span>
							</span>
							<span
								className={
									open
										? "col-span-full min-w-0 wrap-anywhere whitespace-pre-wrap @3xl:col-span-1"
										: "col-span-full line-clamp-2 min-w-0 wrap-anywhere @3xl:col-span-1"
								}
							>
								{item.message}
							</span>
							<span className="col-span-full flex min-w-0 flex-wrap gap-x-2 wrap-anywhere @3xl:col-span-1 @3xl:block">
								<span>{reporter}</span>
								<span className="block text-muted-foreground">
									{item.workspace?.displayName ?? "No workspace"}
								</span>
							</span>
							<span className="col-start-2 row-start-1 text-end text-xs text-muted-foreground @3xl:col-start-4">
								{!open && <RelativeTime value={item.createdAt} />}
								{!open &&
									(resolved ? (
										<span className="block">Resolved</span>
									) : (
										item.state !== "SAVED_FOR_ADMINS" && (
											<span className="block">
												{definitionFor(REPORT_STATE_DEFS, item.state).label}
											</span>
										)
									))}
							</span>
						</span>
					</CollapsibleTrigger>
					{item.canTriage && (
						<DropdownMenu>
							<DropdownMenuTrigger
								render={
									<Button
										variant="quiet"
										size="icon-sm"
										className="mt-1.5"
										aria-label={`Actions for ${reporter}’s report`}
									/>
								}
							>
								<MoreHorizontal aria-hidden />
							</DropdownMenuTrigger>
							<DropdownMenuContent align="end">
								<DropdownMenuItem
									disabled={pending || filing}
									onSelect={() => onTriage(item, !resolved)}
								>
									{triageLabel}
								</DropdownMenuItem>
							</DropdownMenuContent>
						</DropdownMenu>
					)}
				</div>
				<CollapsibleContent>
					<div className="ms-6 grid min-w-0 gap-3 pb-5 wrap-anywhere">
						<div className="flex flex-wrap items-center gap-2">
							{hasText(item.account?.email) && (
								<InlineLink href={`mailto:${item.account.email}`}>{item.account.email}</InlineLink>
							)}
							<ReportStatusLine report={item} sentAt={reportTime(item.createdAt)} />
						</div>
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
							<p className="text-muted-foreground">
								{reasonSentence(item.reason, item.allowPublic)}
							</p>
						)}
						{hasText(item.issueTitle) && hasText(item.issueText) && (
							<FiledIssue title={item.issueTitle} text={item.issueText} />
						)}
						<div className="flex flex-wrap items-center gap-2">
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
								{item.resolvedAt && (
									<span className="wrap-anywhere text-muted-foreground">
										Resolved by {item.resolvedBy?.displayName ?? "a deleted account"}{" "}
										{reportTime(item.resolvedAt)}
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
													The text leaves this instance, and the sender’s name stays here. You
													cannot take this back.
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
						</div>
						<ReportDetails item={item} />
					</div>
				</CollapsibleContent>
			</Collapsible>
		</article>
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

const STATUS_OPTIONS: { value: FeedbackStatusFilter; label: string }[] = [
	{ value: "OPEN", label: "Needs you" },
	{ value: "IN_FLIGHT", label: "On its way" },
	{ value: "ON_GITHUB", label: "On GitHub" },
	{ value: "RESOLVED", label: "Closed" },
	{ value: "ALL", label: "All" },
];

export function FeedbackReports({
	status,
	total,
	onChange,
	showActions = false,
	emailUnavailable,
	children,
}: {
	status: FeedbackStatusFilter;
	total?: number;
	onChange: (next: FeedbackStatusFilter) => void;
	showActions?: boolean;
	emailUnavailable?: boolean;
	children: ReactNode;
}) {
	return (
		<Section
			id={showActions ? undefined : "feedback-needs-action"}
			title="Reports"
			description={
				emailUnavailable === true
					? "Email is unavailable. The account button shows how many reports are waiting. Resolving a report does not notify the sender."
					: "Resolving a report does not notify the sender."
			}
		>
			<div className="flex flex-wrap items-center justify-between gap-3">
				<FilterToggle label="Show" options={STATUS_OPTIONS} value={status} onChange={onChange} />
				<ResultCount
					total={total}
					noun={
						status === "OPEN"
							? ["report waiting", "reports waiting"]
							: ["piece of feedback", "pieces of feedback"]
					}
				/>
			</div>

			{children}
		</Section>
	);
}
