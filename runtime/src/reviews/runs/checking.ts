import { WorkflowError, code } from "#src/platform/runtime/channel.ts";
import { fitsKey } from "#src/platform/runtime/schema.ts";
import { factsOf, selectPages } from "#src/reviews/runs/investigate.ts";
import type {
	Assigned,
	CheckResult,
	Combine,
	Correction,
	EarlierFinding,
	FindingResult,
	Outcome,
	ScopeResult,
	Source,
	Subject,
	SubjectRef,
} from "#src/reviews/workflows/contract/checks.ts";
import type { SubjectType } from "#src/reviews/workflows/contract/items.ts";
import type {
	Page,
	PinnedRead,
	Query,
	Quote,
	Read,
	Reason,
	Receipt,
} from "#src/reviews/workflows/contract/review.ts";
import {
	accept,
	bundles,
	form,
	keyOf,
	refOf,
	shownWhole,
	sizeOf,
	someOf,
	weakest,
	type Asked,
	type CheckForm,
	type Evidence,
	type Look,
	type Said,
} from "./checks.ts";

/** What the server hands to a run that answers criteria. */
export interface Work {
	item: string;
	revision: string;
	reads: readonly Source[];
	criteria: readonly Assigned[];
	earlier: readonly (EarlierFinding & { criteria: readonly string[] })[];
	corrections?: readonly Correction[];
	question?: string;
}
interface Io {
	read: (query: Query, where: string[]) => Promise<PinnedRead>;
	/** The receipts of the run so far. */
	receipts: () => readonly Receipt[];
	/** One conversation with a model. `call` is the call whose answer was accepted. */
	ask: (
		where: string[],
		request: { role: string; form: CheckForm; shown: readonly Read[]; tools?: false },
	) => Promise<{ said: Said; call?: string }>;
}
interface Counts {
	expected: number;
	finished: number;
	failed: number;
	canceled: number;
	blocked: number;
}
type Progress = (counts: Counts) => Promise<unknown>;
type Code = "RULE" | "TOOL";
export type ToldBy = {
	subject: string;
	criterion: string;
	because: string;
	quotes?: readonly Quote[];
	searched?: readonly string[];
} & ({ answer: string } | { value: number; total?: number } | { inconclusive: true });
export interface Step {
	node: string;
	where: string[];
	criteria: readonly string[];
	/** The ids of the subjects that the method chose. Absent: every subject of the type. */
	subjects?: readonly string[];
	evidence: readonly Evidence[];
	excluded: readonly { subject: string; criterion: string; because: string }[];
	combine?: Combine;
	by:
		| { by: "MODEL"; role: string; instructions?: string; tools?: false; secondLook?: true }
		| { by: Code; name?: string; version?: string; told: readonly ToldBy[] };
}
/** What a method concludes by itself. `about` is the id of a subject. */
export type Concluded = Omit<FindingResult, "n" | "state" | "subject" | "quotes" | "searched"> & {
	about?: string;
	quotes?: readonly Quote[];
	searched?: readonly string[];
	resolved?: true;
};
/** What the method sees of one answer. */
interface Seen {
	criterion: string;
	subject: string;
	status: Outcome["status"] | "NOT_CHECKED";
	requirement?: string;
	answer?: string;
	value?: number;
	total?: number;
}
interface Found {
	subjects: readonly Subject[];
	/** Why parts are missing that no answer can name: the read was refused, or the key is too long to store. */
	open?: Reason;
	complete: boolean;
}
interface Scope {
	found: Found;
	chosen: Set<string>;
	/** More than one for a subject only when each is about another requirement. */
	answered: Map<string, CheckResult[]>;
	failed: Map<string, Reason>;
}
// Leaves room for the questions, the schema and a corrected answer.
const callBytes = 84_000;
// A call with many questions runs into the limit of its output.
const callQuestions = 12;
const largest = 400_000;
/** The lines around a quote that a last step sees with it. */
const around = 3;
const whole = "item";

/** The check steps of one run: who asked what about which subject, and what came back. */
export class Checking {
	readonly work: Work;
	readonly io: Io;
	readonly scopes = new Map<string, Scope>();
	readonly findings: FindingResult[] = [];
	private readonly listed = new Map<SubjectType, Promise<Found>>();
	private checks = 0;
	constructor(work: Work, io: Io) {
		this.work = work;
		this.io = io;
	}

	async subjects(type: SubjectType | undefined, where: string[]): Promise<Found> {
		if (type === undefined) {
			const item: Subject = { id: whole, version: this.work.revision, pages: [] };
			return { complete: true, subjects: [item] };
		}
		let pending = this.listed.get(type);
		if (!pending) {
			pending = this.list(type, where);
			this.listed.set(type, pending);
		}
		return pending;
	}
	private async list(partType: SubjectType, where: string[]): Promise<Found> {
		const { item } = this.work;
		// A file is opened by itself, because a diff can be large. Every other type is read once, and its parts are
		// then listed at the version that was read.
		const full =
			partType === "changed_file"
				? undefined
				: await this.all({ op: "open", item, partType }, [...where, "open"]);
		const opened = full?.reads[0]?.result;
		if (full && opened?.state !== "opened") {
			return { complete: false, subjects: [], ...openBy(full.reads) };
		}
		const index = await this.all(
			{
				op: "search",
				item,
				partType,
				text: "",
				...(opened?.state === "opened" ? { version: opened.version } : {}),
			},
			[...where, "list"],
		);
		const parts = index.reads.flatMap(listedOf);
		const unnamed = parts.some(({ key }) => !fitsKey(key));
		const named = parts.filter(({ key }) => fitsKey(key));
		const pages = full ? pagesByKey(full.reads) : await this.each(partType, named, where);
		return {
			complete: index.complete && !unnamed,
			...openBy(index.reads, unnamed ? "RESOURCE_LIMIT" : undefined),
			subjects: named.map(({ key, version }) => {
				const own = pages.get(key) ?? [];
				const writer = own.find((page) => page.writer !== undefined)?.writer;
				return {
					id: `${partType}/${key}`,
					partType,
					partKey: key,
					version,
					...(writer === undefined ? {} : { writer }),
					pages: own,
				};
			}),
		};
	}
	/** The pages of each part that could be read to its end. */
	private async each(partType: string, parts: readonly Listed[], where: string[]) {
		const { item } = this.work;
		const pages = new Map<string, Page[]>();
		await Promise.all(
			parts.map(async ({ key, version }) => {
				const { complete, reads } = await this.all(
					{ op: "open", item, partType, partKey: key, version },
					[...where, key],
				);
				if (complete) {
					pages.set(
						key,
						reads.flatMap((read) => read.pages),
					);
				}
			}),
		);
		return pages;
	}
	private async all(query: Query, where: string[]) {
		const reads: PinnedRead[] = [];
		const seen = new Set<string>();
		let next: string | undefined;
		for (;;) {
			const read = await this.io.read(
				next === undefined ? query : { ...query, cursor: next },
				where,
			);
			reads.push(read);
			next = read.receipt.cursor;
			if (read.receipt.status === "complete" || next === undefined || seen.has(next)) {
				return { reads, complete: read.receipt.status === "complete" };
			}
			seen.add(next);
		}
	}

	/**
	 * Why a subject cannot be judged: a required source that no read reached to the end. A question about a part needs the
	 * whole list of the parts and its own one, so a file that cannot be read closes no other file. The server refuses a
	 * result by the same rules.
	 */
	private missing() {
		const { receipts, complete, ended, opened } = reachedBy(this.io.receipts());
		const names = this.work.reads
			.filter(({ required }) => required)
			.map((source) => ("partType" in source ? source.partType : source.relation))
			.filter((name) => !complete.has(name));
		return ({ partType, partKey, pages }: Subject) => {
			const open = names.filter(
				(name) =>
					name !== partType ||
					partKey === undefined ||
					!ended.has(name) ||
					opened.get(name)?.has(partKey) !== true,
			);
			if (partType !== undefined && pages.length === 0) {
				open.push(partType);
			}
			return open.length === 0
				? undefined
				: (refusalOf(
						receipts.filter(
							({ query, scope }) =>
								open.includes(scope) &&
								(scope !== partType ||
									!("partKey" in query) ||
									query.partKey === undefined ||
									query.partKey === partKey),
						),
					) ?? "INCOMPLETE");
		};
	}

	async check(step: Step, progress: Progress) {
		const criteria = step.criteria.map((key) => {
			const criterion = this.work.criteria.find((one) => one.key === key);
			if (!criterion) {
				throw new WorkflowError("WORKFLOW_FAILED");
			}
			return criterion;
		});
		const asked: Asked[] = [];
		for (const criterion of criteria) {
			const found = await this.subjects(criterion.subject, [
				...step.where,
				criterion.subject ?? whole,
			]);
			const scope = this.scopes.get(criterion.key) ?? {
				found,
				chosen: new Set<string>(),
				answered: new Map<string, CheckResult[]>(),
				failed: new Map<string, Reason>(),
			};
			this.scopes.set(criterion.key, scope);
			const chosen = found.subjects.filter(({ id }) => step.subjects?.includes(id) ?? true);
			for (const subject of chosen) {
				scope.chosen.add(subject.id);
				if (scope.answered.has(subject.id)) {
					throw new WorkflowError("DUPLICATE_RESULT");
				}
				asked.push({ subject, criterion });
			}
		}
		if (step.subjects?.some((id) => !asked.some(({ subject }) => subject.id === id)) === true) {
			throw new WorkflowError("BAD_TARGET");
		}
		const open = this.settled(step, await this.corrected(step, asked));
		await (step.by.by === "MODEL"
			? this.model(step, step.by, open, asked.length, progress)
			: this.code(step, step.by, open, progress));
		return asked.flatMap(({ subject, criterion }): Seen[] => {
			const base = { criterion: criterion.key, subject: subject.id };
			const results = this.scopes.get(criterion.key)?.answered.get(subject.id);
			return (
				results?.map((result) => ({
					...base,
					status: result.status,
					...(result.requirement ? { requirement: result.requirement.quote } : {}),
					...("answer" in result ? { answer: result.answer } : {}),
					...("value" in result ? { value: result.value } : {}),
					...("total" in result ? { total: result.total } : {}),
				})) ?? [{ ...base, status: "NOT_CHECKED" }]
			);
		});
	}

	/**
	 * Gives each question the corrections in force. The question is still asked: only the server decides whether
	 * the new answer replaces the correction, and for that it compares the places that the correction rests on.
	 */
	private async corrected({ where }: Step, asked: readonly Asked[]) {
		const all = asked.map((one): Asked => {
			const corrected = this.work.corrections?.filter(
				({ criterion, partType, partKey }) =>
					criterion === one.criterion.key &&
					partType === one.subject.partType &&
					partKey === one.subject.partKey,
			);
			return corrected !== undefined && corrected.length > 0 ? { ...one, corrected } : one;
		});
		const places = new Map(
			all
				.flatMap(({ corrected }) => corrected ?? [])
				.flatMap(({ evidence }) => evidence)
				.map((place) => [[place.item, place.partType, place.partKey].join("|"), place]),
		);
		await Promise.all(
			[...places].map(async ([name, { item, partType, partKey }]) =>
				this.all(
					{
						op: "open",
						item,
						partType,
						...(partKey === undefined ? {} : { partKey }),
					},
					[...where, "corrections", name],
				),
			),
		);
		return all;
	}
	/**
	 * What no evaluator has to see: a rule excludes the subject, or something could not be read. That is no answer, so
	 * the earlier one stays in force.
	 */
	private settled(step: Step, asked: readonly Asked[]) {
		const missing = this.missing();
		return asked.filter((one) => {
			const { subject, criterion } = one;
			const base = {
				criterion: criterion.key,
				subject: refOf(subject),
				quotes: [],
				searched: [],
				findings: [],
			};
			const excluded = step.excluded.find(
				(entry) => entry.subject === subject.id && entry.criterion === criterion.key,
			);
			if (excluded) {
				this.put(one, {
					...base,
					status: "NOT_APPLICABLE",
					explanation: excluded.because,
					outputs: [{ step: step.node, by: "RULE", status: "NOT_APPLICABLE" }],
				});
				return false;
			}
			const bytes = subject.pages.reduce((n, page) => n + sizeOf(page), 0);
			const reason = missing(subject) ?? (bytes > largest ? "RESOURCE_LIMIT" : undefined);
			if (reason !== undefined) {
				this.fail(one, reason);
			}
			return reason === undefined;
		});
	}
	private put({ subject, criterion }: Asked, result: Outcome) {
		this.checks += 1;
		const scope = this.scopes.get(criterion.key);
		const before = scope?.answered.get(subject.id) ?? [];
		scope?.answered.set(subject.id, [...before, { ...result, n: this.checks }]);
		scope?.failed.delete(subject.id);
	}
	private fail({ subject, criterion }: Asked, reason: Reason) {
		this.scopes.get(criterion.key)?.failed.set(subject.id, reason);
	}

	private async model(
		step: Step,
		by: Extract<Step["by"], { by: "MODEL" }>,
		asked: readonly Asked[],
		expected: number,
		progress: Progress,
	) {
		let finished = expected - asked.length;
		let failed = 0;
		const pieces = piecesOf(step.evidence);
		const large = pieces.length > 1;
		const earlier = this.work.earlier.filter(({ criteria }) =>
			criteria.some((key) => step.criteria.includes(key)),
		);
		await Promise.all(
			bundles(asked, callBytes, callQuestions).map(async (bundle, i) => {
				// A part has its own pages, so the large evidence beside it stays behind the read functions.
				const split = large && bundle.every(({ subject }) => subject.partType === undefined);
				const evidence = large
					? step.evidence.map((read) => ({ ...read, pages: [] }))
					: step.evidence;
				const call = this.caller(step, by, earlier, String(i + 1));
				try {
					await (split
						? this.pieces(step, bundle, pieces, call, by.secondLook === true)
						: this.bundle(bundle, evidence, call, by.secondLook === true));
				} catch (error) {
					const reason = code(error);
					if (reason === "STOPPED") {
						throw error;
					}
					for (const one of bundle) {
						this.fail(one, reason);
					}
				}
				for (const { subject, criterion } of bundle) {
					if (this.scopes.get(criterion.key)?.answered.has(subject.id) === true) {
						finished += 1;
					} else {
						failed += 1;
					}
				}
				await progress({ expected, finished, failed, canceled: 0, blocked: 0 });
			}),
		);
	}
	/** Asks once more about the same bundle, with what one request shows. */
	private caller(
		step: Step,
		by: Extract<Step["by"], { by: "MODEL" }>,
		earlier: Work["earlier"],
		part: string,
	) {
		return async (
			name: string,
			asked: readonly Asked[],
			evidence: readonly Evidence[],
			more: { doubted?: Said; pieces?: readonly Said[] } = {},
		): Promise<Look> => {
			const { said, call } = await this.io.ask([...step.where, part, name], {
				role: by.role,
				shown: evidence,
				...(by.tools === false ? { tools: by.tools } : {}),
				form: form({
					evidence,
					earlier,
					asked,
					...(by.instructions === undefined ? {} : { instructions: by.instructions }),
					...(this.work.question === undefined ? {} : { question: this.work.question }),
					...more,
				}),
			});
			return {
				said,
				by: { step: step.node, by: by.by, ...(call === undefined ? {} : { call }) },
			};
		};
	}
	private async bundle(
		asked: readonly Asked[],
		evidence: readonly Evidence[],
		call: ReturnType<Checking["caller"]>,
		twice: boolean,
		more: { pieces?: readonly Said[] } = {},
		name = "first",
	) {
		const first = await call(name, asked, evidence, more);
		let second: Look | undefined;
		if (twice) {
			const keys = new Set(first.said.answers.map((one) => keyOf(one.subject, one.criterion)));
			const again = asked.filter((one) => keys.has(keyOf(one.subject.id, one.criterion.key)));
			second = await call("second", again, evidence, { ...more, doubted: first.said });
		}
		this.take(asked, first.said, (one) => accept(one, first, second));
	}
	/** Every piece of the evidence is asked, and the step says how one answer comes from them. */
	private async pieces(
		step: Step,
		asked: readonly Asked[],
		pieces: readonly Evidence[][],
		call: ReturnType<Checking["caller"]>,
		twice: boolean,
	) {
		const looks = await Promise.all(
			pieces.map(async (piece, i) => {
				const look = await call(`piece-${i + 1}`, asked, piece);
				return { ...look, said: renumbered(look.said, i) };
			}),
		);
		if (step.combine === "WEAKEST") {
			const findings = looks.flatMap(({ said }) => said.findings);
			this.take(asked, { answers: [], findings }, (one) => {
				const every = looks.every(({ said }) =>
					said.answers.some((given) => given.criterion === one.criterion.key),
				);
				const outcome = every ? weakest(one, looks) : undefined;
				return outcome ? [outcome] : [];
			});
			return;
		}
		const saids = looks.map(({ said }) => said);
		await this.bundle(asked, quoted(step.evidence, saids), call, twice, { pieces: saids }, "last");
	}
	private take(asked: readonly Asked[], said: Said, outcomes: (one: Asked) => Outcome[]) {
		const numbers = new Map<number, number>();
		const subjects = new Map(asked.map(({ subject }) => [subject.id, refOf(subject)]));
		for (const one of asked) {
			const results = outcomes(one);
			if (results.length === 0) {
				this.fail(one, "INVALID_ANSWER");
			}
			for (const result of results) {
				this.put(one, {
					...result,
					findings: result.findings.flatMap((n) => this.number(said, n, numbers, subjects) ?? []),
				});
			}
		}
		for (const { n, state } of said.findings) {
			if (state === "RESOLVED") {
				this.number(said, n, numbers, subjects);
			}
		}
	}
	/** The number of the Finding in the result of the run. */
	private number(
		said: Said,
		n: number,
		known: Map<number, number>,
		subjects: ReadonlyMap<string, SubjectRef>,
	) {
		const before = known.get(n);
		if (before !== undefined) {
			return before;
		}
		const finding = said.findings.find((one) => one.n === n);
		const subject = finding && subjects.get(finding.subject);
		if (!finding || !subject) {
			return;
		}
		const next = this.findings.length + 1;
		this.findings.push({ ...finding, subject, n: next });
		known.set(n, next);
		return next;
	}

	/** What the method concludes by itself. The server judges it alone. */
	conclude({ about, quotes = [], searched = [], resolved, ...finding }: Concluded) {
		const subject =
			about === undefined || about === whole
				? { id: whole, version: this.work.revision, pages: [] }
				: [...this.scopes.values()]
						.flatMap(({ found }) => found.subjects)
						.find(({ id }) => id === about);
		if (!subject) {
			throw new WorkflowError("BAD_TARGET");
		}
		const proofs = this.complete(searched);
		if (quotes.length + proofs.length === 0) {
			throw new WorkflowError("UNPROVEN_ABSENCE");
		}
		this.findings.push({
			...finding,
			n: this.findings.length + 1,
			state: resolved ? "RESOLVED" : "ACTIVE",
			subject: refOf(subject),
			quotes,
			searched: proofs,
		});
	}
	private complete(receipts: readonly string[] = []) {
		return this.io
			.receipts()
			.flatMap((receipt) =>
				receipt.status === "complete" && receipts.includes(receipt.id) && !foundWords(receipt)
					? [receipt]
					: [],
			);
	}

	private async code(
		step: Step,
		by: Extract<Step["by"], { by: Code }>,
		asked: readonly Asked[],
		progress: Progress,
	) {
		const evaluator = {
			step: step.node,
			by: by.by,
			...(by.name === undefined ? {} : { name: by.name }),
			...(by.version === undefined ? {} : { version: by.version }),
		};
		for (const one of asked) {
			const { subject, criterion } = one;
			const told = by.told.find(
				(entry) => entry.subject === subject.id && entry.criterion === criterion.key,
			);
			if (!told) {
				this.fail(one, "NO_RESULT");
				continue;
			}
			this.put(one, this.ruled(one, told, evaluator));
		}
		await progress({
			expected: asked.length,
			finished: asked.length,
			failed: 0,
			canceled: 0,
			blocked: 0,
		});
	}
	private ruled(
		{ subject, criterion }: Asked,
		told: ToldBy,
		evaluator: { step: string; by: Code; name?: string; version?: string },
	): Outcome {
		const base = {
			criterion: criterion.key,
			subject: refOf(subject),
			explanation: told.because,
			quotes: told.quotes ?? [],
			searched: this.complete(told.searched),
			findings: [],
		};
		if ("inconclusive" in told) {
			return {
				...base,
				status: "INCONCLUSIVE",
				reason: "NOT_ENOUGH_EVIDENCE",
				outputs: [{ ...evaluator, status: "INCONCLUSIVE" }],
			};
		}
		if (base.searched.length + base.quotes.length === 0) {
			throw new WorkflowError("UNPROVEN_ABSENCE");
		}
		if ("value" in told) {
			const { value, total } = told;
			if (criterion.form !== "MEASUREMENT") {
				throw new WorkflowError("WORKFLOW_FAILED");
			}
			const measured = { value, ...(total === undefined ? {} : { total }) };
			return {
				...base,
				status: "ANSWERED",
				...measured,
				outputs: [{ ...evaluator, status: "ANSWERED", ...measured }],
			};
		}
		const { answer } = told;
		if (
			criterion.form === "MEASUREMENT" ||
			!criterion.options.some((option) => option.key === answer)
		) {
			throw new WorkflowError("WORKFLOW_FAILED");
		}
		return {
			...base,
			status: "ANSWERED",
			answer,
			outputs: [{ ...evaluator, status: "ANSWERED", answer }],
		};
	}

	/** The result of a run whose answers the server refused. */
	nothing(reason: Reason) {
		return new Checking(this.work, this.io).result(reason);
	}
	/** One scope for each criterion of the version, also for one that no step reached. */
	result(failure: Reason | undefined) {
		const scopes = this.work.criteria.map(({ key }): ScopeResult => {
			const scope = this.scopes.get(key);
			if (!scope) {
				return {
					criterion: key,
					complete: false,
					notChecked: [{ reason: failure ?? "NO_RESULT" }],
				};
			}
			const { found, chosen, answered, failed } = scope;
			return {
				criterion: key,
				complete: found.complete,
				notChecked: [
					...found.subjects
						.filter(({ id }) => !answered.has(id))
						.map((subject) => ({
							subject: refOf(subject),
							reason:
								failed.get(subject.id) ??
								(chosen.has(subject.id) ? (failure ?? "NO_RESULT") : ("NOT_SELECTED" as const)),
						})),
					...(found.open === undefined ? [] : [{ reason: found.open }]),
				],
			};
		});
		const some = someOf(scopes);
		if (!some) {
			throw new WorkflowError("WORKFLOW_FAILED");
		}
		return {
			scopes: some,
			checks: [...this.scopes.values()].flatMap(({ answered }) => [...answered.values()].flat()),
			findings: this.findings,
		};
	}
}

interface Listed {
	key: string;
	version: string;
}
function listedOf({ result, receipt }: PinnedRead): Listed[] {
	return (result.state === "candidates" ? result.items : []).flatMap(({ partKey, version }) =>
		partKey === undefined ? [] : [{ key: partKey, version: version ?? receipt.pin.revision }],
	);
}
function pagesByKey(reads: readonly PinnedRead[]) {
	const pages = new Map<string, Page[]>();
	for (const page of reads.flatMap((read) => read.pages)) {
		pages.set(page.partKey, [...(pages.get(page.partKey) ?? []), page]);
	}
	return pages;
}
const lists = (query: Query): query is Extract<Query, { op: "search" }> =>
	query.op === "search" && query.text === "";
/** The part types that the run read to the end, those whose list it has to the end, and the parts it opened by key. */
function reachedBy(all: readonly Receipt[]) {
	const receipts = new Map(
		all
			.filter(({ query, pin }) => query.op !== "find" && query.item === pin.work)
			.map((receipt) => [receipt.id, receipt]),
	);
	const complete = new Set<string>();
	const listed = new Map<string, number>();
	const ended = new Set<string>();
	const opened = new Map<string, Set<string>>();
	for (const { query, scope, status, matches } of receipts.values()) {
		if (lists(query) && query.partKey === undefined) {
			listed.set(scope, (listed.get(scope) ?? 0) + matches);
			if (status === "complete") {
				ended.add(scope);
			}
		} else if (status === "complete" && query.op === "open" && query.partKey !== undefined) {
			opened.set(scope, (opened.get(scope) ?? new Set()).add(query.partKey));
		} else if (status === "complete" && query.op !== "search") {
			complete.add(scope);
		}
	}
	// A listing alone reads nothing, so its type counts only when each part was opened too.
	for (const { query, scope, status } of receipts.values()) {
		const each = (opened.get(scope)?.size ?? 0) >= (listed.get(scope) ?? Number.POSITIVE_INFINITY);
		if (status === "complete" && lists(query) && each) {
			complete.add(scope);
		}
	}
	return { receipts: [...receipts.values()], complete, ended, opened };
}
/** A source that we may not read is no source that we failed to read, and the reader is told which one it was. */
function refusalOf(receipts: readonly Read["receipt"][]): Reason | undefined {
	if (receipts.some(({ status }) => status === "withheld")) {
		return "WITHHELD";
	}
	return receipts.some(({ status }) => status === "unavailable") ? "UNAVAILABLE" : undefined;
}
function openBy(reads: readonly Read[], otherwise?: Reason): Pick<Found, "open"> {
	const open = refusalOf(reads.map(({ receipt }) => receipt)) ?? otherwise;
	return open === undefined ? {} : { open };
}

/** A search for words that found some proves nothing about what is missing. */
const foundWords = ({ query, matches }: Read["receipt"]) =>
	query.op === "search" && query.text !== "" && matches > 0;

/** The evidence in pieces that fit one call. Evidence that fits is one piece. */
function piecesOf(evidence: readonly Evidence[]): Evidence[][] {
	const pieces = [new Map<Read, Page[]>()];
	let left = callBytes;
	for (const read of evidence) {
		for (const page of read.pages) {
			const size = sizeOf(page);
			if (size > left && left < callBytes) {
				pieces.push(new Map());
				left = callBytes;
			}
			const piece = pieces.at(-1);
			piece?.set(read, [...(piece.get(read) ?? []), page]);
			left -= size;
		}
	}
	if (pieces.length === 1) {
		return [[...evidence]];
	}
	const items = evidence.filter((read) => factsOf(read) !== undefined);
	return pieces.map((piece, i) => [
		...items,
		...[...piece].map(([read, pages]) => ({
			...read,
			pages,
			piece: `piece ${i + 1} of ${pieces.length}, so it shows nothing about what is missing`,
		})),
	]);
}
/** The numbers of each piece apart from those of the others. */
function renumbered(said: Said, piece: number): Said {
	const to = (n: number) => piece * 10_000 + n;
	return {
		answers: said.answers.map((one) => ({ ...one, findings: one.findings.map(to) })),
		findings: said.findings.map((one) => ({ ...one, n: to(one.n) })),
	};
}
/** What the pieces quoted, with the lines around it. */
function quoted(evidence: readonly Evidence[], saids: readonly Said[]): Evidence[] {
	const quotes = saids.flatMap(({ answers, findings }) =>
		[...answers, ...findings].flatMap((one) => one.quotes),
	);
	return evidence.map((read) => {
		const pages = read.pages.flatMap(({ id, source, from, to }) => {
			const ranges = quotes
				.filter((quote) => quote.source === source && quote.from <= to && quote.to >= from)
				.map((quote) => ({
					id,
					from: Math.max(from, quote.from - around),
					to: Math.min(to, quote.to + around),
				}))
				.toSorted((one, other) => one.from - other.from);
			const apart: typeof ranges = [];
			for (const range of ranges) {
				const last = apart.at(-1);
				if (last && range.from <= last.to + 1) {
					last.to = Math.max(last.to, range.to);
				} else {
					apart.push(range);
				}
			}
			return apart;
		});
		const selected = selectPages([read], { receipt: read.receipt.id, pages });
		return { ...selected, inPieces: shownWhole(read) };
	});
}
