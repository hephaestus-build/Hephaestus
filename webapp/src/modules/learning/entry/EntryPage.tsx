import type { ReactElement, ReactNode } from "react";
import type { LearningEntry } from "@/api/types.gen";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { PageHeaderSkeleton } from "@/components/patterns/page/PageSkeleton";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

import { EntryPageMarkdown } from "./EntryPageMarkdown";
import { type EntryLink, EntryRows } from "./EntryRows";

/** What the page of each kind of entry takes. */
export interface EntryPageProps {
	/** The way back to the list. */
	back: ReactNode;
	/** Without an entry when the address names none that the reader can open. */
	state: PanelState<{ entry?: LearningEntry }>;
	/** A link without content to the page of an entry. */
	entryLink: EntryLink;
	/** What Reviews and the reader's own work say about the entry, from the module that owns it. */
	evidence?: ReactNode;
}

interface EntryPageFrameProps extends Pick<EntryPageProps, "back" | "state"> {
	title?: (entry: LearningEntry) => ReactElement | string;
	status?: (entry: LearningEntry) => ReactNode;
	actions?: ReactElement;
	children: (entry: LearningEntry) => ReactNode;
}

/** The page of one entry: its name and summary, then what its kind adds. */
export function EntryPageFrame({
	back,
	state,
	title,
	status,
	actions,
	children,
}: EntryPageFrameProps) {
	if (state.status === "loading") {
		return (
			<PageLayout width="reading">
				{back}
				<LoadingRegion label="Loading page…">
					<div className="space-y-8">
						<PageHeaderSkeleton />
						<div className="space-y-3" aria-hidden>
							<Skeleton className="h-6 w-28" />
							<Skeleton className="h-32 w-full" />
						</div>
					</div>
				</LoadingRegion>
			</PageLayout>
		);
	}
	if (state.status === "error") {
		return (
			<PageLayout width="reading">
				<PageHeader back={back} title="Learning" />
				<QueryErrorAlert
					title="We could not load this page"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			</PageLayout>
		);
	}
	const { entry } = state;
	if (entry === undefined) {
		return (
			<PageLayout width="reading">
				<PageHeader back={back} title="Learning" />
				<EmptyState
					title="We could not find this"
					description="Check the link, or look for it in Learning."
				/>
			</PageLayout>
		);
	}
	return (
		<PageLayout width="reading">
			<PageHeader
				back={back}
				title={title?.(entry) ?? entry.name}
				status={status?.(entry)}
				description={entry.summary}
				actions={actions}
			/>
			{entry.state === "ARCHIVED" && (
				<p className="text-sm text-muted-foreground">
					This workspace no longer uses this page. It still opens because earlier work names it.
				</p>
			)}
			{children(entry)}
		</PageLayout>
	);
}

/** The page that somebody wrote for the entry, if it has one. */
export function EntryText({ entry }: { entry: LearningEntry }) {
	return entry.page === null || entry.page === "" ? null : (
		<EntryPageMarkdown page={entry.page} pictures={entry.pictures} headingLevel={2} />
	);
}

type HelpProps = Pick<EntryPageProps, "entryLink"> & { entry: LearningEntry };

/** The activities that help with the entry. Nothing when it has none. */
export function TryThis({ entry, entryLink }: HelpProps) {
	const activities = entry.helpedBy.filter(({ kind }) => kind === "ACTIVITY");
	return (
		activities.length > 0 && (
			<Section title="Try this" size="lg">
				<EntryRows label="Try this" entries={activities} entryLink={entryLink} />
			</Section>
		)
	);
}

/** The resources that help with the entry. Nothing when it has none. */
export function WhatHelps({ entry, entryLink }: HelpProps) {
	const resources = entry.helpedBy.filter(({ kind }) => kind === "RESOURCE");
	return (
		resources.length > 0 && (
			<Section title="What helps" size="lg">
				<EntryRows label="What helps" entries={resources} entryLink={entryLink} showType />
			</Section>
		)
	);
}

/** What the entry helps with. Nothing when it has no such link. */
export function HelpsWith({ entry, entryLink }: HelpProps) {
	return (
		entry.helpsWith.length > 0 && (
			<Section title="Helps with" size="lg">
				<EntryRows label="Helps with" entries={entry.helpsWith} entryLink={entryLink} showType />
			</Section>
		)
	);
}
