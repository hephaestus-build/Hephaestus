import type { ReactElement } from "react";

import { cn } from "cn";
import { InlineLink } from "@/components/common/InlineLink";
import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { RelativeTime } from "@/components/common/RelativeTime";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { Section } from "@/components/layout/Section";
import { StandardPageSurface } from "@/components/layout/StandardPageSurface";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Skeleton } from "@/components/ui/skeleton";

import { type SubmittedVersionData, submittedVersionTitle } from "./SubmittedVersions";
import { EVIDENCE_GONE } from "./team-threads";

/** One part of the captured work, such as a sticky note or a table cell, in the words that a review read. */
export interface CapturedElement {
	/** Unique in the version; see `capturedElementKey`. */
	key: string;
	text: string;
}

export type SubmittedVersionState = PanelState<{
	version: Omit<SubmittedVersionData, "versionId" | "review">;
	/** In the order in which a review reads them. None once the version has ended. */
	elements: readonly CapturedElement[];
}>;

export interface SubmittedVersionPageProps {
	state: SubmittedVersionState;
	/** The key of the element that a citation opens. */
	citedElement?: string;
	/** Opens the team's page. */
	teamLink: ReactElement;
}

function scrollToCited(element: HTMLElement | null) {
	element?.scrollIntoView({ block: "center" });
}

/** One submitted version as it was captured. It never changes, and it is read-only. */
export function SubmittedVersionPage({ state, citedElement, teamLink }: SubmittedVersionPageProps) {
	return (
		<StandardPageSurface>
			<PageLayout>
				<div className="flex flex-col gap-1">
					<PageHeader
						title={
							state.status === "ready" ? submittedVersionTitle(state.version) : "Submitted version"
						}
						description={<InlineLink render={teamLink}>Back to the team</InlineLink>}
					/>
					{/* Not the header's description: that is a paragraph, and the time's tooltip is not phrasing content. */}
					{state.status === "ready" && (
						<div className="text-sm text-muted-foreground">
							Submitted <RelativeTime value={state.version.submittedAt} />
						</div>
					)}
				</div>
				<VersionContent state={state} citedElement={citedElement} />
			</PageLayout>
		</StandardPageSurface>
	);
}

function VersionContent({
	state,
	citedElement,
}: Pick<SubmittedVersionPageProps, "state" | "citedElement">) {
	if (state.status === "loading") {
		return <Skeleton aria-hidden className="h-64 w-full" />;
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="This version could not load"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	const { version, elements } = state;
	if (!version.available) {
		return (
			<Alert>
				<AlertDescription>
					{EVIDENCE_GONE}. The content of this version is no longer shown.
				</AlertDescription>
			</Alert>
		);
	}
	const citedIsMissing =
		citedElement !== undefined && !elements.some(({ key }) => key === citedElement);
	return (
		<Section
			title="Captured content"
			description="The text that Hephaestus got with this version. Later changes to the work are not in it."
		>
			{citedIsMissing && (
				<Alert>
					<AlertDescription>We could not find the cited place in this version.</AlertDescription>
				</Alert>
			)}
			<ul aria-label="Captured content" className="divide-y rounded-lg border text-sm">
				{elements.map(({ key, text }) => {
					const cited = key === citedElement;
					return (
						<li
							key={key}
							ref={cited ? scrollToCited : undefined}
							className={cn("px-4 py-2", cited && "bg-muted")}
						>
							{cited && <p className="font-medium">Cited in a review</p>}
							<p dir="auto" className="break-words whitespace-pre-line">
								{text}
							</p>
						</li>
					);
				})}
			</ul>
		</Section>
	);
}
