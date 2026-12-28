import { keepFocus } from "@ui-sdk/core";
import type { ReactElement } from "react";

import { cn } from "cn";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { FOCUS_RING_INSET } from "@/components/ui/focus";
import { Skeleton } from "@/components/ui/skeleton";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

import { type SubmittedVersionData, submittedVersionTitle } from "./SubmittedVersions";
import { EVIDENCE_GONE } from "./team-threads";

/** One part of the captured work, such as a sticky note or a table cell, in the words that a review read. */
export interface CapturedElement {
	/** Unique in the version; see `capturedElementKey`. */
	key: string;
	text: string;
}

/** What the capture left out, by the kind of content that the server names. */
export interface LeftOutContent {
	code: string;
	count: number;
}

export type SubmittedVersionState = PanelState<{
	version: Omit<SubmittedVersionData, "versionId" | "review">;
	/** In the order in which a review reads them. None once the version has ended. */
	elements: readonly CapturedElement[];
	leftOut: readonly LeftOutContent[];
}>;

export interface SubmittedVersionPageProps {
	state: SubmittedVersionState;
	/** The key of the element that a citation opens. */
	citedElement?: string;
	/** Opens the team's page. */
	teamLink: ReactElement;
}

/** One and many of each kind. A newer server can name a kind that this build does not know. */
const LEFT_OUT: Readonly<Record<string, readonly [one: string, many: string]>> = {
	HIDDEN: ["hidden layer", "hidden layers"],
	EXCLUDED: [
		"item that was left out before submission",
		"items that were left out before submission",
	],
	IMAGE: ["image", "images"],
	MEDIA: ["video or GIF", "videos and GIFs"],
	EMBED: ["embed", "embeds"],
	WIDGET: ["widget", "widgets"],
	DRAWING: ["drawing", "drawings"],
	NOT_PLACED: ["note's place in a table", "notes' places in a table"],
	NOT_CAPTURED: ["item that Hephaestus cannot read", "items that Hephaestus cannot read"],
};

const LIST = new Intl.ListFormat("en", { type: "conjunction" });

function leftOutText(leftOut: readonly LeftOutContent[]): string {
	const counts = new Map<string, number>();
	for (const { code, count } of leftOut) {
		const kind = code in LEFT_OUT ? code : "OTHER";
		counts.set(kind, (counts.get(kind) ?? 0) + count);
	}
	return LIST.format(
		[...counts].map(([kind, count]) => {
			const [one, many] = LEFT_OUT[kind] ?? ["other item", "other items"];
			return `${formatNumber(count)} ${count === 1 ? one : many}`;
		}),
	);
}

function goToCited(element: HTMLElement | null) {
	if (element === null) {
		return;
	}
	// Instant, because focus follows at once: focus on a place that is still off screen starts a second scroll.
	element.scrollIntoView({ behavior: "instant", block: "center" });
	keepFocus(() => element);
}

/** One submitted version as it was captured. It never changes, and it is read-only. */
export function SubmittedVersionPage({ state, citedElement, teamLink }: SubmittedVersionPageProps) {
	return (
		<PageLayout>
			<PageHeader
				back={<PageBackLink render={teamLink}>Back to the team</PageBackLink>}
				title={
					state.status === "ready" ? submittedVersionTitle(state.version) : "Submitted version"
				}
				description={
					state.status === "ready" && (
						<>
							Submitted <RelativeTime value={state.version.submittedAt} />
						</>
					)
				}
			/>
			<VersionContent state={state} citedElement={citedElement} />
		</PageLayout>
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
	const { version, elements, leftOut } = state;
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
			description="This version preserves the text as submitted. Later edits do not change it."
		>
			{leftOut.length > 0 && (
				<Alert>
					<AlertDescription>Not in this version: {leftOutText(leftOut)}.</AlertDescription>
				</Alert>
			)}
			{citedIsMissing && (
				<Alert>
					<AlertDescription>We could not find the linked place in this version.</AlertDescription>
				</Alert>
			)}
			{/* A div list, as the version list is: Safari drops the role of a marker-less native list. */}
			<div role="list" aria-label="Captured content" className="divide-y rounded-lg border text-sm">
				{elements.map(({ key, text }) => {
					const cited = key === citedElement;
					return (
						<div
							key={key}
							role="listitem"
							ref={cited ? goToCited : undefined}
							tabIndex={cited ? -1 : undefined}
							className={cn("px-4 py-2", cited && ["bg-muted", FOCUS_RING_INSET])}
						>
							{cited && <p className="font-medium">Linked place</p>}
							<p dir="auto" className="break-words whitespace-pre-line">
								{text}
							</p>
						</div>
					);
				})}
			</div>
		</Section>
	);
}
