import { CircleDashedIcon, GraduationCapIcon } from "lucide-react";
import type { ReactElement, ReactNode, Ref } from "react";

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
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { getGroupVisual, groupInk } from "@/domain/learning/group-visuals";
import type { LoadState } from "@/lib/panel-state";
import { countOf } from "@/lib/text";

import {
	type CountedQuestion,
	countQuestionStatuses,
	distinctQuestions,
	type OwnQuestion,
	type Reader,
	readerKey,
} from "./question-status";
import { QuestionStatusCountList } from "./QuestionStatusCountList";
import { QuestionStatusRing } from "./QuestionStatusRing";

/** A competency with the questions that say something about it. */
export interface CompetencyEvidence<Question> {
	key: string;
	name: string;
	summary: string;
	icon: string | null;
	color: string | null;
	questions: readonly Question[];
}

interface ScopedCompetencies<Scope, Question> {
	scope: Scope;
	/** In the order of the workspace. */
	competencies: readonly CompetencyEvidence<Question>[];
	/**
	 * The questions that name no competency, and the link that opens them, without its text. They
	 * get a row of their own at the end.
	 */
	other?: { questions: readonly Question[]; link: ReactElement };
}

/**
 * The data has one of two shapes. `me` is the reader's own work, with a status on each question.
 * `everyone` has counts of Checks and no field for a status.
 */
export type CompetencyListProps = (
	| ScopedCompetencies<"me", OwnQuestion>
	| ScopedCompetencies<"everyone", CountedQuestion>
) & {
	reader: Reader;
	/** The link that opens a competency, without its text. */
	competencyLink: (key: string) => ReactElement;
	/** What is open over the page. Its row stays marked. */
	open?: OpenRow;
	state: LoadState;
	/** A `useFocusOnLeave` ref for Retry, so that focus has a place after the list loads. */
	retryRef?: Ref<HTMLButtonElement>;
};

/** What is open over the page: a competency by its key, or the questions that name no competency. */
export type OpenRow = { competency: string } | "other";

// A prefix keeps the row of the other questions apart from a competency with any key.
const OTHER_ROW = "other";
const rowOf = (competencyKey: string) => `competency:${competencyKey}`;

function currentRow(open?: OpenRow) {
	if (open === undefined) {
		return;
	}
	return open === "other" ? OTHER_ROW : rowOf(open.competency);
}

const EMPTY = {
	me: "A workspace admin adds competencies on Learning. After reviews of your work, each one shows the questions that it was asked.",
	everyone:
		"A workspace admin adds competencies on Learning. After reviews in this workspace, each one shows the questions that were asked.",
};

function ownStatuses(questions: readonly OwnQuestion[]) {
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

function checkCounts(questions: readonly CountedQuestion[]) {
	const distinct = distinctQuestions(questions);
	const checks = distinct.reduce((sum, question) => sum + question.checks, 0);
	return (
		<span className="text-xs text-muted-foreground">
			{countOf(checks, "Check", "Checks")} on {countOf(distinct.length, "question", "questions")}
		</span>
	);
}

function Row({
	itemId,
	name,
	summary,
	mark,
	evidence,
	link,
}: {
	itemId: string;
	name: string;
	summary: string;
	mark: ReactElement;
	/** What Reviews say about the row, at its end. */
	evidence: ReactNode;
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
					{evidence}
				</div>
			</Item>
		</CurrentListItem>
	);
}

function rowsOf<Question>(
	{ competencies, other }: Pick<ScopedCompetencies<unknown, Question>, "competencies" | "other">,
	competencyLink: CompetencyListProps["competencyLink"],
	evidenceOf: (questions: readonly Question[]) => ReactElement,
) {
	const evidence = (questions: readonly Question[]) =>
		questions.length === 0 ? (
			<span className="text-xs text-muted-foreground">No questions yet</span>
		) : (
			evidenceOf(questions)
		);
	return (
		<>
			{competencies.map(({ key, name, summary, icon, color, questions }) => {
				const { Icon, pill } = getGroupVisual(icon, color);
				return (
					<Row
						key={key}
						itemId={rowOf(key)}
						name={name}
						summary={summary}
						mark={<Icon aria-hidden className={groupInk(pill)} />}
						evidence={evidence(questions)}
						link={competencyLink(key)}
					/>
				);
			})}
			{other !== undefined && (
				<Row
					itemId={OTHER_ROW}
					name="Other questions"
					summary="Questions that name no competency."
					mark={<CircleDashedIcon aria-hidden />}
					evidence={evidence(other.questions)}
					link={other.link}
				/>
			)}
		</>
	);
}

const LOADING_ROWS = ["first", "second", "third", "fourth"];

/**
 * Every competency of the workspace as one row, with what Reviews say about its questions: the
 * reader's own statuses, or counts where the page shows everyone. A row opens the competency with
 * its questions, Findings and learning material. A competency has no status of its own.
 */
export function CompetencyList(props: CompetencyListProps) {
	const { scope, reader, competencies, competencyLink, other, open, state, retryRef } = props;
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				{...state}
				title="We could not load the competencies"
				retrySubject="competencies"
				retryRef={retryRef}
			/>
		);
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading competencies">
				<ItemGroup variant="outline">
					{LOADING_ROWS.map((row) => (
						<Item key={row} variant="row">
							<Skeleton className="size-4 rounded-sm" />
							<ItemContent className="gap-1.5">
								<Skeleton className="h-4 w-44" />
								<Skeleton className="h-4 w-72 max-w-full" />
							</ItemContent>
							<Skeleton className="size-9 rounded-full" />
						</Item>
					))}
				</ItemGroup>
			</LoadingRegion>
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
			key={readerKey(scope, reader)}
			currentId={currentRow(open)}
			render={<ItemGroup variant="outline" render={<ul aria-label="Competencies" />} />}
		>
			{props.scope === "me"
				? rowsOf(props, competencyLink, ownStatuses)
				: rowsOf(props, competencyLink, checkCounts)}
		</CurrentList>
	);
}
