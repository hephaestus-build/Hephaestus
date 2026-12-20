import { CirclePause } from "lucide-react";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardFooter, CardHeader, CardTitle } from "@/components/ui/card";

export interface SuspendedWorkspaceCardProps {
	workspaceName: string;
	/** GitHub can suspend the app independently of an admin. */
	github: boolean;
	resuming: boolean;
	/** Why the last resume failed, in the server's words. */
	resumeError?: string;
	onResume: () => void;
}

/**
 * The settings of a suspended workspace. A workspace admin and an instance admin both reach it, so it
 * names no scope.
 */
export function SuspendedWorkspaceCard({
	workspaceName,
	github,
	resuming,
	resumeError,
	onResume,
}: SuspendedWorkspaceCardProps) {
	return (
		<Card className="max-w-4xl">
			<CardHeader>
				<CardTitle className="flex items-center gap-2">
					<CirclePause className="size-5 text-muted-foreground" aria-hidden />
					{workspaceName} is suspended
				</CardTitle>
			</CardHeader>
			<CardContent className="space-y-3">
				<div className="space-y-2 text-sm leading-relaxed text-muted-foreground">
					<p>
						While it is suspended, it syncs nothing, runs no practice reviews, and sends no
						feedback. Its members cannot open it. Its data stays.
					</p>
					{github && (
						<p>
							If GitHub suspended the Hephaestus app, unsuspend it in GitHub first. If an admin also
							suspended the workspace, resume it here.
						</p>
					)}
				</div>
				{resumeError !== undefined && (
					<Alert variant="destructive">
						<AlertTitle>We could not resume the workspace</AlertTitle>
						<AlertDescription>{resumeError}</AlertDescription>
					</Alert>
				)}
			</CardContent>
			<CardFooter>
				<Button onClick={onResume} pending={resuming}>
					{resuming ? "Resuming…" : "Resume workspace"}
				</Button>
			</CardFooter>
		</Card>
	);
}
