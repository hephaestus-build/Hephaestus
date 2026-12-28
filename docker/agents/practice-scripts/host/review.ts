/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { addAbortListener } from "node:events";
import nodePath from "node:path";
import { constrainedMemory } from "node:process";

import { json } from "../lib/core/ipc.ts";
import { canonicalJson } from "../lib/core/json.ts";
import { errorWith, workflowFailure } from "../lib/core/workflow-failure.ts";
import { result } from "../lib/result.ts";
import type { Effort, Json } from "../lib/workflow.ts";
import { answerTo, keepOrigins, promptFor } from "./answers.ts";
import { hash, openCapture, type Capture } from "./capture.ts";
import {
	AttemptEndedError,
	type AwayError,
	type AgentTask,
	type Call,
	type CallEnd,
	type Failure,
	type ReviewPractice,
	type RunReview,
	type WorkflowPackage,
} from "./contract.ts";
import { askedFor, bytesOf, logRecord, refusedRecord, toolRecord } from "./journal-size.ts";
import { contextSize } from "./parts.ts";
import { needsPlaceNames, placeNameFault } from "./place-names.ts";
import { endsAttempt, PROGRAM_MEMORY, runProgram, type ProgramRequest } from "./program.ts";
import { agentQueue } from "./queue.ts";

type Scope = ReturnType<Capture["scope"]>;

const MAX_AGENTS_IN_PRACTICE = 200;
// Reserve a program for review.ts and two 256 MiB tool processes outside this pool.
const RESERVED_MEMORY = PROGRAM_MEMORY + 512 * 1024 * 1024;
const PACKAGE_NAME = /^[a-zA-Z0-9_-]+$/u;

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
				memory === 0 ? Infinity : Math.floor((memory - RESERVED_MEMORY) / PROGRAM_MEMORY),
			),
		),
	);
	const ordinal = new Map<string, number>();
	const practices = new Map(input.practices.map((practice) => [practice.key, practice]));
	const trialFailures = new Map<string, Failure>();
	const origins = new Map<string, Set<string>>();
	const handled = new Map<string, { scope: Scope; result?: Json }>();
	const agentsOf = new Map<string, number>();
	let calls = 0;
	const dataBytes = Math.max(1000, sizes.prompt - 4096);

	function identify(
		practice: string,
		parent: Call | undefined,
		branch: string | undefined,
		identity: Json,
	) {
		signal.throwIfAborted();

		const inputDigest = hash(canonicalJson([practice, identity]));
		const base = canonicalJson([inputDigest, parent?.key ?? "", branch ?? ""]);
		const count = ordinal.get(base) ?? 0;
		ordinal.set(base, count + 1);
		return { input: inputDigest, key: hash(canonicalJson([base, count])) };
	}

	async function end(
		call: Call,
		id: string,
		value: CallEnd,
		tokens: number,
		task?: Pick<AgentTask, "prompt" | "system" | "schema">,
	) {
		signal.throwIfAborted();
		const stored = await server.end(id, value);
		const recorded =
			stored === undefined || !("answer" in value)
				? value
				: { ...value, answer: stored.value, searched: stored.searched, tokens: stored.tokens };
		outside.record?.({ ...call, task, end: recorded, tokens: stored?.tokens ?? tokens });
		return stored;
	}

	async function runAgent(
		message: ProgramRequest,
		parent: Call,
		parentId: string,
		practice: ReviewPractice,
		scope: Scope,
	) {
		const { request } = message;
		if (request.op !== "agent") {
			throw new Error("Expected an agent request.");
		}
		const model = request.model ?? "strong";
		if (message.meta.models !== undefined || message.practiceMeta.models !== undefined) {
			throw new Error("This workflow cannot call an agent.");
		}
		const phase = phaseOf(message, request.phase);
		const modelSpec = (model === "quick" ? input.models.quick : null) ?? input.models.strong;
		const count = (agentsOf.get(practice.key) ?? 0) + 1;
		agentsOf.set(practice.key, count);
		if (count > MAX_AGENTS_IN_PRACTICE || (calls += 1) > input.limits.calls) {
			const why =
				count > MAX_AGENTS_IN_PRACTICE
					? `The practice reached its limit of ${MAX_AGENTS_IN_PRACTICE} agents.`
					: "The review reached its call limit.";
			throw errorWith({ reason: "LIMIT", message: why });
		}
		const effort =
			request.effort === undefined
				? (modelSpec.efforts.at(-1) ?? null)
				: nearestEffort(request.effort, modelSpec.efforts);
		const parts = scope.resolveParts(request.parts);
		const placeNames = needsPlaceNames(input.kind);
		const trace = {
			...promptFor(
				request.prompt,
				parts,
				request.data,
				practice.person,
				request.schema !== undefined,
				await scope.gaps(),
				contextSize(modelSpec.contextTokens).prompt -
					(request.schema === undefined ? 0 : Buffer.byteLength(JSON.stringify(request.schema))),
				placeNames,
			),
			schema: request.schema,
		};
		const call: Call = {
			...identify(practice.key, parent, message.branch, [
				trace.system,
				trace.prompt,
				request.tools,
				request.schema ?? null,
				modelSpec.id,
				effort,
			]),
			parent: parentId,
			kind: "AGENT",
			phase,
			label: request.label,
			branch: message.branch,
			effort: effort ?? undefined,
			practice: practice.key,
			model,
			asked: askedFor({
				prompt: request.prompt,
				data:
					request.data === undefined
						? undefined
						: keepOrigins(request.data, origins.get(practice.key)),
				decides: request.decides,
				parts: parts.map(({ title, sources, paths, characters }) => ({
					title,
					sources,
					paths,
					characters,
				})),
			}),
		};
		const acceptedIds = origins.get(practice.key) ?? new Set<string>();
		origins.set(practice.key, acceptedIds);
		const journal = await server.begin(call);
		let searched = new Set<string>();
		let tokens = 0;
		const refused = refusedRecord();
		const did = toolRecord();
		let accepted: { value: Json } | undefined;
		let answering = false;
		let triedPlaceNames = false;
		const refuse: AgentTask["refuse"] = (value) => {
			refused.push({ ...value, at: Date.now() });
		};
		const validate = async (value: Json, replay = false) => {
			message.signal.throwIfAborted();
			if (answering) {
				return { refused: "Finish checking the previous answer first." };
			}
			answering = true;
			try {
				const checked = await answerTo({
					value,
					server,
					practice: practice.key,
					row: journal.id,
					schema: request.schema,
					size: input.limits.answerBytes,
					searched: [...scope.searches(), ...searched],
					validate: message.check,
				});
				message.signal.throwIfAborted();
				if ("refused" in checked) {
					const reason = checked.refused.toWellFormed();
					refuse({ answer: value, reason });
					return { refused: reason };
				}
				if (!replay && placeNames && !triedPlaceNames && request.schema !== undefined) {
					const fault = await placeNameFault(request.schema, checked.accepted, scope);
					message.signal.throwIfAborted();
					if (fault !== null) {
						triedPlaceNames = true;
						refuse({ answer: value, reason: fault });
						return { refused: fault };
					}
				}
				accepted = { value: checked.accepted };
				return checked;
			} catch (error) {
				if (endsAttempt(error)) {
					stop(error);
				}
				throw error;
			} finally {
				answering = false;
			}
		};
		try {
			if (journal.answer !== undefined) {
				searched = new Set(journal.answer.searched);
				const checked = await validate(journal.answer.value, true);
				if ("accepted" in checked) {
					scope.observeParts(parts, [...searched]);
					acceptedIds.add(journal.id);
					return journal.answer;
				}
				searched.clear();
			}
			const value = await runQueued(message.signal, async () => {
				await server.start(journal.id);
				const output = await abortable(message.signal, async () =>
					outside.runAgent({
						...trace,
						...(outside.toolSet === undefined ? {} : { toolSet: outside.toolSet }),
						call: journal.id,
						practice: practice.key,
						model,
						effort,
						reads: request.tools ? { sources: scope.sources } : false,
						answer: validate,
						refuse,
						run: async (code) => runTool(code, practice, message.signal, request.tools),
						did: (tool) => {
							did.push({ at: Date.now(), ...tool });
						},
						searchedWhole: (pattern) => {
							if (
								input.scope === "ITEM" &&
								request.tools &&
								scope.sources.includes("scm.repository.tree")
							) {
								searched.add(pattern);
							}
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
					searched: [...searched],
					tokens,
					did: did.entries,
				},
				tokens,
				trace,
			);
			if (stored === undefined) {
				throw new Error("The server returned no stored answer.");
			}
			scope.observeParts(parts, stored.searched ?? []);
			acceptedIds.add(journal.id);
			return stored;
		} catch (error) {
			if (endsAttempt(error)) {
				stop(error);
				throw error;
			}
			const failure = workflowFailure(error, message.at);
			await end(
				call,
				journal.id,
				{ failure, refused: refused.entries, did: did.entries },
				tokens,
				trace,
			);
			throw errorWith(failure);
		}
	}

	const capture = (async () => {
		signal.throwIfAborted();
		return openCapture(outside.folder);
	})();

	interface Frame {
		call: Call;
		id: string;
		scope: Scope;
		practice: ReviewPractice;
		logs: ReturnType<typeof logRecord>;
		logged?: number;
		logTimer?: ReturnType<typeof setTimeout>;
		logging?: Promise<void>;
		logError?: Error;
	}
	function flushLog(frame: Frame) {
		clearTimeout(frame.logTimer);
		frame.logTimer = undefined;
		const lines = [...frame.logs.entries];
		if (signal.aborted || lines.length === (frame.logged ?? 0)) {
			return;
		}
		frame.logged = lines.length;
		const prior = frame.logging;
		frame.logging = (async () => {
			await prior;
			if (signal.aborted) {
				return;
			}
			try {
				await server.log(frame.id, lines);
			} catch (error) {
				frame.logError =
					error instanceof Error
						? error
						: new Error("The server could not save the log.", { cause: error });
				if (endsAttempt(error)) {
					stop(error);
				}
			}
		})();
	}
	const log = (frame: Frame | undefined, text: string) => {
		if (frame === undefined || !frame.logs.push({ at: Date.now(), text })) {
			return;
		}
		frame.logTimer ??= setTimeout(() => flushLog(frame), 250);
	};
	async function close(frame: Frame, value: CallEnd) {
		signal.throwIfAborted();
		flushLog(frame);
		await frame.logging;
		if (frame.logError !== undefined) {
			throw frame.logError;
		}
		return end(frame.call, frame.id, { ...value, read: frame.scope.snapshot() }, 0);
	}
	async function program(
		pack: WorkflowPackage,
		args: Json,
		programSignal: AbortSignal,
		frame?: Frame,
		tool = false,
	): Promise<Json> {
		const root = frame === undefined;
		const initial = await frame?.scope.initial();
		const sessions = new Map<string, Frame>();
		function workScope() {
			if (frame === undefined) {
				throw new Error("review.ts cannot read the work.");
			}
			return frame.scope;
		}
		async function route(message: ProgramRequest) {
			const { request } = message;
			const owner = message.session === undefined ? frame : sessions.get(message.session);
			if (message.session !== undefined && owner === undefined) {
				throw new Error("The workflow has no open call.");
			}
			switch (request.op) {
				case "review": {
					if (!root) {
						throw new Error("Only review.ts can start a practice.");
					}
					const practice = practices.get(request.practice);
					if (practice === undefined) {
						throw new Error("The review has no such practice.");
					}
					return runPractice(practice, message, phaseOf(message, request.phase), request.label);
				}
				case "save": {
					if (!root) {
						throw new Error("Only review.ts can save a result.");
					}
					const read = handled.get(request.practice);
					if (!practices.has(request.practice)) {
						throw new Error("The review has no such practice.");
					}
					const parsed = result.safeParse(request.result);
					if (request.failure !== undefined) {
						await server.save(request.practice, { failure: request.failure });
					} else if (parsed.success && read !== undefined) {
						await server.save(request.practice, {
							result: parsed.data,
							read: read.scope.snapshot(),
						});
					} else {
						await server.save(request.practice, {
							failure: {
								reason: "WORKFLOW_FAILED",
								message: "The workflow returned an invalid result.",
							},
						});
					}
					return null;
				}
				case "workflow": {
					if (frame === undefined || message.session !== undefined || tool) {
						throw new Error("A practice may call a workflow one level deep.");
					}
					const file = `workflows/${request.name}/workflow.ts`;
					if (!PACKAGE_NAME.test(request.name) || !Object.hasOwn(pack.files, file)) {
						throw new Error(`The package has no workflow ${request.name}.`);
					}
					const call: Call = {
						...identify(frame.practice.key, frame.call, message.branch, [
							request.name,
							request.args ?? null,
						]),
						parent: frame.id,
						kind: "WORKFLOW",
						practice: frame.practice.key,
						phase: phaseOf(message, request.phase),
						label: request.label ?? request.name,
						branch: message.branch,
					};
					const row = await server.begin(call);
					await server.start(row.id);
					sessions.set(row.id, {
						practice: frame.practice,
						scope: frame.scope,
						call,
						id: row.id,
						logs: logRecord(),
					});
					return row.id;
				}
				case "workflow-end": {
					const child = sessions.get(request.session);
					if (child === undefined) {
						throw new Error("The workflow has no open call.");
					}
					await close(
						child,
						request.failure === undefined
							? { answer: keepOrigins(request.result ?? null, origins.get(child.practice.key)) }
							: { failure: request.failure },
					);
					sessions.delete(request.session);
					return null;
				}
				case "agent": {
					if (owner === undefined || tool) {
						throw new Error("This process cannot call an agent.");
					}
					return runAgent(message, owner.call, owner.id, owner.practice, owner.scope);
				}
				case "record": {
					return workScope().record(request.name);
				}
				case "file": {
					return workScope().file(request.path);
				}
				case "grep": {
					return workScope().grep(request.pattern, request.flags, message.signal);
				}
				case "paths": {
					return workScope().paths(request.sources);
				}
				case "parts": {
					return workScope().parts(request.sources, request.files, message.signal);
				}
			}
		}
		try {
			return await runProgram(
				{
					code: pack.files,
					file: "workflow.ts",
					args,
					root,
					kind: input.kind,
					name: input.name,
					person: frame?.practice.person ?? null,
					identities: frame?.practice.identities ?? [],
					practice:
						frame === undefined
							? undefined
							: {
									key: frame.practice.key,
									name: frame.practice.name,
									text: frame.practice.text,
									person: frame.practice.person,
									sources: frame.practice.sources,
								},
					run: tool,
					primary: initial?.primary ?? null,
					item: initial?.itemEvidence === undefined ? null : input.item,
					itemEvidence: initial?.itemEvidence,
					diff: initial?.diff ?? null,
					listedPaths: initial?.listedPaths,
					budget: frame?.practice.budget ?? null,
					dataBytes,
				},
				{
					signal: programSignal,
					log: (text, session) => {
						if (!tool) {
							log(session === undefined ? frame : sessions.get(session), text);
						}
					},
					mark: (path) => workScope().mark(path),
					markListed: () => workScope().markListed(),
					markChange: (paths) => workScope().markChange(paths),
					stop,
					request: route,
				},
			);
		} catch (error) {
			if (!signal.aborted && !tool) {
				for (const child of sessions.values()) {
					await close(child, { failure: workflowFailure(error) });
				}
			}
			throw error;
		}
	}
	async function runPractice(
		practice: ReviewPractice,
		message: ProgramRequest,
		phase?: string,
		label?: string,
	) {
		const rejected = trialFailures.get(practice.workflow);
		if (rejected !== undefined) {
			throw errorWith(rejected);
		}
		const frozen = Object.hasOwn(input.workflows, practice.workflow)
			? input.workflows[practice.workflow]
			: undefined;
		if (frozen === undefined) {
			throw new Error(`The workflow ${practice.workflow} was not frozen with the review.`);
		}
		const work = await capture;
		const scope = work.scope(practice, input.kind, input.item, sizes.part);
		handled.set(practice.key, { scope });
		const call: Call = {
			...identify(practice.key, undefined, practice.key, [practice.workflow]),
			kind: "WORKFLOW",
			practice: practice.key,
			phase,
			label: label ?? practice.name,
			branch: message.branch,
		};
		const row = await server.begin(call);
		const frame: Frame = { call, id: row.id, scope, practice, logs: logRecord() };
		return programs(message.signal, async () => {
			await server.start(row.id);
			let value: Json;
			try {
				const { key, name, text, person, sources } = practice;
				value = await program(
					frozen,
					json.parse({ practice: { key, name, text, person, sources } }),
					message.signal,
					frame,
				);
			} catch (error) {
				if (endsAttempt(error)) {
					stop(error);
					throw error;
				}
				const failure = workflowFailure(error, message.at);
				await close(frame, { failure });
				throw errorWith(failure);
			}
			const stored = await close(frame, { answer: keepOrigins(value, origins.get(practice.key)) });
			if (stored === undefined) {
				throw new Error("The server returned no stored workflow result.");
			}
			return stored.value;
		});
	}

	async function checkTrial() {
		if (!input.trial) {
			return;
		}
		const module: unknown = await import(`./type-check${nodePath.extname(import.meta.filename)}`);
		if (
			typeof module !== "object" ||
			module === null ||
			!("checkTypes" in module) ||
			typeof module.checkTypes !== "function"
		) {
			throw new Error("The workflow type checker is unavailable.");
		}
		// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- This module is loaded only during a trial.
		const checkTypes = module.checkTypes as (files: WorkflowPackage) => Failure | undefined;
		for (const [name, files] of Object.entries(input.workflows)) {
			const failure = checkTypes(files);
			if (failure !== undefined) {
				trialFailures.set(name, failure);
			}
		}
	}

	const toolQueue = agentQueue(2);
	async function runTool(
		code: string,
		practice: ReviewPractice,
		programSignal: AbortSignal,
		tools: boolean,
	) {
		if (!tools) {
			return { error: "This agent has no work tools." };
		}
		if (Buffer.byteLength(code) > 32_768) {
			return { error: "The program is too large." };
		}
		return toolQueue(programSignal, async () => {
			const work = await capture;
			const scope = work.scope(practice, input.kind, input.item, sizes.part);
			const pack: WorkflowPackage = {
				digest: "",
				files: {
					"workflow.ts": `export default async ({ work }) => {\n${code}\n};\nexport const meta = { name: "Run", phases: [], models: [] };`,
				},
			};
			const frame: Frame = {
				call: { input: "", key: "", kind: "WORKFLOW" },
				id: "",
				scope,
				practice,
				logs: logRecord(),
			};
			try {
				const value = await program(
					pack,
					null,
					AbortSignal.any([programSignal, AbortSignal.timeout(20_000)]),
					frame,
					true,
				);
				return bytesOf(value) > 32_768 ? { error: "The run answer exceeds 32 KB." } : { value };
			} catch (error) {
				const failure = workflowFailure(error, "workflow.ts:1:1");
				const where = failure.at?.replace(
					/:(?<line>\d+):(?<column>\d+)$/u,
					(_match, line: string, column: string) => `:${Math.max(1, Number(line) - 1)}:${column}`,
				);
				const message = /(?:'import'|'export')/u.test(failure.message)
					? "Do not use import or export in a run program. Work is already in scope."
					: failure.message;
				return { error: `${where ?? "workflow.ts:1:1"}: ${message}` };
			}
		});
	}

	try {
		await capture;
		await checkTrial();
		await program(
			input.review,
			json.parse({
				practices: input.practices.map(({ key, name, text, person, sources }) => ({
					key,
					name,
					text,
					person,
					sources,
				})),
			}),
			signal,
		);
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
