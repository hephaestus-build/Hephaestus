import type { ReactElement } from "react";
import type { LearningEntry } from "@/api/types.gen";

import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { InlineLink } from "@/components/ui/inline-link";

import {
	EntryPageFrame,
	type EntryPageProps,
	EntryText,
	TryThis,
	WhatHelps,
} from "@/modules/learning/entry/EntryPage";
import { type EntryLink, EntryRows } from "@/modules/learning/entry/EntryRows";
import { CompetencyMark } from "./CompetencyMark";

export interface LearningOutcomePageProps extends EntryPageProps {
	/** Puts the outcome in focus or takes it out. The Profile owns what the reader has in focus. */
	focus?: ReactElement;
}

function PartOf({ entry, entryLink }: { entry: LearningEntry; entryLink: EntryLink }) {
	return (
		<p className="text-sm text-muted-foreground">
			Part of{" "}
			{entry.helpsWith.map((competency, index) => (
				<span key={competency.key}>
					{index > 0 && ", "}
					<InlineLink render={entryLink(competency)} tone="prose">
						{competency.name}
					</InlineLink>
				</span>
			))}
		</p>
	);
}

/**
 * One competency or one learning outcome: what the reader can try, then what helps. A competency
 * shows its learning outcomes first.
 */
export function LearningOutcomePage({
	back,
	state,
	entryLink,
	evidence,
	focus,
}: LearningOutcomePageProps) {
	return (
		<EntryPageFrame
			back={back}
			state={state}
			actions={focus}
			title={(entry) =>
				entry.type === "COMPETENCY" ? (
					<span className="flex items-center gap-3">
						<CompetencyMark icon={entry.icon} color={entry.color} />
						<span className="min-w-0">{entry.name}</span>
					</span>
				) : (
					entry.name
				)
			}
		>
			{(entry) => {
				const outcomes = entry.helpedBy.filter(({ kind }) => kind === "OUTCOME");
				return (
					<>
						{entry.helpsWith.length > 0 && <PartOf entry={entry} entryLink={entryLink} />}
						<EntryText entry={entry} />
						{outcomes.length > 0 && (
							<Section title="What you can learn" size="lg">
								<EntryRows label="What you can learn" entries={outcomes} entryLink={entryLink} />
							</Section>
						)}
						<TryThis entry={entry} entryLink={entryLink} />
						<WhatHelps entry={entry} entryLink={entryLink} />
						{evidence}
						{entry.helpedBy.length === 0 && (entry.page === null || entry.page === "") && (
							<EmptyState
								title="Nothing to try here yet"
								description="A workspace admin can add activities and resources."
							/>
						)}
					</>
				);
			}}
		</EntryPageFrame>
	);
}
