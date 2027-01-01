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
	deletion: { status: "ready"; onConfirm: () => void } | { status: "pending" };
}

export function DeleteWorkspaceAlertDialog({
	open,
	onOpenChange,
	workspaceSlug,
	deletion,
}: DeleteWorkspaceAlertDialogProps) {
	const pending = deletion.status === "pending";
	const [confirmText, setConfirmText] = useState("");
	const [mismatch, setMismatch] = useState(false);
	const titleRef = useRef<HTMLHeadingElement>(null);

	function handleOpenChange(next: boolean) {
		if (pending && !next) {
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
		if (deletion.status === "pending") {
			return;
		}
		// A space copied along with the slug is not a different answer.
		if (confirmText.trim() !== workspaceSlug) {
			setMismatch(true);
			return;
		}
		deletion.onConfirm();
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
							<li>workspace, team, group, repository and project settings</li>
							<li>Hephaestus copies of synced integration content</li>
							<li>practice feedback and Hephaestus conversations</li>
							<li>locally stored integration and AI-provider credentials</li>
						</ul>
						<p>These survive:</p>
						<ul className="list-disc space-y-1 pl-5">
							<li>
								messages and comments Hephaestus posted to external providers, including GitHub,
								GitLab, and Slack
							</li>
							<li>
								GitHub access tokens, Outline API keys, and each GitLab access token that Hephaestus
								does not revoke, at their providers
							</li>
							<li>the Slack app installation</li>
							<li>security, audit, and accounting records for prior activity</li>
							<li>
								the name <span className="font-mono break-all">{workspaceSlug}</span>, which stays
								reserved so that no new workspace can ever use it
							</li>
						</ul>
						<p>
							Hephaestus revokes the GitLab access token only if it is a group or project access
							token that no other workspace uses. Everything else that uses a revoked token loses
							access. Revoke the other tokens and keys at their providers if you no longer need
							them.
						</p>
						<p>Hephaestus revokes the Slack bot token only when no other workspace uses it.</p>
					</div>
				</AlertDialogHeader>

				<form onSubmit={confirm} className="grid gap-4">
					<Field invalid={mismatch}>
						<FieldLabel>
							Enter <span className="font-mono font-medium break-all">{workspaceSlug}</span> to
							confirm
						</FieldLabel>
						<Input
							value={confirmText}
							disabled={pending}
							onChange={(e) => {
								setConfirmText(e.target.value);
								setMismatch(false);
							}}
							autoComplete="off"
							autoCapitalize="off"
							spellCheck={false}
						/>
						{mismatch && (
							<FieldError match>
								That does not match. Enter the workspace’s short name exactly.
							</FieldError>
						)}
					</Field>

					<AlertDialogFooter>
						<AlertDialogCancel disabled={pending}>Keep workspace</AlertDialogCancel>
						<AlertDialogAction pending={pending} type="submit" variant="destructive">
							{pending ? "Deleting…" : "Delete workspace"}
						</AlertDialogAction>
					</AlertDialogFooter>
				</form>
			</AlertDialogContent>
		</AlertDialog>
	);
}
