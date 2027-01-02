import { useRef } from "react";
import type { IntegrationCatalogEntry } from "@/api/types.gen";
import { Button } from "@/components/ui/button";

import { Section } from "@/components/patterns/page/Section";
import { ItemReference } from "@/domain/items/ItemReference";
import { isAvailableReference, isVisibleReference } from "@/domain/navigation/reference-visibility";

import { SCM_CONNECTION_ID } from "@/modules/context/connections/WorkspaceRepositoryTokenSettings";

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
	const heading = useRef<HTMLHeadingElement>(null);
	return (
		<Section
			id={SCM_CONNECTION_ID}
			level={3}
			headingRef={heading}
			title="GitHub is disconnected"
			description={
				onReconnect === undefined ? (
					"This instance has no GitHub App that you can install. Ask your instance operator to set it up."
				) : (
					<>
						Install the Hephaestus app{" "}
						{hasAccount ? "on the GitHub account shown here" : "on GitHub"} again to reconnect this
						workspace. You must own the organization or account. Hephaestus then syncs the work
						again.
					</>
				)
			}
		>
			<ItemReference to={reference} level="placed" interactive={false} />
			{onReconnect !== undefined && (
				<div>
					<Button onClick={onReconnect} pending={pending}>
						{pending ? "Opening GitHub…" : "Reconnect GitHub"}
					</Button>
				</div>
			)}
		</Section>
	);
}
