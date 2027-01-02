import { Link } from "@tanstack/react-router";
import { TriangleAlert } from "lucide-react";
import { useState } from "react";

import {
	ConfirmAccessDialog,
	type ConfirmAccessDialogProps,
} from "@/components/patterns/access/ConfirmAccessDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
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
import { SETTINGS } from "@/domain/navigation/settings-pages";
import type { PanelState } from "@/lib/panel-state";

import { SettingsRow } from "@/modules/platform/navigation/shared/SettingsGroup";

const DELETE_CONFIRM_PHRASE = "delete my account";

/** A workspace that nobody else who can sign in owns. */
export interface SolelyOwnedWorkspace {
	slug: string;
	name: string;
	/** Its Members page opens, so the reader can make another member an owner there. */
	membersOpen: boolean;
}

export interface DeleteAccountSettingProps {
	/** The signed-in account is known, so the server can confirm whose account to delete. */
	available: boolean;
	deleting: boolean;
	/** The confirmation names them and offers a handover. No state of this check holds the deletion back. */
	solelyOwned: PanelState<{ items: SolelyOwnedWorkspace[] }> | { status: "suspended" };
	onDelete: () => void;
	/** Shown when the server asks for a recent sign-in before it deletes the account. */
	confirmation: ConfirmAccessDialogProps;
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
function SolelyOwnedCheck({ solelyOwned }: Pick<DeleteAccountSettingProps, "solelyOwned">) {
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
				{solelyOwned.status === "suspended" && (
					<p className="text-sm text-muted-foreground">
						While the organization is suspended, you cannot transfer your workspaces to another
						owner.
					</p>
				)}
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
export function DeleteAccountSetting({
	available,
	deleting,
	solelyOwned,
	onDelete,
	confirmation,
}: DeleteAccountSettingProps) {
	const [open, setOpen] = useState(false);
	const [confirmText, setConfirmText] = useState("");
	const confirmed = confirmText.trim().toLowerCase() === DELETE_CONFIRM_PHRASE;

	const handleConfirm = () => {
		if (confirmed && available) {
			onDelete();
		}
	};

	return (
		<SettingsRow
			id="delete-account"
			label={SETTINGS["delete-account"].label}
			description={
				<>
					Erases your personal data for good and signs you out everywhere. Comments that Hephaestus
					posted on GitHub or GitLab stay until an administrator removes them.
				</>
			}
		>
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
							variant="destructive-outline"
							size="sm"
							pending={deleting}
							aria-label={deleting ? undefined : "Delete account"}
							data-agent-hidden
						>
							{deleting ? "Deleting…" : "Delete"}
						</Button>
					}
				/>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>Delete your account?</AlertDialogTitle>
						<AlertDialogDescription>
							This signs you out on all devices and starts the permanent deletion of your account.
							Nobody can undo this. To confirm, enter{" "}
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
		</SettingsRow>
	);
}
