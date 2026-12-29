/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { addAbortListener } from "node:events";
import { constrainedMemory } from "node:process";
import { z } from "zod";

import { json } from "../lib/core/ipc.ts";
import { canonicalJson } from "../lib/core/json.ts";
import { errorWith, workflowFailure } from "../lib/core/workflow-failure.ts";
import type { Effort, Json, Person, Practice } from "../lib/workflow.ts";
import { answerTo, feedbackPrompt, resultsOf, promptFor } from "./answers.ts";
import { hash, openCapture, type Capture } from "./capture.ts";
import {
	AttemptEndedError,
	JournalFullError,
	type AwayError,
	type AgentTask,
	type Call,
	type CallEnd,
	type Failure,
	type Facts,
	type Reader,
	type Answered,
	type RunReview,
	type WorkflowPackage,
} from "./contract.ts";
import { askedFor, logRecord, refusedRecord, toolRecord } from "./journal-size.ts";
import { contextSize } from "./parts.ts";
import { endsAttempt, PROGRAM_MEMORY, runProgram, type ProgramRequest } from "./program.ts";
import { agentQueue } from "./queue.ts";

type Scope = ReturnType<Capture["scope"]>;

// The server accepts at most one answer for each of 100 readers in one submission.
const MAX_FEEDBACK_READERS = 100;

const workFeedback = z.object({ text: z.string(), notes: z.array(z.object({ text: z.string() })) });
interface WorkFeedback {
	text: string;
	notes: string[];
}

function feedbackData(reader: Reader, onWork?: WorkFeedback) {
	const base = { results: reader.results, said: reader.said };
	if (reader.place === "WORK") {
		return { input: base, asked: base };
	}
	const earlier = reader.earlier ?? [];
	return {
		input: {
			...base,
			earlier,
			...(onWork === undefined ? {} : { onWork: { text: onWork.text, notes: onWork.notes } }),
		},
		asked: {
			...base,
			...(earlier.length > 0 ? { earlier: true } : {}),
			...(onWork === undefined ? {} : { onWork: true }),
		},
	};
}

export const runReview: RunReview = async (input, outside) => {
	const controller = new AbortController();
	const { signal } = controller;
	const stop = (error: AttemptEndedError | AwayError) => controller.abort(error);
	const external = () => {
		const reason: unknown = outside.signal.reason;
		stop(
			endsAttempt(reason)
				? reason
				: new AttemptEndedError("The review attempt ended.", { cause: reason }),
		);
	};
	const removeAbort = addAbortListener(outside.signal, external);
	if (outside.signal.aborted) {
		external();
	}
	const deadline = setTimeout(
		() => stop(new AttemptEndedError("The review deadline elapsed.")),
		Math.max(0, Math.min(2_147_483_647, input.deadline - Date.now())),
	);
	const { server } = outside;
	const sizes = contextSize(
		Math.min(input.models.strong.contextTokens, input.models.quick?.contextTokens ?? Infinity),
	);
	const runQueued = agentQueue(input.limits.agentsAtOnce);
	const memory = constrainedMemory();
	const programs = agentQueue(
		Math.max(
			1,
			Math.min(
				input.limits.agentsAtOnce,
				memory === 0 ? Infinity : Math.floor((memory - 2 * PROGRAM_MEMORY) / PROGRAM_MEMORY),
			),
		),
	);
	const ordinal = new Map<string, number>();
	// A parent waiting for its package workflow must not occupy the last slot that child needs.
	const nested = agentQueue(1);
	const frozen = new Map(Object.entries(input.workflows));
	const trialFailures = new Map<string, Failure>();
	const people = input.people.map(({ id, name, roles }) => ({ id, name, roles }));
	const by = Object.fromEntries(
		input.people.flatMap((person) => person.identities.map((identity) => [identity, person.id])),
	);
	const meters = new Set<(tokens: number) => void>();
	let calls = 0;
	let spent = 0;
	function charge(answer: Answered) {
		spent += answer.tokens;
		for (const meter of meters) {
			meter(spent);
		}
		return answer.value;
	}
	function identify(parent: Call | undefined, what: unknown) {
		const key = hash(canonicalJson([parent?.key, what]));
		const count = ordinal.get(key) ?? 0;
		ordinal.set(key, count + 1);
		return hash(canonicalJson([key, count]));
	}
	function countCall() {
		calls += 1;
		if (calls > Math.min(1000, input.limits.calls)) {
			throw errorWith({ reason: "LIMIT", message: "The review reached its limit of calls." });
		}
	}
	interface Frame {
		practices: readonly Practice[];
		people: readonly Person[];
		scope: Scope;
		row?: { call: Call; id: string };
		agents: Facts["agents"];
		replayed: Facts["read"][number][];
		tokens: number;
		failed?: Failure;
		logs: ReturnType<typeof logRecord>;
	}
	type AgentFrame = Pick<Frame, "practices" | "people" | "row" | "agents" | "tokens">;
	async function end(
		call: Call,
		id: string,
		value: CallEnd,
		task?: Pick<AgentTask, "prompt" | "system" | "schema">,
	) {
		signal.throwIfAborted();
		const stored = await server.end(id, value);
		outside.record?.({
			...call,
			task,
			end: stored ? { ...value, answer: stored.value } : value,
			tokens: stored?.tokens ?? 0,
		});
		return stored;
	}
	async function runAgent(
		message: ProgramRequest,
		frame: AgentFrame,
		scope?: Scope,
		reader?: Reader,
		onWork?: WorkFeedback,
	) {
		const { request } = message;
		if (request.op !== "agent") {
			throw new Error("Expected an agent request.");
		}
		if (reader === undefined && request.reader !== undefined) {
			throw new Error("Only feedback.ts can name a reader.");
		}
		const model = reader === undefined ? (request.model ?? "strong") : "strong";
		if (message.meta.models !== undefined) {
			throw new Error("This workflow cannot call an agent.");
		}
		const phase = phaseOf(message, request.phase);
		const modelSpec = (model === "quick" ? input.models.quick : null) ?? input.models.strong;
		if (reader === undefined) {
			countCall();
		}
		const effort =
			request.effort === undefined
				? (modelSpec.efforts.at(-1) ?? null)
				: nearestEffort(request.effort, modelSpec.efforts);
		const parts = scope?.resolveParts(request.parts ?? []) ?? [];
		const maxBytes =
			contextSize(modelSpec.contextTokens).prompt -
			(request.schema === undefined ? 0 : Buffer.byteLength(JSON.stringify(request.schema)));

		const feedback = reader === undefined ? undefined : feedbackData(reader, onWork);
		const trace = {
			...(reader === undefined
				? promptFor(
						request.prompt,
						parts,
						request.data,
						frame.practices,
						frame.people,
						request.schema !== undefined,
						(await scope?.gaps()) ?? [],
						maxBytes,
					)
				: feedbackPrompt(
						request.prompt,
						input.feedback.style,
						reader.place === "WORK" ? input.feedback.work : input.feedback.page,
						feedback?.input,
						maxBytes,
					)),
			schema: request.schema,
		};
		const asked = askedFor({
			prompt: request.prompt,
			data: feedback?.asked ?? request.data,
			parts: parts.map(({ title, sources, paths, characters }) => ({
				title,
				sources,
				paths,
				characters,
			})),
		});
		if (onWork !== undefined && typeof asked.data === "string") {
			asked.data = { onWork: true };
		}
		const call: Call = {
			key: identify(frame.row?.call, [
				trace.system,
				trace.prompt,
				...(reader === undefined ? [] : [reader.id]),
				request.tools,
				request.schema ?? null,
				modelSpec.id,
				effort,
			]),
			parent: frame.row?.id,
			reader: reader?.id,
			kind: "AGENT",
			phase,
			label: request.label,
			effort: effort ?? undefined,
			model,
			asked,
		};
		const journal = await server.begin(call);
		frame.agents.asked += 1;
		const did = toolRecord();
		function answered(stored: Answered) {
			scope?.observeTools(stored.did ?? did.entries);
			scope?.observeParts(parts);
			frame.tokens += stored.tokens;
			return charge(stored);
		}
		if (journal.answer) {
			return answered(journal.answer);
		}
		let tokens = 0;
		const refused = refusedRecord();

		let accepted: { value: Json } | undefined;
		let answering = false;

		const refuse: AgentTask["refuse"] = (value) => {
			refused.push({ ...value, at: Date.now() });
		};
		const validate = async (value: Json) => {
			message.signal.throwIfAborted();
			if (answering) {
				return { refused: "Finish checking the previous answer first." };
			}
			answering = true;
			try {
				const checked = await answerTo({
					value,
					server,
					row: journal.id,
					reader: reader?.id,
					schema: request.schema,
					size: input.limits.answerBytes,
					practices: frame.practices,
					textPath: scope?.textPath ?? ((path) => path),
					validate: message.check,
				});
				message.signal.throwIfAborted();
				if ("refused" in checked) {
					const reason = checked.refused.toWellFormed();
					refuse({ answer: value, reason });
					return { refused: reason };
				}
				accepted = { value: checked.accepted };
				return checked;
			} catch (error) {
				if (error instanceof AttemptEndedError || (reader === undefined && endsAttempt(error))) {
					stop(error);
				}
				throw error;
			} finally {
				answering = false;
			}
		};
		try {
			const value = await runQueued(message.signal, async () => {
				await server.start(journal.id);
				const output = await abortable(message.signal, async () =>
					outside.runAgent({
						...trace,
						call: journal.id,
						model,
						effort,
						tools: reader === undefined && request.tools,
						answer: validate,
						refuse,
						did: (tool) => {
							const on = tool.tool === "read" ? (scope?.textPath(tool.on) ?? tool.on) : tool.on;
							did.push({ at: Date.now(), ...tool, on });
						},
						maxModelCalls: Math.min(40, input.limits.modelCallsOfAgent),
						signal: message.signal,
					}),
				);
				if (!Number.isSafeInteger(output.tokens) || output.tokens < 0) {
					throw new Error("The agent reported an invalid token count.");
				}
				tokens = output.tokens;
				if (
					accepted === undefined ||
					canonicalJson(accepted.value) !== canonicalJson(output.answer)
				) {
					throw errorWith({
						reason: "MODEL_FAILED",
						message: "The agent ended without an accepted answer.",
					});
				}
				return accepted.value;
			});
			const stored = await end(
				call,
				journal.id,
				{
					answer: value,
					refused: refused.entries,
					tokens,
					did: did.entries,
				},
				trace,
			);
			if (stored === undefined) {
				throw new Error("The server returned no stored answer.");
			}
			return answered(stored);
		} catch (error) {
			if (error instanceof AttemptEndedError || (reader === undefined && endsAttempt(error))) {
				stop(error);
				throw error;
			}
			scope?.observeTools(did.entries);
			frame.agents.failed += 1;
			const failure = workflowFailure(error, message.at);
			await end(call, journal.id, { failure, refused: refused.entries, did: did.entries }, trace);
			throw errorWith(failure);
		}
	}

	const open = new Set(input.practices.map((p) => p.key));
	// A failed practice workflow has a step. Failures of the review itself still need one.
	const failures = new Map<string, Failure | string>();
	const missing: Failure = {
		reason: "WORKFLOW_FAILED",
		message: "The workflow gave no result for this practice",
	};
	const reports = new Map<string, Facts>();
	let capture: Capture;
	function frameFor(
		practices: readonly Practice[],
		selected: readonly Person[],
		row?: Frame["row"],
	): Frame {
		const sources = [...new Set(practices.flatMap((p) => p.sources.map((s) => s.kind)))];
		return {
			practices,
			people: selected,
			row,
			scope: capture.scope(sources, input.kind, input.item, sizes.part, by),
			agents: { asked: 0, failed: 0 },
			replayed: [],
			tokens: 0,
			logs: logRecord(),
		};
	}
	async function facts(frame: Frame): Promise<Facts> {
		return {
			agents: frame.agents,
			read: combinedReads(await frame.scope.reads(), frame.replayed),
			notCaptured: await frame.scope.gaps(),
		};
	}
	async function save(value: Json, frame: Frame) {
		const groups = Map.groupBy(resultsOf(value, frame.practices), (r) => r.practice);
		for (const [key, results] of groups) {
			signal.throwIfAborted();
			try {
				await server.save(key, { results, facts: reports.get(key) ?? (await facts(frame)) });
			} catch (error) {
				if (endsAttempt(error) || signal.aborted) {
					throw error;
				}
				failures.set(key, workflowFailure(error));
				continue;
			}
			open.delete(key);
		}
	}
	async function workflow(parent: Frame, pack: WorkflowPackage, message: ProgramRequest) {
		const { request } = message;
		if (request.op !== "workflow") {
			throw new Error("Expected a workflow.");
		}
		countCall();
		const { name, args, schema } = request;
		const practices =
			request.practices?.map((key) => {
				const practice = parent.practices.find((p) => p.key === key);
				if (!practice) {
					throw new Error(`Unknown practice ${key}.`);
				}
				return practice;
			}) ?? parent.practices;
		const selected =
			request.people?.map((id) => {
				const person = parent.people.find((p) => p.id === id);
				if (!person) {
					throw new Error(`Unknown person ${id}.`);
				}
				return person;
			}) ?? parent.people;
		const asked = {
			workflow: name,
			practices: practices.map((p) => p.key),
			people: selected.map((p) => p.id),
			args,
		};
		const call: Call = {
			kind: "WORKFLOW",
			key: identify(parent.row?.call, [asked, schema]),
			parent: parent.row?.id,
			phase: phaseOf(message, request.phase),
			label: request.label ?? name,
			asked,
		};
		const root = !parent.row;
		const row = await server.begin(call);
		const frame = frameFor(practices, selected, { id: row.id, call });
		const remember = (report: Facts, failedStepId?: string) => {
			if (root) {
				for (const p of practices) {
					reports.set(p.key, report);
					const failure = failedStepId ?? frame.failed;
					if (failure !== undefined) {
						failures.set(p.key, failure);
					}
				}
			} else {
				for (const path of frame.scope.observations) {
					parent.scope.observations.add(path);
				}
				for (const key of frame.scope.seen) {
					parent.scope.seen.add(key);
				}
				parent.agents.asked += report.agents.asked;
				parent.agents.failed += report.agents.failed;
			}
		};
		if (row.answer) {
			if (row.answer.facts) {
				remember(row.answer.facts);
				if (!root) {
					parent.replayed.push(...row.answer.facts.read);
				}
			}
			parent.tokens += row.answer.tokens;
			return charge(row.answer);
		}
		const queue = root ? programs : nested;
		return queue(message.signal, async () => {
			await server.start(row.id);
			let answer: Json;
			try {
				const file = root ? "workflow.ts" : `workflows/${name}/workflow.ts`;
				const source = root ? frozen.get(name) : pack;
				if (!source || !Object.hasOwn(source.files, file) || (!root && !/^[\w-]+$/u.test(name))) {
					throw new Error(`Unknown workflow ${name}.`);
				}
				const rejected = trialFailures.get(name);
				if (root && rejected) {
					throw errorWith(rejected);
				}
				const value = await program(source, file, frame, args, message.signal);
				if (schema === undefined) {
					const results = resultsOf(value, practices);
					if (root && results.length === 0) {
						throw errorWith(frame.failed ?? missing);
					}
					answer = json.parse(results);
				} else {
					const check = await message.check(value);
					if (check.malformed !== undefined) {
						throw new Error(check.malformed);
					}
					answer = value;
				}
			} catch (error) {
				if (endsAttempt(error) || signal.aborted) {
					throw error;
				}
				const failure = workflowFailure(error, message.at);
				const report = await facts(frame);
				await close({ failure, facts: report });
				remember(report, row.id);
				throw errorWith(failure);
			}
			const report = await facts(frame);
			const stored = await close({ answer, facts: report, tokens: frame.tokens });
			if (!stored) {
				throw new Error("The server returned no stored workflow result.");
			}
			remember(stored.facts ?? report);
			return stored.value;
		});
		async function close(value: CallEnd) {
			parent.tokens += frame.tokens;
			if (frame.logs.entries.length > 0) {
				await server.log(row.id, frame.logs.entries);
			}
			return end(call, row.id, value);
		}
	}
	async function program(
		pack: WorkflowPackage,
		file: string,
		frame: Frame,
		args: Json | undefined,
		programSignal: AbortSignal,
	) {
		const { scope } = frame;
		const initial = await scope.initial();
		const root = !frame.row;
		return runProgram(
			{
				code: pack.files,
				file,
				root,
				args: json.parse({
					practices: frame.practices,
					people: frame.people,
					...(args === undefined ? {} : { args }),
				}),
				kind: input.kind,
				name: input.name,
				by,
				spent,
				budget: input.budget,
				dataBytes: Math.max(1000, sizes.prompt - 4096),
				...initial,
				item: input.item,
			},
			{
				signal: programSignal,
				meters,
				stop,
				mark: (path) => scope.mark(path),
				markChange: (paths) => scope.markChange(paths),
				log: (text, failure) => {
					frame.logs.push({ at: Date.now(), text });
					frame.failed ??= failure;
				},
				request: async (message) => {
					const { request } = message;
					switch (request.op) {
						case "save": {
							if (!root) {
								throw new Error("Only review.ts can save results.");
							}
							await save(request.results, frame);
							return null;
						}
						case "workflow": {
							if (file !== "workflow.ts") {
								throw new Error("A package workflow cannot call another workflow.");
							}
							return workflow(frame, pack, message);
						}
						case "agent": {
							return runAgent(message, frame, scope);
						}
						case "record": {
							return scope.record(request.name);
						}
						case "file": {
							return scope.file(request.path);
						}
						case "grep": {
							return scope.grep(request.pattern, request.flags, message.signal);
						}
						case "paths": {
							return scope.paths(request.sources);
						}
						case "parts": {
							return scope.parts(request.sources, request.files, message.signal);
						}
					}
				},
			},
		);
	}
	async function recordFailure(failure: Failure, practices: string[]) {
		// The review owns the save. A practice workflow can already have a stored answer.
		const asked = { workflow: "review", practices, people: [] };
		const call: Call = {
			kind: "WORKFLOW",
			key: identify(undefined, ["review failure", asked]),
			label: "Review",
			asked,
		};
		let row;
		try {
			row = await server.begin(call);
		} catch (error) {
			if (!(error instanceof JournalFullError)) {
				throw error;
			}
			// Calls from an earlier attempt can fill the journal before this one reaches its limit.
			return { unrecordedFailure: failure.reason };
		}
		await server.start(row.id);
		await end(call, row.id, { failure });
		return { failedStepId: row.id };
	}
	async function checkTrial() {
		if (!input.trial) {
			return;
		}
		const { checkTypes } = await import("./type-check.ts");
		for (const [name, files] of Object.entries(input.workflows)) {
			const failure = checkTypes(files);
			if (failure !== undefined) {
				trialFailures.set(name, failure);
			}
		}
	}

	async function writeFeedback(feedbackSignal: AbortSignal) {
		try {
			const readers = input.feedback.enabled ? await server.readers() : [];
			if (readers.length > MAX_FEEDBACK_READERS) {
				await server.feedback({
					failure: { reason: "LIMIT", message: "The review has too many feedback readers." },
				});
				return;
			}
			if (readers.length === 0) {
				await server.feedback({ pieces: [] });
				return;
			}
			const byId = new Map(readers.map((reader) => [reader.id, reader]));
			const called = new Set<string>();
			const pieces = new Map<string, Json>();
			const workByPerson = new Map<string, WorkFeedback>();
			const frame: AgentFrame = {
				practices: [],
				people: [],
				agents: { asked: 0, failed: 0 },
				tokens: 0,
			};
			await runProgram(
				{
					code: { "feedback.ts": input.feedback.code },
					file: "feedback.ts",
					args: json.parse({
						readers: readers.map(({ id, person, place }) => ({ id, person, place })),
					}),
					root: false,
					kind: input.kind,
					name: "Feedback",
					by: {},
					spent,
					budget: input.budget,
					dataBytes: 0,
					primary: null,
					item: null,
					diff: null,
				},
				{
					signal: feedbackSignal,
					meters,
					stop,
					mark: () => undefined,
					markChange: () => undefined,
					log: () => undefined,
					request: async (message) => {
						const { request } = message;
						if (
							request.op !== "agent" ||
							request.reader === undefined ||
							request.schema === undefined ||
							request.data !== undefined ||
							request.parts !== undefined ||
							request.tools
						) {
							throw new Error("Feedback requires one reader and an answer schema.");
						}
						const reader = byId.get(request.reader);
						if (reader === undefined || called.has(reader.id)) {
							throw new Error("Choose a reader that has not been called.");
						}
						called.add(reader.id);
						try {
							const onWork = reader.place === "PAGE" ? workByPerson.get(reader.person) : undefined;
							const answer = await runAgent(message, frame, undefined, reader, onWork);
							pieces.set(reader.id, answer);
							if (reader.place === "WORK") {
								const work = workFeedback.safeParse(answer).data;
								if (work !== undefined) {
									workByPerson.set(reader.person, {
										text: work.text,
										notes: work.notes.map((note) => note.text),
									});
								}
							}
						} catch (error) {
							if (error instanceof AttemptEndedError) {
								throw error;
							}
							// Keep model errors and corrections in the reader's own journal call.
						}
						return null;
					},
				},
			).catch((error: unknown) => {
				if (pieces.size === 0 || !feedbackSignal.aborted || signal.aborted) {
					throw error;
				}
			});
			if (pieces.size === 0) {
				throw new Error("No reader received an answer.");
			}
			await server.feedback({
				pieces: readers.flatMap(({ id }) =>
					pieces.has(id) ? [{ reader: id, answer: pieces.get(id) ?? null }] : [],
				),
			});
		} catch (error) {
			signal.throwIfAborted();
			if (error instanceof AttemptEndedError) {
				throw error;
			}
			await server.feedback({
				failure: feedbackSignal.aborted
					? { reason: "TIME", message: "The feedback deadline elapsed." }
					: { reason: "WORKFLOW_FAILED", message: "The workflow could not write feedback." },
			});
		}
	}

	try {
		signal.throwIfAborted();
		const remaining = Math.max(0, Math.min(2_147_483_647, input.deadline - Date.now()));
		// Leave time in the feedback claim for the last write and the attempt's end.
		const reserve =
			input.feedback.enabled && !input.feedback.measuring
				? Math.min(180_000, Math.floor(remaining / 4))
				: 0;
		if (open.size > 0) {
			const measure = reserve > 0 ? AbortSignal.timeout(remaining - reserve) : undefined;
			const reviewSignal = measure === undefined ? signal : AbortSignal.any([signal, measure]);
			capture = await openCapture(outside.folder);
			await checkTrial();
			const reviewFrame = frameFor(input.practices, people);
			try {
				const value = await program(
					input.review,
					"workflow.ts",
					reviewFrame,
					undefined,
					reviewSignal,
				);
				await save(value, reviewFrame);
			} catch (error) {
				if (endsAttempt(error) || signal.aborted) {
					throw error;
				}
				reviewFrame.failed =
					measure?.aborted === true
						? { reason: "TIME", message: "The review reached the time reserved for feedback." }
						: workflowFailure(error);
			}
			const pending = Map.groupBy(
				open,
				(key) =>
					failures.get(key) ?? (reports.has(key) ? undefined : reviewFrame.failed) ?? missing,
			);
			for (const [failure, practices] of pending) {
				signal.throwIfAborted();
				const outcome =
					typeof failure === "string"
						? { failedStepId: failure }
						: await recordFailure(failure, practices);
				for (const key of practices) {
					signal.throwIfAborted();
					await server.save(key, outcome);
				}
			}
		}
		const flush = Math.min(30_000, Math.floor(reserve / 5));
		const feedbackTime = Math.max(0, Math.min(remaining, input.deadline - Date.now() - flush));
		if (!input.feedback.measuring) {
			await writeFeedback(AbortSignal.any([signal, AbortSignal.timeout(feedbackTime)]));
		}
		signal.throwIfAborted();
		await server.finish();
	} catch (error) {
		if (signal.aborted) {
			throw signal.reason;
		}
		throw error;
	} finally {
		clearTimeout(deadline);
		removeAbort[Symbol.dispose]();
	}
};

function phaseOf(message: ProgramRequest, requested: string | undefined) {
	const { phases } = message.meta;
	const phase = requested ?? (phases.length === 1 ? phases[0]?.title : undefined);
	if (phase === undefined && phases.length > 1) {
		throw new Error("Choose a phase from meta.");
	}
	if (phase !== undefined && !phases.some(({ title }) => title === phase)) {
		throw new Error(`The phase ${phase} is absent from meta.`);
	}
	return phase;
}

function nearestEffort(requested: Effort, available: readonly Effort[]): Effort | null {
	const choices = ["low", "medium", "high"] as const;
	const position = choices.indexOf(requested);
	return (
		available.toSorted(
			(a, b) => Math.abs(choices.indexOf(a) - position) - Math.abs(choices.indexOf(b) - position),
		)[0] ?? null
	);
}

async function abortable<T>(signal: AbortSignal, run: () => Promise<T>): Promise<T> {
	signal.throwIfAborted();
	const stopped = Promise.withResolvers<never>();
	const subscription = addAbortListener(signal, () => stopped.reject(signal.reason));
	try {
		return await Promise.race([run(), stopped.promise]);
	} finally {
		subscription[Symbol.dispose]();
	}
}

function combinedReads(live: Facts["read"], replayed: Facts["read"]): Facts["read"] {
	const totals = new Map(live.map((entry) => [entry.source, entry]));
	for (const saved of replayed) {
		const current = totals.get(saved.source);
		if (!current) {
			totals.set(saved.source, saved);
			continue;
		}
		const left = current.missed ?? [];
		const right = saved.missed ?? [];
		// A truncated list cannot establish which reads overlap. Keep the larger proven count.
		if (left.length !== current.of - current.read || right.length !== saved.of - saved.read) {
			if (saved.read > current.read) {
				totals.set(saved.source, saved);
			}
			continue;
		}
		const missed = left.filter((name) => right.includes(name));
		totals.set(saved.source, {
			source: saved.source,
			of: saved.of,
			read: saved.of - missed.length,
			...(missed.length > 0 ? { missed } : {}),
		});
	}
	return [...totals.values()];
}
