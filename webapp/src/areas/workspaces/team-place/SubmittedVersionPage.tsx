import { keepFocus } from "@ui-sdk/core";
import type { ReactElement } from "react";

import { cn } from "cn";
import { FOCUS_RING_INSET } from "@/components/common/focus";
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
import { formatNumber } from "@/lib/numbers";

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

function isOnScreen(element: HTMLElement) {
	const { top, bottom } = element.getBoundingClientRect();
	return bottom >= 0 && top <= window.innerHeight;
}

function goToCited(element: HTMLElement | null) {
	if (element === null) {
		return;
	}
	element.scrollIntoView({ behavior: "instant", block: "center" });
	// On Back, the router restores the reader's scroll position after this. Focus on a place off screen would undo it.
	keepFocus(() => (isOnScreen(element) ? element : undefined));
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
			description="The text that Hephaestus got with this version. Later changes to the work are not in it."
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
