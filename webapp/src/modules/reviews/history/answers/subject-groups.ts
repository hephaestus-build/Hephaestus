import type {
	AskedCriterion,
	ConcernedPerson,
	RecordedCheck,
	ReviewAnswers,
	WorkEvidence,
	WorkFinding,
} from "@/api/types.gen";

/** One Check with the question that it answers and the Findings that explain it. */
export interface AskedCheck {
	criterion: AskedCriterion;
	check: RecordedCheck;
	findings: readonly WorkFinding[];
}

/**
 * Where the Checks of one subject stand on the page. Only `TO_LOOK_AT` is open. `AS_EXPECTED` needs
 * an interpretation of each chosen option, so a category or a measurement is only `ANSWERED`.
 */
export type SubjectState = "TO_LOOK_AT" | "AS_EXPECTED" | "ANSWERED" | "DOES_NOT_APPLY";

/** The Checks that a review recorded about one part of the work, or about the work as a whole. */
export interface SubjectGroup {
	key: string;
	partType?: string;
	partKey?: string;
	asked: readonly AskedCheck[];
	/** The places in the subject itself that the Checks rest on, each once. */
	own: readonly WorkEvidence[];
	state: SubjectState;
}

/** The most that a heading says of the words of its subject. */
const DISTINCTION_LENGTH = 60;

/** What tells a subject from the next one of its kind: the start of its words, or else its author. */
export function distinctionOf({ own, asked }: SubjectGroup): string | undefined {
	const words = own.find(({ quote }) => quote !== undefined)?.quote?.trim();
	if (words === undefined) {
		const [person] = asked.flatMap(({ check }) => check.people);
		return person && `by ${nameOf(person)}`;
	}
	return words.length > DISTINCTION_LENGTH
		? `“${words.slice(0, DISTINCTION_LENGTH).trimEnd()}…”`
		: `“${words}”`;
}

export function nameOf({ name, login }: ConcernedPerson): string {
	return name ?? login ?? "Unknown person";
}

/** The Checks of a review by what they were asked about, in the order of the record. */
export function subjectGroups({ criteria, findings }: ReviewAnswers): SubjectGroup[] {
	const groups = new Map<string, AskedCheck[]>();
	for (const criterion of criteria) {
		for (const check of criterion.checks) {
			const key = `${check.partType ?? ""}\u0000${check.partKey ?? ""}`;
			const asked = groups.get(key) ?? [];
			groups.set(key, asked);
			asked.push({
				criterion,
				check,
				findings: findings.filter(({ explains }) => explains.includes(check.id)),
			});
		}
	}
	return [...groups].map(([key, asked]) => {
		const { partType, partKey } = asked[0]?.check ?? {};
		const own = new Map<string, WorkEvidence>();
		for (const { check } of asked) {
			for (const evidence of check.evidence) {
				if (isOwn(evidence, check)) {
					own.set(evidenceKey(evidence), evidence);
				}
			}
		}
		return { key, partType, partKey, asked, own: [...own.values()], state: stateOf(asked) };
	});
}

/** What a Check rests on outside the words of its subject, which the group shows once. */
export function furtherEvidence(check: RecordedCheck): WorkEvidence[] {
	return check.evidence.filter((evidence) => !isOwn(evidence, check));
}

/** Whether the place is in the part that the Check was asked about. The work as a whole has no such place. */
function isOwn(evidence: WorkEvidence, { partType, partKey }: RecordedCheck): boolean {
	return (
		evidence.kind !== "SEARCH" &&
		partType !== undefined &&
		evidence.partType === partType &&
		(evidence.partKey === undefined || evidence.partKey === partKey)
	);
}

function evidenceKey({ open, quote, url, startLine, endLine }: WorkEvidence): string {
	return JSON.stringify([open, quote, url, startLine, endLine]);
}

function stateOf(asked: readonly AskedCheck[]): SubjectState {
	if (asked.some(needsALook)) {
		return "TO_LOOK_AT";
	}
	const answered = asked.filter(({ check }) => check.status === "ANSWERED");
	if (answered.length === 0) {
		return "DOES_NOT_APPLY";
	}
	return answered.every((one) => interpretationOf(one) === "MET") ? "AS_EXPECTED" : "ANSWERED";
}

/** Whether the review before had an answer, or none that it could determine, where this one says "does not apply". */
export function noLongerApplies({ status, before }: RecordedCheck): boolean {
	return status === "NOT_APPLICABLE" && before !== undefined && before.status !== "NOT_APPLICABLE";
}

/**
 * An answer below what the question expects, no answer where one was due, a status that this build
 * does not name, a question that applied in
 * the review before and no longer does, a Finding that is still active, and everything that a person
 * said or changed.
 */
function needsALook(asked: AskedCheck): boolean {
	const { check, findings } = asked;
	const interpretation = interpretationOf(asked);
	return (
		(check.status !== "ANSWERED" && check.status !== "NOT_APPLICABLE") ||
		noLongerApplies(check) ||
		interpretation === "NOT_MET" ||
		interpretation === "PARTLY_MET" ||
		check.fromPerson ||
		check.disputes.length > 0 ||
		findings.some(({ state }) => state === "ACTIVE")
	);
}

function interpretationOf({ criterion, check }: AskedCheck) {
	return check.status === "ANSWERED"
		? criterion.options.find(({ key }) => key === check.optionKey)?.interpretation
		: undefined;
}
