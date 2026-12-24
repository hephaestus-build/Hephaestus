import { CirclePause, Trash2 } from "lucide-react";
import { useState } from "react";

import { ConfirmDialog } from "@/components/common/ConfirmDialog";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardFooter, CardHeader, CardTitle } from "@/components/ui/card";
import { formatDate } from "@/lib/dates";

export interface SuspendedWorkspaceCardProps {
	workspaceName: string;
	/** GitHub can suspend the app independently of an admin. */
	github: boolean;
	/** The GitHub App was uninstalled. Only a new installation on the same GitHub account reopens the workspace. */
	closed: boolean;
	/** An owner deleted the workspace, and Hephaestus is still finishing it. Nobody can stop that, so the card has no action. */
	deleting: boolean;
	resuming: boolean;
	/** Why the last resume failed, in the server's words. */
	resumeError?: string;
	onResume: () => void;
	/** When the closed workspace is erased, if an owner set the date. Every admin sees it. */
	eraseAfter?: Date;
	/** An owner's actions on the erasure date of a closed workspace. An admin who is not an owner gets none. */
	erasure?: {
		pending: boolean;
		/** Why the last change of the date failed, in the server's words. */
		error?: string;
		onSchedule: () => void;
		onCancel: () => void;
	};
}

/**
 * The settings of a suspended workspace. A workspace admin and an instance admin both reach it, so it
 * names no scope.
 */
export function SuspendedWorkspaceCard({
	workspaceName,
	github,
	closed,
	deleting,
	resuming,
	resumeError,
	onResume,
	eraseAfter,
	erasure,
}: SuspendedWorkspaceCardProps) {
	const [confirming, setConfirming] = useState<string | null>(null);
	if (deleting) {
		return (
			<Card className="max-w-4xl">
				<CardHeader>
					<CardTitle className="flex items-center gap-2">
						<Trash2 className="size-5 text-muted-foreground" aria-hidden />
						Hephaestus is deleting {workspaceName}
					</CardTitle>
				</CardHeader>
				<CardContent>
					<p className="text-sm leading-relaxed text-muted-foreground">
						An owner deleted this workspace. The deletion finishes by itself, and nobody can stop
						it. Until then, members cannot open the workspace.
					</p>
				</CardContent>
			</Card>
		);
	}
	return (
		<Card className="max-w-4xl">
			<CardHeader>
				<CardTitle className="flex items-center gap-2">
					<CirclePause className="size-5 text-muted-foreground" aria-hidden />
					{workspaceName} is {closed ? "closed" : "suspended"}
				</CardTitle>
			</CardHeader>
			<CardContent className="space-y-3">
				<div className="space-y-2 text-sm leading-relaxed text-muted-foreground">
					<p>
						While it is {closed ? "closed" : "suspended"}, it syncs nothing, runs no practice
						reviews, and sends no feedback. Its members cannot open it. Its data stays.
					</p>
					{closed && (
						<p>
							Someone uninstalled the Hephaestus app in GitHub. To reopen the workspace, install the
							app again on the same GitHub organization or personal account. This does not work if
							the person of a personal account left the workspace. It also does not work if the app
							on that account now belongs to another workspace. To remove its data, delete the
							workspace, or let an owner have it erased in 30 days.
						</p>
					)}
					{closed && eraseAfter !== undefined && (
						<p className="font-medium text-foreground">
							Hephaestus erases this workspace on or soon after {formatDate(eraseAfter)}, unless it
							reopens first.
						</p>
					)}
					{github && !closed && (
						<p>
							If GitHub suspended the Hephaestus app, unsuspend it in GitHub first. If an admin also
							suspended the workspace, resume it here.
						</p>
					)}
				</div>
				{erasure?.error !== undefined && (
					<Alert variant="destructive">
						<AlertTitle>We could not change the erasure date</AlertTitle>
						<AlertDescription>{erasure.error}</AlertDescription>
					</Alert>
				)}
				{resumeError !== undefined && (
					<Alert variant="destructive">
						<AlertTitle>We could not resume the workspace</AlertTitle>
						<AlertDescription>{resumeError}</AlertDescription>
					</Alert>
				)}
			</CardContent>
			{!closed && (
				<CardFooter>
					<Button onClick={onResume} pending={resuming}>
						{resuming ? "Resuming…" : "Resume workspace"}
					</Button>
				</CardFooter>
			)}
			{closed && erasure !== undefined && (
				<CardFooter>
					{eraseAfter === undefined ? (
						<Button
							variant="destructive-outline"
							pending={erasure.pending}
							onClick={() => setConfirming(workspaceName)}
						>
							Erase in 30 days
						</Button>
					) : (
						<Button variant="outline" pending={erasure.pending} onClick={erasure.onCancel}>
							Keep workspace
						</Button>
					)}
				</CardFooter>
			)}
			{erasure !== undefined && (
				<ConfirmDialog
					subject={confirming}
					title={(name) => `Erase ${name} in 30 days?`}
					description="Hephaestus then erases its memberships, settings, synced content, practice feedback, and conversations. Until that date, you can keep the workspace. Installing the app again on the same GitHub organization or personal account can also reopen it."
					confirmLabel="Erase in 30 days"
					onConfirm={erasure.onSchedule}
					onClose={() => setConfirming(null)}
				/>
			)}
		</Card>
	);
}
