import { Button } from "@/components/ui/button";
import { Card, CardDescription, CardFooter, CardHeader } from "@/components/ui/card";

import { WorkspaceIntegrationCardHeading } from "./WorkspaceIntegrationCardHeading";
import { SCM_CONNECTION_HEADING_ID } from "./WorkspaceScmTokenSettings";

export interface WorkspaceGitHubReconnectProps {
	/** The GitHub organization or person whose work this workspace reads. */
	account: string;
	/** Opens the installation of the GitHub App. Absent when this instance has no GitHub App to install. */
	onReconnect?: () => void;
	pending: boolean;
}

/** Where a workspace that used the GitHub App connects GitHub again after a disconnect. */
export function WorkspaceGitHubReconnect({
	account,
	onReconnect,
	pending,
}: WorkspaceGitHubReconnectProps) {
	return (
		<Card>
			<CardHeader>
				<WorkspaceIntegrationCardHeading id={SCM_CONNECTION_HEADING_ID} tabIndex={-1}>
					GitHub is disconnected
				</WorkspaceIntegrationCardHeading>
				<CardDescription>
					{onReconnect === undefined
						? "This instance has no GitHub App that you can install. Ask your instance operator to set it up."
						: `Install the Hephaestus app on the GitHub account ${account} again to reconnect this workspace. You must own this organization or account. Hephaestus then syncs the work again.`}
				</CardDescription>
			</CardHeader>
			{onReconnect !== undefined && (
				<CardFooter className="justify-end">
					<Button onClick={onReconnect} pending={pending}>
						{pending ? "Opening GitHub…" : "Reconnect GitHub"}
					</Button>
				</CardFooter>
			)}
		</Card>
	);
}
