import { TargetIcon } from "lucide-react";
import type { LearningOutcome, LearningRef, LinkedLearningEntry } from "@/api/types.gen";

import { InlineLink } from "@/components/ui/inline-link";
import type { PanelState } from "@/lib/panel-state";

import { findsAll } from "@/modules/learning/entry/entry-words";
import { type EntryLink, EntryRows } from "@/modules/learning/entry/EntryRows";
import { LearningList } from "@/modules/learning/entry/LearningList";
import { CompetencyMark } from "./CompetencyMark";

export interface LearningOutcomesPageProps {
	/** Competencies in the order of the workspace, then learning outcomes. */
	state: PanelState<{ outcomes: readonly LearningOutcome[] }>;
	/** The keys of the outcomes that the reader has in focus. */
	inFocus: ReadonlySet<string>;
	search: string;
	onSearchChange: (search: string) => void;
	/** A link without content to the page of an entry. */
	entryLink: EntryLink;
}

interface Group {
	competency: LearningOutcome;
	/** Its learning outcomes, or what helps with it directly when it has none. */
	rows: readonly LinkedLearningEntry[];
	/** The rows are learning outcomes, so they need no name of a type. */
	outcomes: boolean;
}

const rowOf = ({ key, type, name, summary }: LearningOutcome): LinkedLearningEntry => ({
	key,
	kind: "OUTCOME",
	type,
	name,
	state: "ACTIVE",
	summary,
	minutes: null,
	source: null,
});

/** Each competency with its learning outcomes. A search keeps a whole competency that it names itself. */
function groupsOf(outcomes: readonly LearningOutcome[], search: string): Group[] {
	return outcomes
		.filter(({ type }) => type === "COMPETENCY")
		.flatMap((competency) => {
			const learningOutcomes = competency.helpedBy.filter(({ kind }) => kind === "OUTCOME");
			const all = learningOutcomes.length > 0 ? learningOutcomes : competency.helpedBy;
			const named = findsAll(search, [competency.name, competency.summary]);
			const rows = named
				? all
				: all.filter(({ name, summary }) => findsAll(search, [name, summary]));
			return named || rows.length > 0
				? [{ competency, rows, outcomes: learningOutcomes.length > 0 }]
				: [];
		});
}

function InFocus() {
	return (
		<span className="inline-flex items-center gap-1">
			<TargetIcon aria-hidden className="size-3.5 text-highlight" />
			In focus
		</span>
	);
}

/**
 * What someone can get better at: each competency of the workspace with its learning outcomes, from
 * easy to hard. A row opens what to try and what helps.
 */
export function LearningOutcomesPage({
	state,
	inFocus,
	search,
	onSearchChange,
	entryLink,
}: LearningOutcomesPageProps) {
	const outcomes = state.status === "ready" ? state.outcomes : [];
	const groups = groupsOf(outcomes, search);
	const others = outcomes
		.filter(({ type, helpsWith }) => type !== "COMPETENCY" && helpsWith.length === 0)
		.filter(({ name, summary }) => findsAll(search, [name, summary]));
	const note = ({ key }: Pick<LearningRef, "key">) => (inFocus.has(key) ? <InFocus /> : undefined);
	return (
		<LearningList
			description="What you can get better at. Open one to see what to try and what helps."
			what="outcomes"
			state={state}
			empty={outcomes.length === 0}
			noMatch={groups.length === 0 && others.length === 0}
			search={search}
			onSearchChange={onSearchChange}
			onClear={() => onSearchChange("")}
		>
			<div className="flex flex-col gap-10">
				{groups.map(({ competency, rows, outcomes: learningOutcomes }) => (
					<section
						key={competency.key}
						aria-labelledby={`learning-${competency.key}`}
						className="grid items-start gap-x-8 gap-y-3 @3xl/surface:grid-cols-[minmax(0,2fr)_minmax(0,3fr)]"
					>
						<div className="flex gap-3">
							<CompetencyMark icon={competency.icon} color={competency.color} />
							<div className="min-w-0 space-y-1">
								<h2
									id={`learning-${competency.key}`}
									className="text-base font-semibold text-balance wrap-anywhere"
								>
									<InlineLink render={entryLink(rowOf(competency))}>{competency.name}</InlineLink>
								</h2>
								<p className="text-sm text-pretty wrap-anywhere text-muted-foreground">
									{competency.summary}
								</p>
								{note(competency) !== undefined && (
									<p className="text-xs text-muted-foreground">
										<InFocus />
									</p>
								)}
							</div>
						</div>
						{rows.length > 0 && (
							<EntryRows
								label={competency.name}
								entries={rows}
								entryLink={entryLink}
								showType={!learningOutcomes}
								note={note}
							/>
						)}
					</section>
				))}
				{others.length > 0 && (
					<section
						aria-labelledby="learning-others"
						className="grid items-start gap-x-8 gap-y-3 @3xl/surface:grid-cols-[minmax(0,2fr)_minmax(0,3fr)]"
					>
						<h2 id="learning-others" className="text-base font-semibold">
							More to learn
						</h2>
						<EntryRows
							label="More to learn"
							entries={others.map(rowOf)}
							entryLink={entryLink}
							note={note}
						/>
					</section>
				)}
			</div>
		</LearningList>
	);
}
