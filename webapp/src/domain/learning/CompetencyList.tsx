import { CircleDashedIcon, GraduationCapIcon } from "lucide-react";
import type { ReactElement, ReactNode, Ref } from "react";

import { cn } from "cn";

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

import { entryIcon } from "./learning-entry";
import {
	type CountedQuestion,
	countQuestionStatuses,
	distinctQuestions,
	type OutcomeEvidence,
	type OwnQuestion,
	type Reader,
	readerKey,
	type ScopedEvidence,
} from "./question-status";
import { QuestionStatusCountList } from "./QuestionStatusCountList";
import { QuestionStatusRing } from "./QuestionStatusRing";

/** A competency with the questions that say something about it, also those of its learning outcomes. */
export interface CompetencyEvidence<Question> extends OutcomeEvidence<Question> {
	summary: string;
	icon: string | null;
	color: string | null;
	/** What exactly someone learns in it. A learning outcome can stand under two competencies. */
	outcomes: readonly OutcomeEvidence<Question>[];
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
	/** The link that opens a competency or a learning outcome, without its text. */
	entryLink: (key: string) => ReactElement;
	/** What is open over the page. Its row stays marked. */
	open?: OpenRow;
	state: LoadState;
	/** A `useFocusOnLeave` ref for Retry, so that focus has a place after the list loads. */
	retryRef?: Ref<HTMLButtonElement>;
};

/**
 * What is open over the page: a competency, one of its learning outcomes, or the questions that name
 * no competency.
 */
export type OpenRow = { competency: string; outcome?: string } | "other";

// JSON keeps each row apart from every other one, whatever its keys are.
const OTHER_ROW = "other";
const rowOf = (competency: string, outcome?: string) => JSON.stringify([competency, outcome]);

function currentRow(open?: OpenRow) {
	if (open === undefined) {
		return;
	}
	return open === "other" ? OTHER_ROW : rowOf(open.competency, open.outcome);
}

const EMPTY = {
	me: "A workspace admin adds competencies on Learning. After reviews of your work, each one shows the questions that it was asked.",
	everyone:
		"A workspace admin adds competencies on Learning. After reviews in this workspace, each one shows the questions that were asked.",
};

/** What a row shows for its questions. Only the row of a competency has room for the ring. */
type EvidenceOf<Question> = (
	questions: readonly Question[],
	options?: { ring: boolean },
) => ReactElement;

const ownStatuses: EvidenceOf<OwnQuestion> = (questions, options) => {
	const counts = countQuestionStatuses(questions);
	return (
		<>
			<QuestionStatusCountList
				counts={counts}
				size="sm"
				aria-label="Questions by status"
				className="sm:justify-end"
			/>
			{options?.ring === true && (
				<QuestionStatusRing counts={counts} size="sm" className="max-sm:hidden" />
			)}
		</>
	);
};

const checkCounts: EvidenceOf<CountedQuestion> = (questions) => {
	const distinct = distinctQuestions(questions);
	const checks = distinct.reduce((sum, question) => sum + question.checks, 0);
	return (
		<span className="text-xs text-muted-foreground">
			{countOf(checks, "Check", "Checks")} on {countOf(distinct.length, "question", "questions")}
		</span>
	);
};

const NO_QUESTIONS = <span className="text-xs text-muted-foreground">No questions yet</span>;

const OutcomeIcon = entryIcon({ kind: "OUTCOME", type: "LEARNING_OUTCOME" });

/** The inside of a row for a learning outcome. */
function OutcomeRow({ name, evidence }: { name: string; evidence: ReactNode }) {
	return (
		<>
			<ItemMedia variant="icon">
				<OutcomeIcon aria-hidden />
			</ItemMedia>
			<ItemContent className="basis-56">
				<ItemTitle>{name}</ItemTitle>
			</ItemContent>
			{/* On a phone the counts stand below the name, in line with it. */}
			<div className="max-sm:basis-full max-sm:ps-6.5 sm:ms-auto">{evidence}</div>
		</>
	);
}

function outcomeItems<Question>(
	outcomes: readonly OutcomeEvidence<Question>[],
	entryLink: CompetencyListProps["entryLink"],
	evidenceOf: EvidenceOf<Question>,
) {
	return outcomes.map(({ key, name, questions }) => (
		<li key={key}>
			<Item render={entryLink(key)} variant="row" size="sm">
				<OutcomeRow
					name={name}
					evidence={questions.length === 0 ? NO_QUESTIONS : evidenceOf(questions)}
				/>
			</Item>
		</li>
	));
}

/** The learning outcomes of one competency, in its level. Each one opens its own level. */
export function OutcomeList({
	evidence,
	entryLink,
}: { evidence: ScopedEvidence } & Pick<CompetencyListProps, "entryLink">) {
	return (
		<ItemGroup variant="outline" render={<ul aria-label="Learning outcomes" />}>
			{evidence.scope === "me"
				? outcomeItems(evidence.outcomes ?? [], entryLink, ownStatuses)
				: outcomeItems(evidence.outcomes ?? [], entryLink, checkCounts)}
		</ItemGroup>
	);
}

// The bar on the row whose level is open over the page.
const OPEN_BAR = "absolute inset-y-2 start-0 w-0.5 rounded-full";

function Row({
	itemId,
	name,
	summary,
	mark,
	evidence,
	link,
	children,
}: {
	itemId: string;
	name: string;
	summary: string;
	mark: ReactElement;
	/** What Reviews say about the row, at its end. */
	evidence: ReactNode;
	link: ReactElement;
	/** The learning outcomes of a competency, under its row. */
	children?: ReactNode;
}) {
	return (
		<CurrentListItem itemId={itemId} className="group/competency">
			{/* The link is the row, so all of it is one target. */}
			<Item render={link} className="relative">
				<span aria-hidden className={cn(OPEN_BAR, "group-data-current/competency:bg-brand")} />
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
			{children}
		</CurrentListItem>
	);
}

function rowsOf<Question>(
	{ competencies, other }: Pick<ScopedCompetencies<unknown, Question>, "competencies" | "other">,
	entryLink: CompetencyListProps["entryLink"],
	evidenceOf: EvidenceOf<Question>,
) {
	const evidence = (questions: readonly Question[]) =>
		questions.length === 0 ? NO_QUESTIONS : evidenceOf(questions, { ring: true });
	return (
		<>
			{competencies.map(({ key, name, summary, icon, color, questions, outcomes }) => {
				const { Icon, pill } = getGroupVisual(icon, color);
				return (
					<Row
						key={key}
						itemId={rowOf(key)}
						name={name}
						summary={summary}
						mark={<Icon aria-hidden className={groupInk(pill)} />}
						evidence={evidence(questions)}
						link={entryLink(key)}
					>
						{outcomes.length > 0 && (
							<ul
								aria-label={`Learning outcomes of ${name}`}
								className="flex flex-col ps-8 pe-1 pb-2 max-sm:ps-4"
							>
								{outcomes.map((outcome) => (
									<CurrentListItem
										key={outcome.key}
										itemId={rowOf(key, outcome.key)}
										className="group/outcome"
									>
										<Item render={entryLink(outcome.key)} size="sm" className="relative">
											<span
												aria-hidden
												className={cn(OPEN_BAR, "group-data-current/outcome:bg-brand")}
											/>
											{/* Without a question the row stays quiet: the counts stand where there are some. */}
											<OutcomeRow
												name={outcome.name}
												evidence={outcome.questions.length > 0 && evidenceOf(outcome.questions)}
											/>
										</Item>
									</CurrentListItem>
								))}
							</ul>
						)}
					</Row>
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
 * reader's own statuses, or counts where the page shows everyone. Its learning outcomes stand under it.
 * A row opens the competency or the learning outcome. Neither has a status of its own, and no mark
 * says that somebody reached one.
 */
export function CompetencyList(props: CompetencyListProps) {
	const { scope, reader, competencies, entryLink, other, open, state, retryRef } = props;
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
				? rowsOf(props, entryLink, ownStatuses)
				: rowsOf(props, entryLink, checkCounts)}
		</CurrentList>
	);
}
