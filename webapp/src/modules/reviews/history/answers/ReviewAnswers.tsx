import { Fragment, type ReactElement, type ReactNode, useId, useState } from "react";

import type {
	AskedCriterion,
	ConcernedPerson,
	Dispute,
	DisputeAbout,
	DisputeDecisionRequest,
	DisputeRequest,
	NamedPractice,
	ReviewAnswers as Answers,
	WorkFinding,
} from "@/api/types.gen";
import { PersonAvatar } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { ReviewDayTime } from "@/domain/reviews/ReviewDayTime";
import { formatNumber } from "@/lib/numbers";

import { countOf, resultDef } from "@/domain/reviews/check-answer";
import { AnswerCounts } from "@/modules/reviews/checks/AnswerCounts";
import { CheckRecord } from "@/modules/reviews/checks/CheckRecord";
import {
	ANSWER_ENDS,
	earlierAnswer,
	inWords,
	notCheckedText,
	partOf,
	resultOf,
	today,
} from "@/modules/reviews/checks/review-answers";
import { type Responsible, SubjectChecks } from "@/modules/reviews/checks/SubjectChecks";
import { WorkEvidenceList } from "@/modules/reviews/checks/WorkEvidenceList";
import {
	DecisionForm,
	type DisputedCheck,
	type DisputedFinding,
} from "@/modules/reviews/disputes/DecisionForm";
import { DisputeForm } from "@/modules/reviews/disputes/DisputeForm";
import { DisputeRecord } from "@/modules/reviews/disputes/DisputeRecord";
import { FindingRecord } from "@/modules/reviews/findings/FindingRecord";
import { ReviewChecks } from "./ReviewChecks";
import {
	type AskedCheck,
	furtherEvidence,
	noLongerApplies,
	type SubjectGroup,
	subjectGroups,
	type SubjectState,
} from "./subject-groups";

const CHECK = { one: "Check", many: "Checks" };

export interface ReviewAnswersProps {
	answers: Answers;
	/** The link to a practice that a Finding rests on, without its text. */
	practiceLink: (slug: string) => ReactElement;
	/**
	 * Both resolve when the server took them, and reject when it did not. The form then stays open.
	 * Absent where the reader has no say, as in the public example.
	 */
	onDispute?: (dispute: DisputeRequest) => Promise<unknown>;
	/** Takes back a dispute of the reader that nobody has decided. */
	onWithdraw?: (disputeId: string) => Promise<unknown>;
	/** Absent for a reader who cannot decide about a dispute. */
	onDecide?: (disputeId: string, decision: DisputeDecisionRequest) => Promise<unknown>;
}

/** Hephaestus cannot say that an answer without an interpretation is fine. A few of them stay in sight. */
const MOST_OPEN_SUBJECTS = 5;

interface FoldDef {
	state: Exclude<SubjectState, "TO_LOOK_AT">;
	label: (checks: number) => string;
	/** Whether the fold starts open, by the number of its subjects. */
	open?: (subjects: number) => boolean;
}

/** The subjects that need no look, each kind folded under what its Checks have in common. */
const FOLDS: readonly FoldDef[] = [
	{
		state: "AS_EXPECTED",
		label: (count) => `As expected: ${countOf(count, { one: "answer", many: "answers" })}`,
	},
	{
		state: "ANSWERED",
		label: (count) => `Other answers: ${formatNumber(count)}`,
		open: (subjects) => subjects <= MOST_OPEN_SUBJECTS,
	},
	{ state: "DOES_NOT_APPLY", label: (count) => `Does not apply: ${countOf(count, CHECK)}` },
];

/**
 * What a review concluded about the work, and then what it answered: each part of the work once, with
 * every question that was asked about it. A reader can dispute each of them, and an admin decides.
 */
export function ReviewAnswers({
	answers,
	practiceLink,
	onDispute,
	onWithdraw,
	onDecide,
}: ReviewAnswersProps) {
	const { criteria } = answers;
	const findings = answers.findings.map((finding) => ({ ...finding, state: today(finding).state }));
	const page = useId();
	const groups = subjectGroups({ criteria, findings });
	const asked = groups.flatMap((group) => group.asked);
	const subjectId = (group: SubjectGroup) => `${page}-subject-${groups.indexOf(group)}`;
	const findingId = ({ id }: WorkFinding) =>
		`${page}-finding-${findings.findIndex((one) => one.id === id)}`;
	const open = findings.filter(({ state }) => state === "ACTIVE");
	const ended = findings.filter(({ state }) => state !== "ACTIVE");
	const concluded = (finding: WorkFinding) => (
		<Concluded
			key={finding.id}
			id={findingId(finding)}
			finding={finding}
			explained={groups.flatMap((group) =>
				group.asked
					.filter(({ check }) => finding.explains.includes(check.id))
					// A folded subject is not on the page until the reader opens its fold.
					.map((one) => ({
						...one,
						href: group.state === "TO_LOOK_AT" ? `#${subjectId(group)}` : undefined,
					})),
			)}
			practiceLink={practiceLink}
			onDispute={onDispute}
			onWithdraw={onWithdraw}
			onDecide={onDecide}
		/>
	);
	const subject = (group: SubjectGroup) => (
		<Subject
			key={group.key}
			id={subjectId(group)}
			group={group}
			findingHref={(finding) => (finding.state === "ACTIVE" ? `#${findingId(finding)}` : undefined)}
			onDispute={onDispute}
			onWithdraw={onWithdraw}
			onDecide={onDecide}
		/>
	);
	return (
		<ReviewChecks
			openFindingCount={open.length}
			findings={
				<>
					{open.map(concluded)}
					{ended.length > 0 && (
						<Fold
							label={`No longer open: ${countOf(ended.length, { one: "Finding", many: "Findings" })}`}
						>
							{ended.map(concluded)}
						</Fold>
					)}
				</>
			}
			checkCount={asked.length}
			questions={
				criteria.length === 0 ? undefined : (
					<div className="flex flex-col gap-5">
						{criteria.map((criterion) => (
							<Asked key={criterion.key} criterion={criterion} />
						))}
					</div>
				)
			}
			checks={
				groups.length === 0 ? undefined : (
					<>
						{groups.filter(({ state }) => state === "TO_LOOK_AT").map(subject)}
						{FOLDS.map(({ state, label, open: startsOpen }) => {
							const folded = groups.filter((group) => group.state === state);
							const counted = folded
								.flatMap((group) => group.asked)
								.filter(({ check }) => state === "DOES_NOT_APPLY" || check.status === "ANSWERED");
							return (
								folded.length > 0 && (
									<Fold
										key={state}
										label={label(counted.length)}
										open={startsOpen?.(folded.length)}
									>
										{folded.map(subject)}
									</Fold>
								)
							);
						})}
					</>
				)
			}
		/>
	);
}

function Fold({
	label,
	open = false,
	children,
}: {
	label: string;
	open?: boolean;
	children: ReactNode;
}) {
	return (
		<Collapsible defaultOpen={open}>
			<CollapsibleSummary>{label}</CollapsibleSummary>
			<CollapsibleContent>
				<div className="flex flex-col gap-3 pt-2">{children}</div>
			</CollapsibleContent>
		</Collapsible>
	);
}

/** One question of the review: how its answers stand, and once what the review did not check and why. */
function Asked({ criterion }: { criterion: AskedCriterion }) {
	const { question, options, checks, complete } = criterion;
	const answered = checks.filter(({ status }) => status === "ANSWERED").length;
	const notApplicable = checks.filter(({ status }) => status === "NOT_APPLICABLE").length;
	const open = checks.length - answered - notApplicable;
	const counts = [
		checks.length === 0 && "No Check",
		notApplicable > 0 && `Does not apply to ${formatNumber(notApplicable)}`,
		open > 0 && `${formatNumber(open)} could not be determined`,
	].filter((part) => part !== false);
	const notChecked = [
		notCheckedText(criterion),
		!complete && "Hephaestus could not find everything to check",
	].filter((part) => part !== undefined && part !== false);
	return (
		<div className="flex min-w-0 flex-col gap-2">
			<h3 className="text-sm font-medium wrap-anywhere">{question}</h3>
			{answered > 0 && options.length > 0 && (
				<AnswerCounts
					label={`Answers: ${question}`}
					answers={options.map((option) => ({
						...option,
						count: checks.filter(({ optionKey }) => optionKey === option.key).length,
					}))}
				/>
			)}
			{counts.length > 0 && <p className="text-xs text-muted-foreground">{counts.join(" · ")}</p>}
			{notChecked.length > 0 && (
				<p className="text-xs text-muted-foreground">Not checked: {notChecked.join(". ")}.</p>
			)}
		</div>
	);
}

interface RecordProps {
	onDispute: ReviewAnswersProps["onDispute"];
	onWithdraw: ReviewAnswersProps["onWithdraw"];
	onDecide: ReviewAnswersProps["onDecide"];
}

/** What tells a subject from the next one of its kind: the start of its words, or else its author. */
function distinctionOf({ own, asked }: SubjectGroup): string | undefined {
	const words = own.find(({ quote }) => quote !== undefined)?.quote?.trim();
	if (words === undefined) {
		const [person] = asked.flatMap(({ check }) => check.people);
		return person && `by ${nameOf(person)}`;
	}
	return words.length > DISTINCTION_LENGTH
		? `“${words.slice(0, DISTINCTION_LENGTH).trimEnd()}…”`
		: `“${words}”`;
}

/** Where a Finding stands on the page, while it is in sight. */
type FindingHref = (finding: WorkFinding) => string | undefined;

/** The most that a heading says of the words of its subject. */
const DISTINCTION_LENGTH = 60;

function Subject({
	group,
	id,
	findingHref,
	...record
}: RecordProps & { group: SubjectGroup; id: string; findingHref: FindingHref }) {
	const name = partOf(group);
	const responsible = responsibleOf(group.asked);
	return (
		<SubjectChecks
			id={id}
			subject={name}
			distinction={distinctionOf(group)}
			responsible={responsible}
			evidence={
				group.own.length === 0 ? undefined : (
					<WorkEvidenceList
						evidence={group.own}
						label={`Quoted: ${name ?? "The work"}`}
						within={name}
					/>
				)
			}
		>
			{group.asked.map((one) => (
				<Answered
					key={one.check.id}
					asked={one}
					// The subject names the people once, where every question names the same.
					responsible={responsible === undefined ? responsibleOf([one]) : undefined}
					findingHref={findingHref}
					{...record}
				/>
			))}
		</SubjectChecks>
	);
}

const FINDING_NAMES: Record<WorkFinding["state"], string> = {
	ACTIVE: "Finding",
	RESOLVED: "Resolved Finding",
	WITHDRAWN: "Withdrawn Finding",
};

function Answered({
	asked,
	responsible,
	findingHref,
	onDispute,
	onWithdraw,
	onDecide,
}: RecordProps & { asked: AskedCheck; responsible?: Responsible; findingHref: FindingHref }) {
	const { criterion, check, findings } = asked;
	const { question, expectation, options, unit } = criterion;
	const { before, endReason, explanation, requirement, people } = check;
	const headingId = useId();
	const chosen = options.find(({ key }) => key === check.optionKey);
	const fallsShort =
		chosen?.interpretation === "PARTLY_MET" || chosen?.interpretation === "NOT_MET";
	const evidence = furtherEvidence(check);
	const notes = [
		before !== undefined &&
			check.fromPerson &&
			`A person gave this answer. Before, it was “${earlierAnswer(criterion, before)}”.`,
		// The row is open because the answer changed, so it says from what.
		before !== undefined &&
			!check.fromPerson &&
			noLongerApplies(check) &&
			`In the review before, it was “${earlierAnswer(criterion, before)}”.`,
		endReason !== undefined && ANSWER_ENDS[endReason],
	].filter((note) => note !== false);
	const discussion = useDiscussion({
		subject: question,
		describedBy: headingId,
		target: check.id,
		about:
			people.length > 0
				? ["ANSWER", "CRITERION", "COVERAGE", "PERSON"]
				: ["ANSWER", "CRITERION", "COVERAGE"],
		disputes: check.disputes,
		closed: endReason !== undefined,
		disputed: {
			kind: "check",
			options,
			unit,
			hasTotal: check.total !== undefined,
			people: people.flatMap((person) =>
				person.id === undefined ? [] : [{ id: person.id, name: nameOf(person) }],
			),
			findings: findings.map(today).filter(({ state }) => state === "ACTIVE"),
		},
		onDispute,
		onWithdraw,
		onDecide,
	});
	return (
		<CheckRecord
			headingId={headingId}
			question={question}
			responsible={responsible}
			expectation={fallsShort ? expectation : undefined}
			result={resultOf(criterion, check)}
			explanation={
				requirement !== undefined ||
				explanation !== undefined ||
				evidence.length > 0 ||
				notes.length > 0 ? (
					<div className="flex min-w-0 flex-col gap-3">
						{requirement !== undefined && (
							<p className="wrap-anywhere">
								Asked for: <q>{requirement}</q>
							</p>
						)}
						{explanation !== undefined && <p className="wrap-anywhere">{explanation}</p>}
						{evidence.length > 0 && (
							<WorkEvidenceList evidence={evidence} label={`Evidence: ${question}`} />
						)}
						{notes.map((note) => (
							<p key={note} className="text-xs text-muted-foreground">
								{note}
							</p>
						))}
					</div>
				) : undefined
			}
			findings={
				findings.length === 0 ? undefined : (
					<ul className="flex flex-col gap-1 text-xs text-muted-foreground">
						{findings.map((finding) => (
							<li key={finding.id} className="wrap-anywhere">
								{FINDING_NAMES[finding.state]}:{" "}
								<InlineLink href={findingHref(finding)}>{finding.statement}</InlineLink>
							</li>
						))}
					</ul>
				)
			}
			action={discussion.action}
			dispute={discussion.said}
		/>
	);
}

function Concluded({
	id,
	finding,
	explained,
	practiceLink,
	onDispute,
	onWithdraw,
	onDecide,
}: RecordProps &
	Pick<ReviewAnswersProps, "practiceLink"> & {
		id: string;
		finding: WorkFinding;
		/** The Checks that the Finding explains, each with its place on the page. */
		explained: readonly (AskedCheck & { href?: string })[];
	}) {
	const { statement, explanation, state, evidence, basis, learning, disputes, versionId } = finding;
	const headingId = useId();
	const current = today(finding);
	const further = learning.filter(({ slug }) => basis.every((named) => named.slug !== slug));
	const discussion = useDiscussion({
		subject: statement,
		describedBy: headingId,
		target: versionId,
		about: ["CLAIM", "EVIDENCE"],
		disputes,
		closed: state !== "ACTIVE",
		disputed: { kind: "finding", ...current },
		onDispute,
		onWithdraw,
		onDecide,
	});
	return (
		<FindingRecord
			kind={finding.kind}
			severity={finding.severity}
			id={id}
			headingId={headingId}
			headingLevel={3}
			state={state}
			claim={statement}
			claimNow={current.statement === statement ? undefined : current.statement}
			responsible={responsibleOf(explained)}
			evidence={<WorkEvidenceList evidence={evidence} label={`Evidence: ${statement}`} />}
			explanation={explanation}
			answers={explained.map(({ criterion, check, href }) => ({
				question: criterion.question,
				answer: resultDef(resultOf(criterion, check)).label,
				href,
			}))}
			basis={basis.length === 0 ? undefined : practicesOf(basis, practiceLink)}
			learning={further.length === 0 ? undefined : practicesOf(further, practiceLink)}
			action={discussion.action}
			dispute={discussion.said}
		/>
	);
}

/**
 * The say of the readers on one Check or Finding: the one action that opens the form, and what was
 * said, each with its decision.
 */
function useDiscussion({
	subject,
	describedBy,
	target,
	about,
	disputes,
	closed,
	disputed,
	onDispute,
	onWithdraw,
	onDecide,
}: RecordProps & {
	subject: string;
	/** The id of the question or the claim, which describes the action. */
	describedBy: string;
	/** The Check, or the version of the Finding. */
	target: string;
	about: readonly [DisputeAbout, ...DisputeAbout[]];
	disputes: readonly Dispute[];
	/** Whether the record no longer counts. Nobody needs to dispute it then. */
	closed: boolean;
	disputed: DisputedCheck | DisputedFinding;
}): { action?: ReactNode; said?: ReactNode } {
	const [open, setOpen] = useState<string>();
	const [pending, setPending] = useState(false);
	const save = async (send: Promise<unknown>) => {
		setPending(true);
		try {
			await send;
			setOpen(undefined);
		} catch {
			// The caller says what went wrong. The form stays open with what was written.
		}
		setPending(false);
	};
	const close = () => setOpen(undefined);
	const waits = disputes.some(({ own, decision }) => own && decision === undefined);
	const writes = open === target;
	return {
		action:
			closed || waits || writes || onDispute === undefined ? undefined : (
				<DisputeRecord describedBy={describedBy} onDispute={() => setOpen(target)} />
			),
		said:
			disputes.length === 0 && !writes ? undefined : (
				<>
					{disputes.map((dispute) => (
						<div key={dispute.id} className="flex w-full min-w-0 flex-col items-start gap-2">
							<DisputeRecord
								state={dispute.decision ?? "OPEN"}
								author={authorOf(dispute)}
								about={dispute.about}
								note={dispute.reason}
								decision={dispute.decisionReason}
								time={<ReviewDayTime at={dispute.decidedAt ?? dispute.createdAt} />}
								pending={pending}
								onWithdraw={
									dispute.own && dispute.decision === undefined && onWithdraw !== undefined
										? () => {
												void save(onWithdraw(dispute.id));
											}
										: undefined
								}
							/>
							{onDecide !== undefined &&
								dispute.decision === undefined &&
								!closed &&
								(open === dispute.id ? (
									<DecisionForm
										subject={subject}
										about={dispute.about}
										target={disputed}
										pending={pending}
										onSave={(decision) => {
											void save(onDecide(dispute.id, decision));
										}}
										onCancel={close}
									/>
								) : (
									<Button variant="outline" size="sm" onClick={() => setOpen(dispute.id)}>
										Decide
									</Button>
								))}
						</div>
					))}
					{writes && onDispute !== undefined && (
						<DisputeRecord>
							<DisputeForm
								subject={subject}
								about={about}
								pending={pending}
								onSave={(chosen, reason) => {
									void save(onDispute({ target, about: chosen, reason }));
								}}
								onCancel={close}
							/>
						</DisputeRecord>
					)}
				</>
			),
	};
}

/** The role and the people of one Check, to compare two Checks by. */
function peopleKey({ criterion, check }: AskedCheck): string {
	return JSON.stringify([
		criterion.responsibleRole,
		check.people.map(({ id, login, name }) => [id, login, name]),
	]);
}

/**
 * Whose part of the work the Checks are about, where every Check that names people names the same
 * role and the same people.
 */
function responsibleOf(asked: readonly AskedCheck[]): Responsible | undefined {
	const named = asked.filter(
		({ criterion, check }) => criterion.responsibleRole !== undefined && check.people.length > 0,
	);
	const [first] = named;
	if (first === undefined) {
		return undefined;
	}
	return named.every((one) => peopleKey(one) === peopleKey(first))
		? {
				role: inWords(first.criterion.responsibleRole ?? ""),
				people: first.check.people.map(personOf),
			}
		: undefined;
}

/** "the practice Clear review comments", or "the practices A and B", each name with its link. */
function practicesOf(
	practices: readonly NamedPractice[],
	link: ReviewAnswersProps["practiceLink"],
) {
	return (
		<>
			{practices.length === 1 ? "the practice " : "the practices "}
			{practices.map(({ slug, name }, index) => (
				<Fragment key={slug}>
					{index > 0 && (index === practices.length - 1 ? " and " : ", ")}
					<InlineLink render={link(slug)}>{name}</InlineLink>
				</Fragment>
			))}
		</>
	);
}

function authorOf({ own, author }: Dispute): string {
	return own ? "You" : (author ?? "Unknown person");
}

function nameOf({ name, login }: ConcernedPerson): string {
	return name ?? login ?? "Unknown person";
}

function personOf(person: ConcernedPerson, index: number) {
	return (
		<span key={person.id ?? index} className="inline-flex min-w-0 items-center gap-1.5">
			<PersonAvatar size="sm" person={person} />
			<InlineLink href={person.url} external={person.url !== undefined}>
				<bdi className="wrap-anywhere">{nameOf(person)}</bdi>
			</InlineLink>
		</span>
	);
}
