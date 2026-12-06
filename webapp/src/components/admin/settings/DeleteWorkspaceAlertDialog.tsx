import { type SubmitEvent, useRef, useState } from "react";

import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";

export interface DeleteWorkspaceAlertDialogProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	workspaceSlug: string;
	isDeleting: boolean;
	onConfirm: () => void;
}

export function DeleteWorkspaceAlertDialog({
	open,
	onOpenChange,
	workspaceSlug,
	isDeleting,
	onConfirm,
}: DeleteWorkspaceAlertDialogProps) {
	const [confirmText, setConfirmText] = useState("");
	const [mismatch, setMismatch] = useState(false);
	const titleRef = useRef<HTMLHeadingElement>(null);

	function handleOpenChange(next: boolean) {
		if (isDeleting && !next) {
			return;
		}
		if (!next) {
			setConfirmText("");
			setMismatch(false);
		}
		onOpenChange(next);
	}

	function confirm(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		// A space copied along with the slug is not a different answer.
		if (confirmText.trim() !== workspaceSlug) {
			setMismatch(true);
			return;
		}
		onConfirm();
	}

	return (
		<AlertDialog open={open} onOpenChange={handleOpenChange}>
			<AlertDialogContent initialFocus={() => titleRef.current}>
				<AlertDialogHeader>
					<AlertDialogTitle ref={titleRef} tabIndex={-1}>
						Permanently delete <span className="font-mono break-all">{workspaceSlug}</span>?
					</AlertDialogTitle>
					<AlertDialogDescription>You cannot undo this.</AlertDialogDescription>
					<div className="space-y-3 text-left text-sm text-muted-foreground">
						<p>Deleting the workspace permanently erases:</p>
						<ul className="list-disc space-y-1 pl-5">
							<li>memberships and access</li>
							<li>workspace, team, and repository settings</li>
							<li>Hephaestus copies of synced integration content</li>
							<li>practice feedback and Hephaestus conversations</li>
							<li>locally stored integration and AI-provider credentials</li>
						</ul>
						<p>
							Your own questions to Hephaestus stay in your account, where you can delete them.
						</p>
						<p>These survive:</p>
						<ul className="list-disc space-y-1 pl-5">
							<li>
								messages and comments Hephaestus posted to external providers, including GitHub,
								GitLab, and Slack
							</li>
							<li>GitHub, GitLab, and Outline access tokens at their providers</li>
							<li>the Slack app installation</li>
							<li>security, audit, and accounting records for prior activity</li>
							<li>
								the name <span className="font-mono break-all">{workspaceSlug}</span>, which stays
								reserved so that no new workspace can ever use it
							</li>
						</ul>
						<p>
							Revoke the access tokens at their providers if you no longer need them. Hephaestus
							revokes the Slack bot token only when no other workspace uses it.
						</p>
					</div>
				</AlertDialogHeader>

				<form onSubmit={confirm} className="grid gap-4">
					<Field data-invalid={mismatch}>
						<FieldLabel htmlFor="delete-workspace-confirm">
							Enter <span className="font-mono font-medium break-all">{workspaceSlug}</span> to
							confirm
						</FieldLabel>
						<Input
							id="delete-workspace-confirm"
							value={confirmText}
							disabled={isDeleting}
							onChange={(e) => {
								setConfirmText(e.target.value);
								setMismatch(false);
							}}
							autoComplete="off"
							autoCapitalize="off"
							spellCheck={false}
							aria-invalid={mismatch}
							aria-describedby={mismatch ? "delete-workspace-confirm-error" : undefined}
						/>
						{mismatch && (
							<FieldError id="delete-workspace-confirm-error">
								That does not match. Enter the workspace’s short name exactly.
							</FieldError>
						)}
					</Field>

					<AlertDialogFooter>
						<AlertDialogCancel disabled={isDeleting}>Keep workspace</AlertDialogCancel>
						<AlertDialogAction pending={isDeleting} type="submit" variant="destructive">
							{isDeleting ? "Deleting…" : "Delete workspace"}
						</AlertDialogAction>
					</AlertDialogFooter>
				</form>
			</AlertDialogContent>
		</AlertDialog>
	);
}
