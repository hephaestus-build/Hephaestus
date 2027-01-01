import { CircleDashedIcon, GraduationCapIcon } from "lucide-react";
import type { ReactElement } from "react";

import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";
import {
	Item,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { getGroupVisual, groupInk } from "@/domain/learning/group-visuals";
import type { LoadState } from "@/lib/panel-state";
import { countOf } from "@/lib/text";

import {
	countQuestionStatuses,
	type EvidenceScope,
	type QuestionEvidence,
} from "./question-status";
import { QuestionStatusCountList } from "./QuestionStatusCountList";
import { QuestionStatusRing } from "./QuestionStatusRing";

/** A competency with the questions that say something about it. */
export interface CompetencyEvidence {
	key: string;
	name: string;
	summary: string;
	icon: string | null;
	color: string | null;
	questions: readonly QuestionEvidence[];
}

export interface CompetencyListProps {
	/** `me` shows the reader's status on each question. `everyone` shows counts and never a status. */
	scope: EvidenceScope;
	/** In the order of the workspace. */
	competencies: readonly CompetencyEvidence[];
	/** The link that opens a competency, without its text. */
	competencyLink: (key: string) => ReactElement;
	/**
	 * The questions that name no competency, and the link that opens them, without its text. They
	 * get a row of their own at the end.
	 */
	other?: { questions: readonly QuestionEvidence[]; link: ReactElement };
	/** The competency that is open over the page. Its row stays marked. */
	openKey?: string;
	state: LoadState;
}

/** The value of `openKey` for the row of the questions that name no competency. */
export const OTHER_QUESTIONS = "other-questions";

const EMPTY = {
	me: "A workspace admin adds competencies on Learning. After reviews of your work, each one shows the questions that it was asked.",
	everyone:
		"A workspace admin adds competencies on Learning. After reviews in this workspace, each one shows the questions that were asked.",
};

/** What Reviews say about one row, at its end. */
function RowEvidence({
	scope,
	questions,
}: {
	scope: EvidenceScope;
	questions: readonly QuestionEvidence[];
}) {
	if (questions.length === 0) {
		return <span className="text-xs text-muted-foreground">No questions yet</span>;
	}
	if (scope === "everyone") {
		const checks = questions.reduce((sum, question) => sum + question.checks, 0);
		return (
			<span className="text-xs text-muted-foreground">
				{countOf(checks, "Check", "Checks")} on {countOf(questions.length, "question", "questions")}
			</span>
		);
	}
	const counts = countQuestionStatuses(questions);
	return (
		<>
			<QuestionStatusCountList
				counts={counts}
				size="sm"
				aria-label="Questions by status"
				className="sm:justify-end"
			/>
			<QuestionStatusRing counts={counts} size="sm" className="max-sm:hidden" />
		</>
	);
}

function Row({
	itemId,
	scope,
	name,
	summary,
	mark,
	questions,
	link,
}: {
	itemId: string;
	scope: EvidenceScope;
	name: string;
	summary: string;
	mark: ReactElement;
	questions: readonly QuestionEvidence[];
	link: ReactElement;
}) {
	return (
		<CurrentListItem itemId={itemId} className="group/competency relative">
			{/* The bar on the row whose level is open over the page. */}
			<span
				aria-hidden
				className="absolute inset-y-2 start-0 w-0.5 rounded-full group-data-current/competency:bg-brand"
			/>
			{/* The link is the row, so all of it is one target. */}
			<Item render={link} variant="row">
				<ItemMedia variant="icon">{mark}</ItemMedia>
				<ItemContent className="basis-56">
					<ItemTitle>{name}</ItemTitle>
					<ItemDescription>{summary}</ItemDescription>
				</ItemContent>
				{/* On a phone the counts stand below the text, in line with it. The ring repeats them, so it goes. */}
				<div className="flex items-center gap-3 max-sm:basis-full max-sm:ps-7 sm:ms-auto">
					<RowEvidence scope={scope} questions={questions} />
				</div>
			</Item>
		</CurrentListItem>
	);
}

const LOADING_ROWS = ["first", "second", "third", "fourth"];

/**
 * Every competency of the workspace as one row, with what Reviews say about its questions: the
 * reader's own statuses, or counts where the page shows everyone. A row opens the competency with
 * its questions, Findings and learning material. A competency has no status of its own.
 */
export function CompetencyList({
	scope,
	competencies,
	competencyLink,
	other,
	openKey,
	state,
}: CompetencyListProps) {
	if (state.status === "error") {
		return <QueryErrorAlert {...state} title="We could not load the competencies" />;
	}
	if (state.status === "loading") {
		return (
			<ItemGroup variant="outline" render={<ul aria-label="Competencies" aria-busy />}>
				{LOADING_ROWS.map((row) => (
					<Item key={row} render={<li />} variant="row">
						<Skeleton className="size-4 rounded-sm" />
						<ItemContent className="gap-1.5">
							<Skeleton className="h-4 w-44" />
							<Skeleton className="h-4 w-72 max-w-full" />
						</ItemContent>
						<Skeleton className="size-9 rounded-full" />
					</Item>
				))}
			</ItemGroup>
		);
	}
	if (competencies.length === 0 && other === undefined) {
		return (
			<EmptyState
				icon={<GraduationCapIcon />}
				title="No competencies yet"
				description={EMPTY[scope]}
			/>
		);
	}
	return (
		<CurrentList
			currentId={openKey}
			render={<ItemGroup variant="outline" render={<ul aria-label="Competencies" />} />}
		>
			{competencies.map(({ key, name, summary, icon, color, questions }) => {
				const { Icon, pill } = getGroupVisual(icon, color);
				return (
					<Row
						key={key}
						itemId={key}
						scope={scope}
						name={name}
						summary={summary}
						mark={<Icon aria-hidden className={groupInk(pill)} />}
						questions={questions}
						link={competencyLink(key)}
					/>
				);
			})}
			{other !== undefined && (
				<Row
					itemId={OTHER_QUESTIONS}
					scope={scope}
					name="Other questions"
					summary="Questions that name no competency."
					mark={<CircleDashedIcon aria-hidden />}
					questions={other.questions}
					link={other.link}
				/>
			)}
		</CurrentList>
	);
}
