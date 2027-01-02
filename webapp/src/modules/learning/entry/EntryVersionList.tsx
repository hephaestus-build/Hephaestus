import { type RefObject, useRef } from "react";
import type { LearningVersion, LearningVersionText } from "@/api/types.gen";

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
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import { EntryPageMarkdown } from "./EntryPageMarkdown";

import { EntryFacts } from "./EntryFacts";

export interface EntryVersionListProps {
	/** Newest first. An entry that was never published has none, and the section does not show. */
	state: PanelState<{ versions: readonly LearningVersion[] }>;
	/**
	 * The version whose whole text is open, with that text as the route read it. The list has the
	 * name and the summary of each version, and one page is read when the admin opens it.
	 */
	reading: { number: number; text: PanelState<{ version: LearningVersionText }> } | null;
	onRead: (number: number) => void;
	onCloseReading: () => void;
	/** The version that is on its way to being the one in use. */
	pendingNumber: number | null;
	/** Another write of this entry runs. */
	disabled: boolean;
	/** Runs at once: the version that was in use stays in the list. */
	onUse: (version: LearningVersion) => void;
}

/**
 * Each published text of an entry. Members see the version in use. An admin reads
 * an earlier text and brings it back.
 */
export function EntryVersionList({
	state,
	reading,
	onRead,
	onCloseReading,
	pendingNumber,
	disabled,
	onUse,
}: EntryVersionListProps) {
	const heading = useRef<HTMLHeadingElement>(null);
	if (state.status === "ready" && state.versions.length === 0) {
		return null;
	}
	return (
		<Section
			level={2}
			headingRef={heading}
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
								<Collapsible
									open={reading?.number === version.number}
									onOpenChange={(open) => {
										if (open) {
											onRead(version.number);
										} else {
											onCloseReading();
										}
									}}
								>
									<CollapsibleSummary>Text of version {version.number}</CollapsibleSummary>
									<CollapsibleContent className="space-y-2 pt-2">
										<p className="font-medium wrap-anywhere">{version.name}</p>
										{hasText(version.summary) && (
											<p className="max-w-2xl text-sm wrap-anywhere text-muted-foreground">
												{version.summary}
											</p>
										)}
										{reading?.number === version.number && (
											<VersionPage number={version.number} text={reading.text} />
										)}
									</CollapsibleContent>
								</Collapsible>
							</ItemContent>
							{!version.current && (
								<ItemActions>
									<UseVersionButton
										number={version.number}
										heading={heading}
										pending={pendingNumber === version.number}
										disabled={disabled || pendingNumber !== null}
										onUse={() => onUse(version)}
									/>
								</ItemActions>
							)}
						</Item>
					))}
				</ItemGroup>
			)}
		</Section>
	);
}

function VersionPage({
	number,
	text,
}: {
	number: number;
	text: NonNullable<EntryVersionListProps["reading"]>["text"];
}) {
	if (text.status === "loading") {
		return (
			<LoadingRegion role="region" label={`Loading the page of version ${number}`}>
				<Skeleton className="h-32 w-full" />
			</LoadingRegion>
		);
	}
	if (text.status === "error") {
		return (
			<QueryErrorAlert
				title={`We could not load the page of version ${number}`}
				error={text.error}
				pending={text.pending}
				onRetry={text.onRetry}
			/>
		);
	}
	const { version } = text;
	return (
		<>
			<EntryFacts text={version} />
			{hasText(version.page) && (
				<EntryPageMarkdown page={version.page} pictures={version.pictures} headingLevel={3} />
			)}
			{!hasText(version.page) && (version.source === null || version.source === "PAGE") && (
				<p className="text-sm text-muted-foreground">This version has no page.</p>
			)}
		</>
	);
}

function UseVersionButton({
	number,
	heading,
	pending,
	disabled,
	onUse,
}: {
	number: number;
	/** The button goes when its version is in use. The heading of the list takes the focus then. */
	heading: RefObject<HTMLElement | null>;
	pending: boolean;
	disabled: boolean;
	onUse: () => void;
}) {
	const keepFocusOnList = useFocusOnLeave(heading);
	return (
		<Button
			ref={keepFocusOnList}
			variant="outline"
			size="sm"
			pending={pending}
			disabled={disabled}
			data-agent-confirm={`Show version ${number} to members.`}
			onClick={onUse}
		>
			Use this version
			<span className="sr-only"> {number}</span>
		</Button>
	);
}
