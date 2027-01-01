import { ArchiveIcon, ArrowRightIcon, BookOpenIcon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";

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
import { Separator } from "@/components/ui/separator";
import { Skeleton } from "@/components/ui/skeleton";
import { getGroupVisual, groupInk } from "@/domain/learning/group-visuals";
import type { LoadState } from "@/lib/panel-state";
import { countOf } from "@/lib/text";

import { EntryEvidence, type EntryEvidenceProps } from "./EntryEvidence";
import { type EntryRef, kindLabel } from "./learning-entry";
import { countQuestionStatuses } from "./question-status";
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

export interface LearningEntryLevelProps extends EntryEvidenceProps {
	nested?: boolean;
	/** Where the level sits, from the drawer. */
	path: LevelPath;
	/** Absent while it loads, and for an address that names nothing in this workspace. */
	entry?: LearningEntryView;
	/** The text of the entry, as Learning shows it. A competency can have none. */
	page?: ReactNode;
	/** The link that opens another competency or piece of material in this drawer, without its text. */
	entryLink: (ref: EntryRef) => ReactElement;
	/** On the Profile: the reader's open feedback cards about it, and the link to them. */
	feedback?: { open: number; link: ReactElement };
	state: LoadState;
}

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
	entry,
	page,
	entryLink,
	feedback,
	state,
	scope,
	questions,
	renderChecks,
	findings,
}: LearningEntryLevelProps) {
	const loading = state.status === "loading";
	const mark = entry === undefined ? undefined : markOf(entry);

	let body: ReactNode;
	if (loading) {
		body = (
			<div className="flex flex-col gap-3">
				<Skeleton className="h-6 w-32" />
				<Skeleton className="h-11 w-full" />
				<Skeleton className="h-11 w-full" />
				<Skeleton className="h-11 w-full" />
			</div>
		);
	} else if (state.status === "error") {
		body = (
			<QueryErrorAlert
				{...state}
				title={entry ? `We could not load ${entry.name}` : "We could not load this page"}
			/>
		);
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
				{feedback !== undefined && feedback.open > 0 && (
					<p className="text-sm">
						<InlineLink render={feedback.link} tone="action">
							{countOf(feedback.open, "open feedback card", "open feedback cards")}
							<ArrowRightIcon aria-hidden className="size-3.5 shrink-0 rtl:rotate-180" />
						</InlineLink>
					</p>
				)}
				<EntryEvidence
					scope={scope}
					questions={questions}
					renderChecks={renderChecks}
					findings={findings}
				/>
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

	// One question is its own summary, in its row.
	const showsSummary = scope === "me" && (loading || questions.length > 1);
	return (
		<>
			<LevelHeader
				nested={nested}
				path={path}
				current={entry === undefined ? "Learning" : kindLabel(entry.kind)}
				loading={loading}
				title={entry?.name ?? "Not found"}
				mark={
					mark === undefined ? undefined : (
						<mark.Icon aria-hidden className={cn("size-6 shrink-0", mark.ink)} />
					)
				}
				description={entry?.summary}
				chips={
					entry !== undefined &&
					(entry.archived || entry.competencies.length > 0) && (
						<span className="flex flex-wrap items-center gap-x-2 gap-y-1 text-sm">
							{entry.archived && (
								<span className="inline-flex basis-full items-center gap-1.5 text-muted-foreground">
									<ArchiveIcon aria-hidden className="size-3.5 shrink-0" />
									Archived. Earlier Checks and Findings still name it.
								</span>
							)}
							{entry.competencies.length > 0 && (
								<>
									<span className="text-muted-foreground">Part of</span>
									{entry.competencies.map((ref, index) => (
										<span key={ref.key}>
											<InlineLink render={entryLink(ref)} tone="prose">
												{ref.name}
											</InlineLink>
											{index < entry.competencies.length - 1 && ","}
										</span>
									))}
								</>
							)}
						</span>
					)
				}
				aside={
					showsSummary ? (
						<QuestionStatusSummary
							label={countOf(questions.length, "question", "questions")}
							counts={countQuestionStatuses(questions)}
							loading={loading}
							className="w-full sm:w-auto"
						/>
					) : undefined
				}
			/>
			<DrawerBody className="flex flex-col gap-6 pt-2">
				<Separator />
				{body}
			</DrawerBody>
		</>
	);
}
