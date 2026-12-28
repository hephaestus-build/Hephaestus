import { type ReactNode, useState } from "react";
import type { PanelState } from "@/lib/panel-state";

import { Section } from "@/components/patterns/page/Section";
import { Alert, AlertTitle, AlertAction } from "@/components/ui/alert";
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
import { Button } from "@/components/ui/button";
import { ItemGroup, Item, ItemTitle, ItemActions, ItemContent } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";

export interface LeavableWorkspace {
	slug: string;
	name: string;
}

export interface LeaveWorkspaceSectionProps {
	state: PanelState<{ workspaces: LeavableWorkspace[] }>;
	/** The workspace whose leave is under way. */
	leavingSlug?: string;
	/** Why the last leave failed, in the server's words. */
	leaveError?: string;
	/** Leaves the workspace. Resolves on success; rejects to keep the confirmation open. */
	onLeave: (slug: string) => Promise<void>;
	/** Clears the last failure when the confirmation closes. */
	onDismissError: () => void;
	activeWorkspaceActions?: { slug: string; content: ReactNode };
}

/** The workspaces the reader belongs to, each with a way to leave it. */
export function LeaveWorkspaceSection({
	state,
	leavingSlug,
	leaveError,
	onLeave,
	onDismissError,
	activeWorkspaceActions,
}: LeaveWorkspaceSectionProps) {
	const [confirming, setConfirming] = useState<LeavableWorkspace>();
	const leaving = confirming !== undefined && leavingSlug === confirming.slug;

	let body;
	if (state.status === "error") {
		body = (
			<Alert variant="destructive">
				<AlertTitle>We could not load your workspaces.</AlertTitle>
				<AlertAction>
					<Button variant="outline" size="sm" pending={state.pending} onClick={state.onRetry}>
						{state.pending ? "Retrying…" : "Retry"}
					</Button>
				</AlertAction>
			</Alert>
		);
	} else if (state.status === "loading") {
		body = <Skeleton className="h-16 w-full" />;
	} else if (state.workspaces.length === 0) {
		body = <p className="text-sm text-muted-foreground">You are not a member of a workspace.</p>;
	} else {
		body = (
			<ItemGroup variant="outline">
				{state.workspaces.map((workspace) => (
					<Item key={workspace.slug} role="listitem" variant="row">
						<ItemContent>
							<ItemTitle>{workspace.name}</ItemTitle>
							{workspace.slug === activeWorkspaceActions?.slug && activeWorkspaceActions.content}
						</ItemContent>
						<ItemActions>
							<Button
								variant="destructive-outline"
								size="sm"
								aria-label={`Leave ${workspace.name}`}
								data-agent-confirm={`Removes you from ${workspace.name} after you confirm.`}
								disabled={leavingSlug === workspace.slug}
								onClick={() => setConfirming(workspace)}
							>
								Leave
							</Button>
						</ItemActions>
					</Item>
				))}
			</ItemGroup>
		);
	}

	return (
		<Section
			title="Workspaces"
			size="lg"
			aria-busy={state.status === "loading"}
			description="If you leave, you lose access and stop receiving practice feedback from that workspace. To rejoin, ask a workspace admin. Syncing with GitHub or GitLab will not add you back."
		>
			{body}

			<AlertDialog
				open={confirming !== undefined}
				onOpenChange={(open) => {
					// A leave under way finishes in this confirmation, whose outcome it then shows.
					if (!open && !leaving) {
						setConfirming(undefined);
						onDismissError();
					}
				}}
			>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>Leave {confirming?.name}?</AlertDialogTitle>
						<AlertDialogDescription>
							You lose access to the workspace and stop getting its practice feedback. Your history
							there stays recorded. To come back, ask a workspace admin to add you back.
						</AlertDialogDescription>
					</AlertDialogHeader>
					{leaveError !== undefined && (
						<Alert variant="destructive">
							<AlertTitle>{leaveError}</AlertTitle>
						</Alert>
					)}
					<AlertDialogFooter>
						<AlertDialogCancel disabled={leaving}>Cancel</AlertDialogCancel>
						<AlertDialogAction
							variant="destructive"
							pending={leaving}
							onClick={() => {
								if (confirming === undefined) {
									return;
								}
								onLeave(confirming.slug)
									.then(() => setConfirming(undefined))
									// The failure shows in the open confirmation, so the reader can read it or try again.
									.catch(() => undefined);
							}}
						>
							{leaving ? "Leaving…" : "Leave workspace"}
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
		</Section>
	);
}
