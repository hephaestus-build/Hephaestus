import { ArchiveIcon, BookOpenIcon } from "lucide-react";
import { type ReactElement, type ReactNode, useRef } from "react";

import { cn } from "cn";

import { PracticeIcon } from "@/components/icons/concept-icons";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { DrawerBody } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Separator } from "@/components/ui/separator";
import { Skeleton } from "@/components/ui/skeleton";
import { getGroupVisual, groupInk } from "@/domain/learning/group-visuals";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { LoadState } from "@/lib/panel-state";
import { countOf } from "@/lib/text";

import { EntryEvidence, type EntryEvidenceProps } from "./EntryEvidence";
import { type EntryRef, kindLabel } from "./learning-entry";
import { countQuestionStatuses, distinctQuestions } from "./question-status";
import { QuestionStatusSummary } from "./QuestionStatusSummary";

/** A competency or a piece of learning material, as its level shows it. */
export interface LearningEntryView extends EntryRef {
	summary: string;
	/** Only a competency has them. */
	icon: string | null;
	color: string | null;
	/** An archived one still opens, because earlier Checks and Findings name it. */
	archived: boolean;
	/** The learning material of a competency, in its order. */
	material: readonly EntryRef[];
	/** The competencies that a piece of learning material develops. */
	competencies: readonly EntryRef[];
}

export type LearningEntryLevelProps = EntryEvidenceProps & {
	nested?: boolean;
	/** Where the level sits, from the drawer. */
	path: LevelPath;
	/**
	 * Absent for an address that names nothing in this workspace. The level shows it only for a read
	 * that succeeded: an entry of an earlier read is not shown while a read runs or after one failed.
	 */
	entry?: LearningEntryView;
	/** The text of the entry, as Learning shows it. A competency can have none. */
	page?: ReactNode;
	/** The link that opens another competency or piece of material in this drawer, without its text. */
	entryLink: (ref: EntryRef) => ReactElement;
	state: LoadState;
};

const materialIcon = (kind: string) => (kind === "PRACTICE" ? PracticeIcon : BookOpenIcon);

function markOf({ kind, icon, color }: LearningEntryView) {
	if (kind === "COMPETENCY") {
		const { Icon, pill } = getGroupVisual(icon, color);
		return { Icon, ink: groupInk(pill) };
	}
	return { Icon: materialIcon(kind), ink: "text-muted-foreground" };
}

function MaterialList({
	material,
	entryLink,
}: Pick<LearningEntryView, "material"> & Pick<LearningEntryLevelProps, "entryLink">) {
	return (
		<ItemGroup variant="outline" render={<ul aria-label="Learning material" />}>
			{material.map((ref) => {
				const Icon = materialIcon(ref.kind);
				return (
					<li key={ref.key}>
						<Item render={entryLink(ref)} variant="row" size="sm">
							<ItemMedia variant="icon">
								<Icon aria-hidden />
							</ItemMedia>
							<ItemContent>
								<ItemTitle>{ref.name}</ItemTitle>
							</ItemContent>
							<ItemActions>
								<span className="text-xs text-muted-foreground">{kindLabel(ref.kind)}</span>
							</ItemActions>
						</Item>
					</li>
				);
			})}
		</ItemGroup>
	);
}

/**
 * One competency or one piece of learning material, such as a practice, with what Reviews say
 * about it: its questions, each with its Checks, then its Findings, then what to read. The same
 * level serves each kind. It collects and adds nothing up: only a question has a status.
 */
export function LearningEntryLevel({
	nested,
	path,
	entry: lastRead,
	page,
	entryLink,
	state,
	...evidence
}: LearningEntryLevelProps) {
	const questions = useRef<HTMLHeadingElement>(null);
	const retryRef = useFocusOnLeave(questions);
	const loading = state.status === "loading";
	// A failure can be a refusal, and a read that runs can be for another workspace. So the name, the
	// summary and the counts of an earlier read show only beside a read that succeeded.
	const entry = state.status === "ready" ? lastRead : undefined;
	const mark = entry === undefined ? undefined : markOf(entry);
	// The counts are the reader's own. One question is its own summary, in its row.
	const counted =
		evidence.scope === "me" && entry !== undefined ? distinctQuestions(evidence.questions) : [];

	let body: ReactNode;
	if (loading) {
		body = (
			<LoadingRegion label="Loading questions and Findings">
				<div className="flex flex-col gap-3">
					<Skeleton className="h-6 w-32" />
					<Skeleton className="h-11 w-full" />
					<Skeleton className="h-11 w-full" />
					<Skeleton className="h-11 w-full" />
				</div>
			</LoadingRegion>
		);
	} else if (state.status === "error") {
		body = <QueryErrorAlert {...state} title="We could not load this page" retryRef={retryRef} />;
	} else if (entry === undefined) {
		body = (
			<EmptyState
				title="We could not find this"
				description="Check the link, or ask a workspace admin whether it is still in this workspace."
			/>
		);
	} else {
		body = (
			<>
				{/* In the body, so that many competencies scroll with it and leave the header short. */}
				{entry.competencies.length > 0 && (
					<p className="flex flex-wrap items-center gap-x-2 gap-y-1 text-sm">
						<span className="text-muted-foreground">Part of</span>
						{entry.competencies.map((ref, index) => (
							<span key={ref.key}>
								<InlineLink render={entryLink(ref)} tone="prose">
									{ref.name}
								</InlineLink>
								{index < entry.competencies.length - 1 && ","}
							</span>
						))}
					</p>
				)}
				<EntryEvidence {...evidence} questionsRef={questions} />
				{entry.kind === "COMPETENCY" && (
					<Section title="Learning material">
						{entry.material.length === 0 ? (
							<p className="text-sm text-muted-foreground">No learning material yet.</p>
						) : (
							<MaterialList material={entry.material} entryLink={entryLink} />
						)}
					</Section>
				)}
				{page !== undefined && <Section title="Guide">{page}</Section>}
			</>
		);
	}

	return (
		<>
			<LevelHeader
				nested={nested}
				path={path}
				current={entry === undefined ? "Learning" : kindLabel(entry.kind)}
				loading={loading}
				title={entry?.name}
				mark={
					mark === undefined ? undefined : (
						<mark.Icon aria-hidden className={cn("size-6 shrink-0", mark.ink)} />
					)
				}
				chips={
					entry?.archived === true && (
						<span className="inline-flex items-center gap-1.5 text-sm text-muted-foreground">
							<ArchiveIcon aria-hidden className="size-3.5 shrink-0" />A workspace admin archived
							this.
						</span>
					)
				}
				aside={
					(evidence.scope === "me" && loading) || counted.length > 1 ? (
						<QuestionStatusSummary
							label={countOf(counted.length, "question", "questions")}
							counts={countQuestionStatuses(counted)}
							loading={loading}
							className="w-full sm:w-auto"
						/>
					) : undefined
				}
			/>
			<DrawerBody className="flex flex-col gap-6 pt-2">
				{/* A summary has no limit of length. Here it scrolls, and the header stays short on a phone. */}
				{entry !== undefined && entry.summary !== "" && (
					<p className="text-sm text-muted-foreground">{entry.summary}</p>
				)}
				<Separator />
				{body}
			</DrawerBody>
		</>
	);
}
