import type { ItemEvent, ItemKind, PartType, SubjectType } from "./items.ts";
import type { Kit } from "./kit.ts";
import type {
	Coverage,
	Page,
	Pin,
	PinnedRead,
	Quote,
	Read,
	Reason,
	Receipt,
	Severity,
	Some,
} from "./review.ts";
import type { Writer } from "./work.ts";

/** How an answer stands to what the question expects. */
export type Interpretation = "MET" | "PARTLY_MET" | "NOT_MET";
export interface Option {
	key: string;
	label: string;
	/** What one can observe when this option is right. */
	description: string;
	/** One invented example, for people and for the model. */
	example?: string;
	/** Exactly when the question has an expectation. */
	interpretation?: Interpretation;
}
export type Basis =
	| { kind: "PRACTICE"; name: string; text: string }
	| { kind: "PASSAGE"; text: string };
export type Criterion = {
	key: string;
	question: string;
	/** What one wants to see, in one sentence. Without it the question only informs. */
	expectation?: string;
	appliesWhen?: string;
	/** How to judge it, or how to measure it. */
	instructions: string;
	/** The type of the parts that it asks about, each for itself. Absent: it asks once about the whole item. */
	subject?: SubjectType;
	/**
	 * What the work itself states, such as `acceptance_criterion`. The question is then asked once for each of them, and
	 * each answer quotes its own.
	 */
	requirement?: string;
	/** Whose work the answer is about: a role of the part itself, or of the item around it. Absent: nobody's. */
	responsible?: { scope: "SUBJECT" | "ITEM"; role: string };
} &
	/** A decision has the options `met` and `not_met`. The options of a rubric go from the lowest to the highest. */
	(
		| { form: "DECISION" | "RUBRIC" | "CATEGORY"; options: Some<Option> }
		| { form: "MEASUREMENT"; unit: string }
	);
/**
 * A criterion as the server hands it to a run: with its version and the words by whose right it asks. The list is empty
 * when every source is no longer available.
 */
export type Assigned = Criterion & { version: string; basis: readonly Basis[] };
/** A source that a Workflow needs: the parts of one type, or the items behind one of the relations of the item. */
export type Source = { required: boolean } & (
	| { partType: SubjectType; extensions?: readonly string[] }
	| { relation: string }
);
/** By what right a Workflow asks: a practice, or a sentence of a document of the workspace at its version. */
export type DeclaredBasis =
	| { kind: "PRACTICE"; practice: string }
	| {
			kind: "PASSAGE";
			item: string;
			version: string;
			partType?: PartType;
			partKey?: string;
			quote: string;
	  };
export interface WorkflowData {
	name: string;
	/** The work that it reviews, and what starts it. A workspace can turn each event off. None: only on request. */
	on: { item: ItemKind; events: readonly ItemEvent[] };
	reads: readonly Source[];
	criteria: Some<
		Criterion & {
			/** At least one, or a `requirement`. */
			basis?: Some<DeclaredBasis>;
			/** Practices and competencies that help to understand the answer or to do better, by their key. The basis itself is not repeated here. */
			learning?: readonly string[];
		}
	>;
}

/** What one answer is about, at its version. `partType` and `partKey` are absent when it is the item itself. */
export interface Subject<K extends SubjectType = SubjectType> {
	id: string;
	partType?: K;
	partKey?: string;
	version: string;
	/** Who made it, and when. Compare people by server, team and subject. */
	writer?: Writer;
	/** Empty when it is too large to hand over. Open it then. */
	pages: readonly Page[];
}
/** A method that names no criteria of its own can answer each form. */
type Named<C extends Criterion, K extends C["key"]> = string extends C["key"]
	? C
	: Extract<C, { key: K }>;
type KindOf<C extends Criterion, K extends C["key"]> =
	Named<C, K> extends { subject: infer S extends SubjectType } ? S : never;
type OptionOf<T extends Criterion> = T extends { options: readonly (infer O)[] }
	? O extends { key: infer Key extends string }
		? Key
		: never
	: never;
/** What a rule or a tool can say. An answer needs a quote, or a complete read that it rests on. */
export type Told<T extends Criterion = Criterion> = {
	because: string;
	quotes?: readonly Quote[];
	/** Complete reads that the answer rests on, because it counts or because something is missing there. */
	searched?: readonly Read[];
} & (
	| (T extends { form: "MEASUREMENT" }
			? { value: number; total?: number }
			: { answer: OptionOf<T> })
	/** `because` then says what is missing. */
	| { inconclusive: true }
);
export type Combine = "WEAKEST" | "LAST_STEP";
export interface ByModel {
	by: "MODEL";
	role: string;
	instructions?: string;
	/** `false`: the model sees only what the step shows. */
	tools?: false;
	/**
	 * One more call tries to refute every answer of the step. Both have to agree, so it makes more answers inconclusive.
	 * Ask for it only where recorded cases show that it corrects wrong answers.
	 */
	secondLook?: true;
}
export interface ByCode<C extends Criterion = Criterion> {
	by: "RULE" | "TOOL";
	name?: string;
	version?: string;
	answer: (subject: Subject, criterion: C) => Told<C> | Promise<Told<C>>;
}
export type Checked<C extends Criterion = Criterion, K extends C["key"] = C["key"]> = {
	[Key in K]: {
		criterion: Key;
		subject: Subject<KindOf<C, Key>>;
		/** The words that the answer is measured against, for a criterion with a `requirement`. */
		requirement?: string;
	} & (
		| (Named<C, Key> extends { form: "MEASUREMENT" }
				? { status: "ANSWERED"; value: number; total?: number }
				: { status: "ANSWERED"; answer: OptionOf<Named<C, Key>> })
		| { status: "NOT_APPLICABLE" | "INCONCLUSIVE" | "NOT_CHECKED" }
	);
}[K];

export interface CheckKit<C extends Criterion = Criterion> extends Omit<
	Kit,
	"targets" | "answer" | "quotes"
> {
	criteria: readonly C[];
	/** Every source that the Workflow declares, with each page of it and the items behind a relation. */
	sources: () => Promise<readonly PinnedRead[]>;
	/** Every part of this type on the item. */
	subjects: <K extends SubjectType>(type: K) => Promise<readonly Subject<K>[]>;
	/** What earlier Reviews of this Workflow concluded about the item. */
	earlier: readonly EarlierFinding[];
	/** Concludes something that no question asks about, or that code found. */
	finding: (finding: Conclusion) => Promise<void>;
	/** Answers these criteria about each subject of their type, and records what was asked, read and answered. */
	check: <const K extends C["key"]>(
		criteria: Some<K>,
		options: {
			label: string;
			/** Without it: every subject of the type. The Review shows the others as not checked. */
			subjects?: readonly Subject<KindOf<C, K>>[];
			/** Shown beside the subjects. */
			evidence?: readonly Read[];
			/** Say why a criterion does not apply to a subject. `undefined` leaves the question to the evaluator. */
			applies?: (subject: Subject<KindOf<C, K>>, criterion: K) => string | undefined;
			/**
			 * How a question about the whole item gets one answer when `evidence` is too large for one call. Every piece is
			 * asked. WEAKEST: the answer of the piece that is furthest from the expectation. LAST_STEP: one more call answers
			 * from what the pieces showed. Absent: LAST_STEP. A piece where the question does not apply counts for nothing.
			 */
			combine?: Combine;
			by: ByModel | ByCode<Named<C, K>>;
		},
	) => Promise<readonly Checked<C, K>[]>;
	model: (role: string, options?: Omit<ByModel, "by" | "role">) => ByModel;
	rule: <T extends C>(answer: ByCode<T>["answer"]) => ByCode<T>;
	tool: <T extends C>(name: string, version: string, answer: ByCode<T>["answer"]) => ByCode<T>;
}
/** The method of a Workflow version. `C` comes from its criteria, so an undeclared key does not compile. */
export type Method<C extends Criterion = Criterion> = (kit: CheckKit<C>) => Promise<void>;

/** A conclusion of a method. It names why it matters, or by what right it is said, or both. */
export type Conclusion = {
	statement: string;
	/** Why it matters. */
	explanation?: string;
	/** The practices by whose right it is said, by their key. */
	basis?: readonly string[];
	/** Practices and competencies that help to do better, by their key. */
	learning?: readonly string[];
	/** The part that it is about. Absent: the whole item. */
	about?: Subject;
	/** The first one is the place that it is about, and a comment goes there. */
	quotes?: readonly Quote[];
	/** Complete reads that do not hold what it says is missing. */
	searched?: readonly Read[];
	/** The earlier Finding that this one states again. */
	known?: string;
	/** Whether the work shows that the earlier Finding is solved. */
	resolved?: true;
} & ({ kind: "POSITIVE" } | { kind: "NEGATIVE"; severity: FindingSeverity });
export type FindingSeverity = Exclude<Severity, "TRIVIAL">;

export type SubjectRef = Omit<Subject, "pages" | "writer">;
/** What one evaluator returned. The answer of the Check says which one Hephaestus stands behind. */
export interface EvaluatorOutput {
	step: string;
	by: "MODEL" | "RULE" | "TOOL";
	name?: string;
	version?: string;
	/** The model call, whose record names the model that answered. */
	call?: string;
	status: "ANSWERED" | "NOT_APPLICABLE" | "INCONCLUSIVE" | "REFUSED";
	answer?: string;
	value?: number;
	total?: number;
	/** How sure a decision model is that the question applies, of its answer, and of each option in its order. */
	appliesProbability?: number;
	confidence?: number;
	probabilities?: readonly number[];
}
/** Why an evaluator read everything and the question still has no answer. What was not read is not checked. */
export type InconclusiveReason =
	| "NOT_ENOUGH_EVIDENCE"
	| "EVALUATORS_DISAGREE"
	| "BELOW_THRESHOLD"
	| "REFUSED";
type CompleteReceipt = Receipt & { status: "complete" };
export type Outcome = {
	criterion: string;
	subject: SubjectRef;
	/** Absent when the words of the chosen option say it all. An inconclusive answer names what is missing. */
	explanation?: string;
	/** What the answer is measured against, exactly when the criterion has a `requirement` and the work states one. */
	requirement?: Quote;
	quotes: readonly Quote[];
	/** Complete reads that the answer rests on. An answer has a quote or one of these. */
	searched: readonly CompleteReceipt[];
	outputs: readonly EvaluatorOutput[];
	/** The Findings that explain the answer, by their number in this result. */
	findings: readonly number[];
} & (
	| { status: "ANSWERED"; answer: string }
	| { status: "ANSWERED"; value: number; total?: number }
	| { status: "NOT_APPLICABLE" }
	| { status: "INCONCLUSIVE"; reason: InconclusiveReason }
);
export type CheckResult = Outcome & { n: number };
/** A Finding that an earlier Review of this item left, for a run of the same Workflow. */
export interface EarlierFinding {
	id: string;
	kind: "POSITIVE" | "NEGATIVE";
	/** A person withdrew it. It comes back only when the work changed there. */
	withdrawn?: true;
	partType?: PartType;
	partKey?: string;
	statement: string;
}
/** The answer of a person who corrected an earlier one. The server decides whether a new answer replaces it. */
export interface Correction {
	id: string;
	criterion: string;
	/** The part that it is about. Both are absent when it is the item itself. */
	partType?: SubjectType;
	partKey?: string;
	/** The words that the answer is measured against. */
	requirement?: string;
	/** The label of the option, or the value. */
	answer: string;
	reason: string;
	evidence: readonly { item: string; partType: PartType; partKey?: string }[];
}
export interface FindingResult {
	n: number;
	kind: "POSITIVE" | "NEGATIVE";
	state: "ACTIVE" | "RESOLVED";
	subject: SubjectRef;
	statement: string;
	severity?: FindingSeverity;
	/** Why it matters. */
	explanation?: string;
	basis?: readonly string[];
	learning?: readonly string[];
	known?: string;
	/** The first one in the item itself is the place that the Finding is about. */
	quotes: readonly Quote[];
	/** Complete reads that do not hold what the Finding says is missing. */
	searched: readonly CompleteReceipt[];
}
export interface ScopeResult {
	criterion: string;
	/** Whether the subjects could be listed to the end. Each one then has its Check or stands in `notChecked`. */
	complete: boolean;
	/** Without a subject: no question of this criterion was asked. */
	notChecked: readonly { subject?: SubjectRef; reason: Reason | "NOT_SELECTED" }[];
}
/** What a run says, in one call, so that a Review never shows half of a run. */
export interface RunResult {
	review: string;
	run: string;
	pin: Pin;
	scopes: Some<ScopeResult>;
	checks: readonly CheckResult[];
	findings: readonly FindingResult[];
	/** What each step read, with the receipts that prove it. */
	coverage: readonly Coverage[];
}
