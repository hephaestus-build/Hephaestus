import { Link } from "@tanstack/react-router";
import { MessageSquarePlus } from "lucide-react";
import { useId, useState } from "react";
import { definitionFor } from "@/components/patterns/status/status-def";

import type { EditProductFeedbackDraft, MyProductFeedback } from "@/api/types.gen";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { AlertDialog, AlertDialogTrigger } from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardFooter, CardHeader } from "@/components/ui/card";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { InlineLink } from "@/components/ui/inline-link";
import { Switch } from "@/components/ui/switch";
import { settingsLink } from "@/domain/navigation/settings-pages";
import { hasText } from "@/lib/text";
import { FEEDBACK_KIND_DEFS } from "./feedback-kind-defs";

import { DraftingProgress } from "./DraftingProgress";
import { FeedbackListSkeleton } from "./FeedbackListSkeleton";
import { FiledIssue } from "./FiledIssue";
import { ProductFeedbackDraftForm } from "./ProductFeedbackDraftForm";
import { PublicHoldNotice } from "./PublicHoldNotice";
import { REPORT_STATE_DEFS, REPORT_VISIBILITY_DEFS } from "./report-state-defs";
import { ReportStatusLine } from "./ReportStatusLine";
import {
	type ProductFeedbackAction,
	reasonSentence,
	removedLine,
	SHARING_COPY,
	SILENT_MODE_WAIT,
} from "./sharing-copy";

export type MyProductFeedbackListState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| { status: "ready"; reports: MyProductFeedback[] };

export interface MyProductFeedbackListProps {
	state: MyProductFeedbackListState;
	/** The change in flight for each report, by id. */
	pending: Readonly<Record<string, ProductFeedbackAction>>;
	onKeepPrivate: (report: MyProductFeedback) => void;
	/** Resolves to whether the server took the edit. */
	onEdit: (report: MyProductFeedback, draft: EditProductFeedbackDraft) => Promise<boolean>;
	onMakePrivate: (report: MyProductFeedback) => void;
	onAllowPublicChange: (report: MyProductFeedback, allowPublic: boolean) => void;
}

/**
 * The person's own reports, newest first, as the server orders them. Each row offers only the
 * changes its flags allow, so every state keeps its reverse: held → Keep private or Edit, public →
 * Make private, private → Allow a public issue and back.
 */
export function MyProductFeedbackList({ state, pending, ...actions }: MyProductFeedbackListProps) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load your reports"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.status === "loading") {
		return <FeedbackListSkeleton />;
	}
	if (state.reports.length === 0) {
		return (
			<EmptyState
				icon={<MessageSquarePlus />}
				title="No reports yet"
				description="To report a problem or suggest a change, choose Send feedback in your account menu. Track your reports here."
			/>
		);
	}
	return (
		<div className="flex flex-col gap-4">
			{state.reports.some((report) => report.canAllowPublic) && (
				<p className="max-w-prose text-sm text-muted-foreground">
					Allow a public issue on a private report lets the Hephaestus maintainers publish it on
					GitHub. {SHARING_COPY.detail} Change your default in{" "}
					<InlineLink
						render={<Link {...settingsLink("privacy", "product-feedback")} />}
						tone="prose"
					>
						your settings
					</InlineLink>
					.
				</p>
			)}
			<ul className="flex flex-col gap-3">
				{state.reports.map((report) => (
					<li key={report.id}>
						<MyProductFeedbackRow report={report} pending={pending[report.id]} {...actions} />
					</li>
				))}
			</ul>
		</div>
	);
}

interface RowProps extends Omit<MyProductFeedbackListProps, "state" | "pending"> {
	report: MyProductFeedback;
	pending: ProductFeedbackAction | undefined;
}

function MyProductFeedbackRow({
	report,
	pending,
	onKeepPrivate,
	onEdit,
	onMakePrivate,
	onAllowPublicChange,
}: RowProps) {
	const id = useId();
	const [editing, setEditing] = useState(false);
	const kind = definitionFor(FEEDBACK_KIND_DEFS, report.kind);
	const visibility = definitionFor(REPORT_VISIBILITY_DEFS, report.visibility);
	const busy = pending !== undefined;
	const draft =
		report.canEdit && hasText(report.draftTitle)
			? { title: report.draftTitle, description: report.draftDescription ?? "" }
			: undefined;
	const where = issueLine(report);
	return (
		<Card>
			<CardHeader className="flex flex-wrap items-center gap-x-3 gap-y-1">
				{report.kind !== "FEEDBACK" && <StatusBadge def={kind} />}
				<StatusBadge def={definitionFor(REPORT_STATE_DEFS, report.state)} />
				<StatusBadge def={visibility} />
				<ReportStatusLine report={report} />
			</CardHeader>
			<CardContent className="flex flex-col gap-2">
				<p id={`${id}-message`} className="break-words whitespace-pre-wrap">
					{report.message}
				</p>
				{where !== undefined && <p className="text-muted-foreground">{where}</p>}
				{hasText(report.issueTitle) && hasText(report.issueText) && (
					<FiledIssue title={report.issueTitle} text={report.issueText} />
				)}
				{report.state === "DRAFTING" && (
					<DraftingProgress
						since={report.draftingSince}
						deadline={report.draftDeadline}
						waitingForModel={report.waitingForModel}
						wantsPublic={report.allowPublic}
						reader="reporter"
					/>
				)}
				{report.heldBySilentMode ? (
					<p className="text-muted-foreground">{SILENT_MODE_WAIT}</p>
				) : (
					<PublicHoldNotice
						state={report.state}
						filedAfter={report.filedAfter}
						wantsPublic={report.canKeepPrivate}
						reader="reporter"
					/>
				)}
				{hasText(report.reason) && (
					<p className="text-muted-foreground">
						{reasonSentence(report.reason, report.allowPublic)}
					</p>
				)}
				{hasText(report.removed) && (
					<p className="text-muted-foreground">{removedLine(report.removed)}</p>
				)}
				{report.canAllowPublic && (
					<Field orientation="horizontal" className="w-auto">
						<Switch
							id={`${id}-allow-public`}
							size="sm"
							checked={report.allowPublic}
							readOnly={busy}
							aria-describedby={`${id}-message`}
							data-agent-hidden
							data-agent-confirm="Allows or stops a public GitHub issue for this report."
							// The switch shows the saved value, so it refuses the change and asks for it instead.
							onCheckedChange={(next, details) => {
								details.cancel();
								onAllowPublicChange(report, next);
							}}
						/>
						<FieldContent>
							<FieldLabel>Allow a public issue</FieldLabel>
							<FieldDescription>
								Hephaestus maintainers can publish this report as a public GitHub issue. Turning
								this on also selects public issues by default for new reports. Turning it off
								affects only this report.
							</FieldDescription>
						</FieldContent>
					</Field>
				)}
				{editing && draft !== undefined && (
					<ProductFeedbackDraftForm
						key={report.id}
						draft={draft}
						pending={pending === "edit"}
						onSave={async (next) => onEdit(report, next)}
						onCancel={() => setEditing(false)}
					/>
				)}
			</CardContent>
			{!editing && (report.canKeepPrivate || draft !== undefined || report.canMakePrivate) && (
				<CardFooter className="flex flex-wrap items-center gap-2">
					{report.canKeepPrivate && (
						<Button
							pending={pending === "keep-private"}
							type="button"
							variant="outline"
							size="sm"
							disabled={busy}
							aria-describedby={`${id}-message`}
							onClick={() => onKeepPrivate(report)}
						>
							{pending === "keep-private" ? "Keeping private…" : "Keep private"}
						</Button>
					)}
					{draft !== undefined && (
						<Button
							type="button"
							variant="outline"
							size="sm"
							disabled={busy}
							aria-describedby={`${id}-message`}
							onClick={() => setEditing(true)}
						>
							Edit
						</Button>
					)}
					{report.canMakePrivate && (
						<AlertDialog>
							<AlertDialogTrigger
								render={
									<Button
										pending={pending === "make-private"}
										type="button"
										variant="outline"
										size="sm"
										disabled={busy}
										aria-describedby={`${id}-message`}
									>
										{pending === "make-private" ? "Making private…" : "Make private"}
									</Button>
								}
							/>
							<ConfirmDialogContent
								title="Make this issue private?"
								description={SHARING_COPY.makePrivate}
								confirmVariant="default"
								confirmLabel="Make private"
								onConfirm={() => onMakePrivate(report)}
							/>
						</AlertDialog>
					)}
				</CardFooter>
			)}
		</Card>
	);
}

/** Where a report is that is not on GitHub: only what its state already shows. */
function issueLine(report: MyProductFeedback): string | undefined {
	if (report.state === "SAVED_FOR_ADMINS") {
		return "Your report is saved on this instance for its admins. They can move it to GitHub as a private issue.";
	}
	return undefined;
}
