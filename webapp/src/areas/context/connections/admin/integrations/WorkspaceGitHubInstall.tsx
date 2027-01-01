import type { ReactElement } from "react";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { LevelNotAvailable } from "@/components/patterns/status/LevelStates";
import { toolSource } from "@/domain/integrations/tools";
import type { LoadState } from "@/lib/panel-state";

const GitHubIcon = toolSource("GITHUB").mark;

export interface WorkspaceGitHubInstallProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** What the dialog adds, as its button on the list says it. */
	title: string;
	titleId?: string;
	workspaceName: string;
	/** Whether the workspace can still add an account. */
	setup: LoadState;
	/** False when the workspace can add no account, which the dialog then says. */
	available: boolean;
	pending: boolean;
	onInstall: () => void;
	/** Takes the place of the button while the server asks for a new sign-in. */
	confirmation?: ReactElement | null;
	/** What takes focus when the dialog closes. */
	finalFocus?: () => HTMLElement | null;
}

/** GitHub is installed at GitHub, so adding an account is one sentence and one button. */
export function WorkspaceGitHubInstall({
	open,
	onOpenChange,
	title,
	titleId,
	workspaceName,
	setup,
	available,
	pending,
	onInstall,
	confirmation,
	finalFocus,
}: WorkspaceGitHubInstallProps) {
	let body = <LevelNotAvailable what="connection" />;
	if (setup.status === "error") {
		body = <QueryErrorAlert title="Couldn’t load GitHub setup" {...setup} />;
	} else if (setup.status === "loading") {
		body = (
			<LoadingRegion label="Loading GitHub setup…">
				<div className="space-y-4">
					<Skeleton className="h-5 w-full" />
					<Skeleton className="h-5 w-2/3" />
					<Skeleton className="h-9 w-44 max-w-full" />
				</div>
			</LoadingRegion>
		);
	} else if (available) {
		body = (
			<>
				<p className="text-sm">
					Install the Hephaestus GitHub App on your personal account or an organization you own.
					Choose which repositories to share with{" "}
					<strong className="wrap-anywhere">{workspaceName}</strong>.
				</p>
				<Button className="self-start" onClick={onInstall} pending={pending}>
					{GitHubIcon && <GitHubIcon aria-hidden data-icon="inline-start" />}
					{pending ? "Opening GitHub…" : "Continue to GitHub"}
				</Button>
			</>
		);
		if (confirmation != null) {
			body = confirmation;
		}
	}

	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			<DialogContent finalFocus={finalFocus}>
				<DialogHeader>
					<DialogTitle id={titleId} tabIndex={-1}>
						{title}
					</DialogTitle>
				</DialogHeader>
				<div className="flex flex-col gap-4">{body}</div>
			</DialogContent>
		</Dialog>
	);
}
