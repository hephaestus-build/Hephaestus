import { Link } from "@tanstack/react-router";
import { TriangleAlert } from "lucide-react";
import { useState } from "react";

import {
	ConfirmAccessDialog,
	type ConfirmAccessDialogProps,
} from "@/areas/accounts/auth/ConfirmAccessDialog";
import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { RelativeTime } from "@/components/common/RelativeTime";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
	AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { hasText } from "@/lib/text";

const DELETE_CONFIRM_PHRASE = "delete my account";

/** Where the reader's data export stands. `stalled`: the server still works on it after three minutes. */
export type DataExportState = "idle" | "requesting" | "preparing" | "ready" | "stalled" | "failed";

/** Records that an instance admin delivered for the reader's access request. Only the reader downloads them. */
export interface DeliveredRecords {
	id: string;
	/** After this time the records can no longer be downloaded. */
	expiresAt: Date;
}

/** The reader's delivered records: none is the usual case, so loading shows nothing. */
export type DeliveredRecordsState =
	| { status: "loading" }
	| { status: "error"; onRetry: () => void }
	| { status: "ready"; items: DeliveredRecords[] };

/** A workspace that nobody else who can sign in owns. */
export interface SolelyOwnedWorkspace {
	slug: string;
	name: string;
	/** Its Members page opens, so the reader can make another member an owner there. */
	membersOpen: boolean;
}

export interface DangerZoneSectionProps {
	dataExport: {
		state: DataExportState;
		downloading: boolean;
		onRequest: () => void;
		onDownload: () => void;
		delivered: DeliveredRecordsState;
		/** The delivered records being downloaded now, if any. */
		downloadingDelivered?: string;
		onDownloadDelivered: (id: string) => void;
	};
	deletion: {
		/** The signed-in account is known, so the server can confirm whose account to delete. */
		available: boolean;
		deleting: boolean;
		/** The confirmation names them and offers a handover. No state of this check holds the deletion back. */
		solelyOwned: PanelState<{ items: SolelyOwnedWorkspace[] }>;
		onDelete: () => void;
		/** Shown when the server asks for a recent sign-in before it deletes the account. */
		confirmation: ConfirmAccessDialogProps;
	};
}

/**
 * Danger-zone settings: GDPR data export (Art. 20) and account deletion (Art. 17).
 */
export function DangerZoneSection({ dataExport, deletion }: DangerZoneSectionProps) {
	return (
		<section className="space-y-6" aria-labelledby="danger-zone-heading">
			<div className="space-y-1">
				<h2 id="danger-zone-heading" className="text-xl font-semibold">
					Danger zone
				</h2>
				<p className="text-sm text-muted-foreground">
					Export your data or permanently delete your account.
				</p>
			</div>

			<DataExportRow {...dataExport} />
			<DeliveredRecordsRow {...dataExport} />
			<DeleteAccountRow {...deletion} />
		</section>
	);
}

/** GDPR Art. 20 data export: request it, follow its preparation, then download it. */
function DataExportRow({
	state,
	downloading,
	onRequest,
	onDownload,
}: DangerZoneSectionProps["dataExport"]) {
	const isPreparing = state === "requesting" || state === "preparing";
	const isFailed = state === "failed" || state === "stalled";
	const statusText = {
		idle: "",
		requesting: "Requesting export…",
		preparing: "Preparing your export… This can take a moment.",
		ready: "Your export is ready to download.",
		stalled: "This is taking longer than expected. Try again.",
		failed: "We could not prepare your export. Try again.",
	}[state];
	let requestLabel = isFailed ? "Request export again" : "Request export";
	if (state === "requesting") {
		requestLabel = "Requesting…";
	} else if (state === "preparing") {
		requestLabel = "Preparing…";
	}

	return (
		<div className="flex items-start justify-between gap-6 py-2">
			<div className="flex-1 space-y-1">
				<h3 className="text-base font-medium">Export your data</h3>
				<p className="text-sm leading-relaxed text-muted-foreground">
					Download a copy of your personal data (GDPR Art. 20) as a JSON file.
				</p>
				{/* In the page before the request, so a screen reader announces each step of the export. */}
				<AlertRegion>
					{hasText(statusText) && <p className="text-sm text-muted-foreground">{statusText}</p>}
				</AlertRegion>
			</div>
			<div className="mt-1 flex shrink-0 gap-2">
				{state === "ready" ? (
					<Button pending={downloading} variant="outline" onClick={onDownload}>
						{downloading ? "Downloading…" : "Download"}
					</Button>
				) : (
					<Button
						pending={isPreparing}
						variant="outline"
						data-agent-confirm="Starts an export of your personal data, which you can then download."
						onClick={onRequest}
					>
						{requestLabel}
					</Button>
				)}
			</div>
		</div>
	);
}

/**
 * Records that an instance admin prepared for the reader's access request (GDPR Art. 15). Hephaestus reads them at the
 * download, so a record deleted since then is not in the file.
 */
function DeliveredRecordsRow({
	delivered,
	downloadingDelivered,
	onDownloadDelivered,
}: DangerZoneSectionProps["dataExport"]) {
	if (
		delivered.status === "loading" ||
		(delivered.status === "ready" && delivered.items.length === 0)
	) {
		return null;
	}
	return (
		<div className="space-y-2 py-2">
			<h3 className="text-base font-medium">Records for your access request</h3>
			{delivered.status === "error" ? (
				<div className="flex flex-wrap items-center justify-between gap-2">
					<p className="text-sm text-muted-foreground" role="alert">
						We could not check for records from your access request.
					</p>
					<Button variant="outline" size="sm" onClick={delivered.onRetry}>
						Try again
					</Button>
				</div>
			) : (
				<ul aria-label="Records for your access request" className="space-y-2">
					{delivered.items.map((records) => (
						<li key={records.id} className="flex flex-wrap items-center justify-between gap-2">
							<p className="text-sm leading-relaxed text-muted-foreground">
								Your instance admin prepared these records for your request. Only you can download
								them. They expire <RelativeTime value={records.expiresAt} upcoming />.
							</p>
							<Button
								pending={downloadingDelivered === records.id}
								variant="outline"
								size="sm"
								onClick={() => onDownloadDelivered(records.id)}
							>
								Download records
							</Button>
						</li>
					))}
				</ul>
			)}
		</div>
	);
}

/** What the deletion leaves behind in the workspaces that only the reader owns, and where to hand each over. */
function HandoverNotice({ workspaces }: { workspaces: SolelyOwnedWorkspace[] }) {
	return (
		<Alert variant="warning">
			<TriangleAlert aria-hidden />
			<AlertTitle>
				{workspaces.length === 1
					? "You are the only owner of a workspace"
					: `You are the only owner of ${workspaces.length} workspaces`}
			</AlertTitle>
			<AlertDescription>
				<p>
					{workspaces.length === 1
						? "After the deletion, nobody can delete it or change who owns it until an instance admin appoints an owner."
						: "After the deletion, nobody can delete them or change who owns them until an instance admin appoints owners."}{" "}
					To hand over an active workspace yourself, first make another member who has signed in an
					owner.
				</p>
				<ul aria-label="Workspaces that only you own" className="list-disc pl-4">
					{workspaces.map((workspace) => (
						<li key={workspace.slug}>
							{workspace.membersOpen ? (
								<Link
									to="/w/$workspaceSlug/admin/members"
									params={{ workspaceSlug: workspace.slug }}
								>
									Members of {workspace.name}
								</Link>
							) : (
								`${workspace.name} (suspended)`
							)}
						</li>
					))}
				</ul>
			</AlertDescription>
		</Alert>
	);
}

/** An unfinished or failed check says so: without it, the reader would take it for "you own nothing alone". */
function SolelyOwnedCheck({
	solelyOwned,
}: Pick<DangerZoneSectionProps["deletion"], "solelyOwned">) {
	return (
		<>
			{solelyOwned.status === "error" && (
				<QueryErrorAlert
					title="We could not check which workspaces only you own"
					error={solelyOwned.error}
					onRetry={solelyOwned.onRetry}
					pending={solelyOwned.pending}
				/>
			)}
			<AlertRegion>
				{solelyOwned.status === "loading" && (
					<p className="text-sm text-muted-foreground">Checking which workspaces only you own…</p>
				)}
				{solelyOwned.status === "ready" && solelyOwned.items.length > 0 && (
					<HandoverNotice workspaces={solelyOwned.items} />
				)}
			</AlertRegion>
		</>
	);
}

/**
 * GDPR Art. 17 account deletion. Requires typing a confirmation phrase before the
 * destructive action enables.
 */
function DeleteAccountRow({
	available,
	deleting,
	solelyOwned,
	onDelete,
	confirmation,
}: DangerZoneSectionProps["deletion"]) {
	const [open, setOpen] = useState(false);
	const [confirmText, setConfirmText] = useState("");
	const confirmed = confirmText.trim().toLowerCase() === DELETE_CONFIRM_PHRASE;

	const handleConfirm = () => {
		if (confirmed && available) {
			onDelete();
		}
	};

	return (
		<div className="flex items-start justify-between gap-6 py-2">
			<div className="flex-1 space-y-1">
				<h3 className="text-base font-medium">Delete account</h3>
				<p className="text-sm leading-relaxed text-muted-foreground">
					Permanently delete your account and erase your personal data (GDPR Art. 17). Hephaestus
					signs you out on all devices and deletes the account at once. Nobody can recover it. If
					Hephaestus posted feedback for you on GitHub or GitLab, erasure finishes after your
					instance operator removes those comments.
				</p>
			</div>
			<AlertDialog
				// The sign-in request replaces the confirmation while it is open.
				open={open && !confirmation.open}
				onOpenChange={(next) => {
					setOpen(next);
					if (!next) {
						setConfirmText("");
					}
				}}
			>
				<AlertDialogTrigger
					render={
						<Button
							variant="destructive"
							pending={deleting}
							className="mt-1 shrink-0"
							data-agent-hidden
						>
							{deleting ? "Deleting…" : "Delete account"}
						</Button>
					}
				/>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>Delete your account?</AlertDialogTitle>
						<AlertDialogDescription>
							This signs you out on all devices and permanently deletes your account at once. Nobody
							can undo this. To confirm, enter{" "}
							<span className="font-medium text-foreground">{DELETE_CONFIRM_PHRASE}</span> below.
						</AlertDialogDescription>
					</AlertDialogHeader>
					<SolelyOwnedCheck solelyOwned={solelyOwned} />
					<div className="space-y-2">
						<Label htmlFor="delete-confirm">Confirmation phrase</Label>
						<Input
							id="delete-confirm"
							value={confirmText}
							onChange={(event) => setConfirmText(event.target.value)}
							placeholder={DELETE_CONFIRM_PHRASE}
							autoComplete="off"
							aria-describedby="delete-confirm-help"
						/>
						<p id="delete-confirm-help" className="text-xs text-muted-foreground">
							Enter the phrase exactly to enable deletion.
						</p>
					</div>
					<AlertDialogFooter>
						<AlertDialogCancel>Cancel</AlertDialogCancel>
						{/* Pending, not disabled, while the deletion runs: it keeps the reader's focus. */}
						<AlertDialogAction
							onClick={handleConfirm}
							disabled={!confirmed || !available}
							pending={deleting}
							variant="destructive"
						>
							{deleting ? "Deleting…" : "Delete account"}
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
			<ConfirmAccessDialog {...confirmation} />
		</div>
	);
}
