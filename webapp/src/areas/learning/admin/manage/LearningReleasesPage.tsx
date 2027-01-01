import { Inbox } from "lucide-react";
import { type ReactElement, type ReactNode, useId, useState } from "react";

import { EntryPageMarkdown } from "@/areas/learning/material/guidance/EntryPageMarkdown";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	Accordion,
	AccordionContent,
	AccordionItem,
	AccordionTrigger,
} from "@/components/ui/accordion";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";
import { andList, hasText } from "@/lib/text";

import { differingParts, entryTextDifference } from "./entry-text-difference";
import { EntryTextComparison } from "./EntryTextComparison";
import type { Release } from "./learning-api";
import { learningKindName } from "./learning-words";

export interface LearningReleasesPageProps {
	/** The way back to the list. */
	back: ReactNode;
	state: PanelState<{ releases: readonly Release[] }>;
	/** The release that is open first, such as the one whose "Compare" the admin pressed. */
	openKey?: string;
	/** The decision that is on its way. */
	pending: { key: string; decision: "TAKE" | "KEEP" } | null;
	/**
	 * The release whose decision the server refused, because our text or the new text changed since
	 * the page read them. The route reads the list again before it sets this.
	 */
	changedKey: string | null;
	/** A link without content to the Manage page of the entry. */
	entryLink: (release: Release) => ReactElement;
	/** Both decisions run at once: the text that loses stays as a version of the entry. */
	onTake: (release: Release) => void;
	onKeep: (release: Release) => void;
}

/**
 * Each new text of the catalog for a competency or a practice that the workspace took. An admin
 * compares it with the text of the workspace, then takes it as a whole or keeps ours.
 */
export function LearningReleasesPage({ back, state, ...rest }: LearningReleasesPageProps) {
	const headingId = useId();
	return (
		<PageLayout width="focused">
			<PageHeader
				back={back}
				title="New texts of the catalog"
				description="Compare each new text with ours. Take it as a whole, or keep ours."
				headingId={headingId}
			/>
			{state.status === "loading" && (
				<LoadingRegion role="region" label="Loading the new texts">
					<div className="space-y-2">
						<Skeleton className="h-72 w-full" />
						<Skeleton className="h-14 w-full" />
						<Skeleton className="h-14 w-full" />
					</div>
				</LoadingRegion>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load the new texts"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<ReleaseList releases={state.releases} headingId={headingId} {...rest} />
			)}
		</PageLayout>
	);
}

function ReleaseList({
	releases,
	headingId,
	openKey,
	pending,
	changedKey,
	entryLink,
	onTake,
	onKeep,
}: Omit<LearningReleasesPageProps, "back" | "state"> & {
	releases: readonly Release[];
	headingId: string;
}) {
	const [chosen, setChosen] = useState(openKey);
	const [closed, setClosed] = useState(false);
	// A decided release leaves the list. The next one opens in its place.
	const open = releases.find((release) => release.key === chosen) ?? releases[0];
	const decidedElsewhere =
		changedKey !== null && releases.every((release) => release.key !== changedKey);
	return (
		<div className="space-y-4">
			<AlertRegion priority="assertive">
				{decidedElsewhere && (
					<Alert variant="warning">
						<AlertTitle>That text no longer waits for a decision</AlertTitle>
						<AlertDescription>
							Another admin decided, or the competency or practice is archived or deleted.
						</AlertDescription>
					</Alert>
				)}
			</AlertRegion>
			{open === undefined ? (
				<EmptyState
					icon={<Inbox />}
					title="No new texts"
					headingLevel={2}
					description="A new text of the catalog for a competency or a practice that you took shows here."
				/>
			) : (
				<Accordion
					value={closed ? [] : [open.key]}
					onValueChange={(keys) => {
						setClosed(keys.length === 0);
						setChosen(keys.at(-1) ?? chosen);
					}}
				>
					{releases.map((release) => (
						<AccordionItem key={release.key} value={release.key} variant="card">
							<AccordionTrigger headingLevel={2} className="px-4">
								<ReleaseTitle release={release} />
							</AccordionTrigger>
							<AccordionContent className="space-y-5 px-4">
								<ReleaseDecision
									release={release}
									headingId={headingId}
									pending={pending?.key === release.key ? pending.decision : null}
									disabled={pending !== null}
									changed={changedKey === release.key}
									entryLink={entryLink(release)}
									onTake={() => onTake(release)}
									onKeep={() => onKeep(release)}
								/>
							</AccordionContent>
						</AccordionItem>
					))}
				</Accordion>
			)}
		</div>
	);
}

function ReleaseTitle({ release }: { release: Release }) {
	const parts = differingParts(entryTextDifference(release.current, release.offered));
	return (
		<span className="flex min-w-0 flex-col gap-1">
			<span className="flex flex-wrap items-center gap-2">
				{release.current.name}
				{release.changedHere && <Badge variant="outline">Changed here</Badge>}
			</span>
			<span className="text-xs font-normal text-muted-foreground">
				{learningKindName(release.kind)} ·{" "}
				{parts.length === 0 ? "Same text as ours" : `New ${andList.format(parts)}`}
			</span>
		</span>
	);
}

function ReleaseDecision({
	release,
	headingId,
	pending,
	disabled,
	changed,
	entryLink,
	onTake,
	onKeep,
}: {
	release: Release;
	/** The release goes when its decision is made. The title of the page takes the focus then. */
	headingId: string;
	pending: "TAKE" | "KEEP" | null;
	disabled: boolean;
	changed: boolean;
	entryLink: ReactElement;
	onTake: () => void;
	onKeep: () => void;
}) {
	const keepFocusAfterTake = useFocusOnLeave(headingId);
	const keepFocusAfterKeep = useFocusOnLeave(headingId);
	const kind = learningKindName(release.kind).toLowerCase();
	return (
		<>
			<AlertRegion priority="assertive">
				{changed && (
					<Alert variant="warning">
						<AlertTitle>This text changed after you opened the page</AlertTitle>
						<AlertDescription>
							Nothing is decided. Compare again, then take the new text or keep ours.
						</AlertDescription>
					</Alert>
				)}
			</AlertRegion>
			{release.changedHere && (
				<Alert variant="warning">
					<AlertTitle>You changed this text here</AlertTitle>
					<AlertDescription>
						The new text replaces your changes if you take it. To keep parts of them, take the new
						text and then edit it.
					</AlertDescription>
				</Alert>
			)}
			<EntryTextComparison ours={release.current} offered={release.offered} />
			{hasText(release.offered.page) && (
				<Collapsible>
					<CollapsibleSummary>Read the new page</CollapsibleSummary>
					<CollapsibleContent className="pt-2">
						<EntryPageMarkdown
							page={release.offered.page}
							pictures={release.offered.pictures}
							headingLevel={3}
						/>
					</CollapsibleContent>
				</Collapsible>
			)}
			<div className="space-y-3 border-t pt-4">
				<div className="text-sm text-pretty text-muted-foreground">
					<p>
						The text that you do not choose stays as a version of the {kind}. “Use this version”
						brings it back.
					</p>
					{release.hasDraft && (
						<p>Your draft stays. If you publish it later, it replaces this text.</p>
					)}
				</div>
				<div className="flex flex-wrap items-center gap-2">
					<Button
						ref={keepFocusAfterTake}
						pending={pending === "TAKE"}
						disabled={disabled}
						data-agent-confirm={`Show the new text of “${release.current.name}” to members.`}
						onClick={onTake}
					>
						Take the new text
					</Button>
					<Button
						ref={keepFocusAfterKeep}
						variant="outline"
						pending={pending === "KEEP"}
						disabled={disabled}
						onClick={onKeep}
					>
						Keep ours
					</Button>
					<Button variant="ghost" render={entryLink}>
						Open the {kind}
					</Button>
				</div>
			</div>
		</>
	);
}
