import { EntryPageMarkdown } from "@/areas/learning/material/guidance/EntryPageMarkdown";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { accountName } from "@/domain/people/account-name";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import type { EntryVersion } from "./learning-api";

export interface EntryVersionListProps {
	/** Newest first. An entry that was never published has none, and the section does not show. */
	state: PanelState<{ versions: readonly EntryVersion[] }>;
	/** The version that is on its way to being the one in use. */
	pendingNumber: number | null;
	/** Another write of this entry runs. */
	disabled: boolean;
	/** Runs at once: the version that was in use stays in the list. */
	onUse: (version: EntryVersion) => void;
}

/**
 * Each published text of a competency or a practice. Members see the version in use. An admin reads
 * an earlier text and brings it back.
 */
export function EntryVersionList({ state, pendingNumber, disabled, onUse }: EntryVersionListProps) {
	if (state.status === "ready" && state.versions.length === 0) {
		return null;
	}
	return (
		<Section
			level={2}
			title="Versions"
			description="Each published text, newest first. Members see the version in use."
		>
			{state.status === "loading" && (
				<LoadingRegion role="region" label="Loading versions">
					<Skeleton className="h-14 w-full" />
				</LoadingRegion>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load the versions"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<ItemGroup role="list" variant="outline">
					{state.versions.map((version) => (
						<Item key={version.number} role="listitem" variant="row">
							<ItemContent>
								<ItemTitle>
									Version {version.number}
									{version.current && <Badge variant="outline">In use</Badge>}
								</ItemTitle>
								<ItemDescription>
									{version.fromCatalog ? "From the catalog, " : "Published "}
									<RelativeTime value={version.publishedAt} />
									{!version.fromCatalog &&
										version.createdBy !== null &&
										` by ${accountName(version.createdBy)}`}
								</ItemDescription>
								<Collapsible>
									<CollapsibleSummary>Text of version {version.number}</CollapsibleSummary>
									<CollapsibleContent className="space-y-2 pt-2">
										<p className="font-medium wrap-anywhere">{version.name}</p>
										{hasText(version.summary) && (
											<p className="max-w-2xl text-sm wrap-anywhere text-muted-foreground">
												{version.summary}
											</p>
										)}
										{hasText(version.page) && (
											<EntryPageMarkdown
												page={version.page}
												pictures={version.pictures}
												headingLevel={3}
											/>
										)}
									</CollapsibleContent>
								</Collapsible>
							</ItemContent>
							{!version.current && (
								<ItemActions>
									<Button
										variant="outline"
										size="sm"
										pending={pendingNumber === version.number}
										disabled={disabled || pendingNumber !== null}
										data-agent-confirm={`Show version ${version.number} to members.`}
										onClick={() => onUse(version)}
									>
										Use this version
										<span className="sr-only"> {version.number}</span>
									</Button>
								</ItemActions>
							)}
						</Item>
					))}
				</ItemGroup>
			)}
		</Section>
	);
}
