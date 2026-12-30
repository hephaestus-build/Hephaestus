import type { IntegrationCatalogEntry } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import { Card, CardDescription, CardFooter, CardHeader, CardTitle } from "@/components/ui/card";
import { ItemReference } from "@/integrations/items/ItemReference";
import { isAvailableReference, isVisibleReference } from "@/lib/item-reference";

import { SCM_CONNECTION_HEADING_ID } from "./WorkspaceRepositoryTokenSettings";

export interface WorkspaceGitHubReconnectProps {
	reference: IntegrationCatalogEntry["reference"];
	/** Opens the installation of the GitHub App. Absent when this instance has no GitHub App to install. */
	onReconnect?: () => void;
	pending: boolean;
}

/** Where a workspace that used the GitHub App connects GitHub again after a disconnect. */
export function WorkspaceGitHubReconnect({
	reference,
	onReconnect,
	pending,
}: WorkspaceGitHubReconnectProps) {
	const hasAccount = isVisibleReference(reference) && isAvailableReference(reference.place);
	return (
		<Card>
			<CardHeader>
				<CardTitle
					id={SCM_CONNECTION_HEADING_ID}
					tabIndex={-1}
					render={<h2>GitHub is disconnected</h2>}
				/>
				<ItemReference to={reference} level="placed" interactive={false} />
				<CardDescription>
					{onReconnect === undefined ? (
						"This instance has no GitHub App that you can install. Ask your instance operator to set it up."
					) : (
						<>
							Install the Hephaestus app{" "}
							{hasAccount ? "on the GitHub account shown above" : "on GitHub"} again to reconnect
							this workspace. You must own the organization or account. Hephaestus then syncs the
							work again.
						</>
					)}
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
