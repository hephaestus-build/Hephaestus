/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { addAbortListener } from "node:events";

import { z } from "zod";

import { json, MAX_LOG_CHARS } from "../lib/core/ipc.ts";
import { canonicalJson } from "../lib/core/json.ts";
import { errorWith, workflowFailure } from "../lib/core/workflow-failure.ts";
import { result } from "../lib/result.ts";
import type { Json, ModelChoice } from "../lib/workflow.ts";
import { answerTo, promptFor } from "./answers.ts";
import { hash, openCapture, type Capture } from "./capture.ts";
import {
	AttemptEndedError,
	AwayError,
	type AgentTask,
	type Call,
	type CallEnd,
	type ReviewPractice,
	type RunReview,
	type WorkflowPackage,
} from "./contract.ts";
import { contextSize } from "./parts.ts";
import { endsAttempt, runProgram, type ProgramRequest } from "./program.ts";
import { agentQueue } from "./queue.ts";

type Scope = ReturnType<Capture["scope"]>;

const MAX_CALLS = 1000;
const MAX_LOG_LINES = 200;
const MAX_REFUSED_BYTES = 524_288;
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
	const sizes = contextSize(input.limits.contextTokens);
	const runQueued = agentQueue(Math.min(32, Math.max(1, input.limits.agentsAtOnce)));
	const ordinal = new Map<string, number>();
	const digests = new WeakMap<WorkflowPackage, string>();
	const practices = new Map(input.practices.map((practice) => [practice.key, practice]));
	const handled = new Map<string, { scope: Scope; result?: Json }>();
	let calls = 0;
	let spent = 0;

	function key(parent: Call | undefined, identity: Json) {
		signal.throwIfAborted();
		if ((calls += 1) > Math.min(input.limits.calls, MAX_CALLS)) {
			throw errorWith({ reason: "LIMIT", message: "The review reached its call limit." });
		}
		const inputHash = hash(canonicalJson(identity));
		const base = canonicalJson([parent?.key ?? "", inputHash]);
		const count = ordinal.get(base) ?? 0;
		ordinal.set(base, count + 1);
		return hash(canonicalJson([parent?.key ?? "", inputHash, count]));
	}

	async function end(
		call: Call,
		id: string,
		value: CallEnd,
		tokens: number,
		task?: Pick<AgentTask, "prompt" | "system" | "schema">,
	) {
		signal.throwIfAborted();
		await server.end(id, value);
		outside.record?.({ ...call, task, end: value, tokens });
	}

	async function runAgent(
		message: ProgramRequest,
		parent: Call,
		parentId: string,
		practice: ReviewPractice,
		scope: Scope,
		models: readonly ModelChoice[],
	) {
		const { request } = message;
		if (request.op !== "agent") {
			throw new Error("Expected an agent request.");
		}
		const model = request.model ?? "strong";
		if (!models.includes(model)) {
			throw new Error(`The workflow does not allow the model ${model}.`);
		}
		const phase = phaseOf(message, request.phase);
		const effort = request.effort ?? "medium";
		const parts = scope.resolveParts(request.parts);
		const call: Call = {
			key: key(parent, [
				request.prompt,
				request.data ?? null,
				request.parts,
				request.schema ?? null,
				model,
				effort,
				request.tools,
			]),
			parent: parentId,
			kind: "AGENT",
			phase,
			label: request.label,
			practice: practice.key,
			model,
		};
		let trace: Pick<AgentTask, "prompt" | "system" | "schema"> | undefined;
		const journal = await server.begin(call);
		let searched = new Set<string>();
		let tokens = 0;
		const refused: { answer: Json; reason: string }[] = [];
		let refusalBytes = 0;
		let accepted: { value: Json } | undefined;
		let answering = false;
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
					practice: practice.key,
					result: request.result,
					size: input.limits.answerBytes,
					read: () => scope.snapshot(parts, searched),
					validate: message.check,
				});
				message.signal.throwIfAborted();
				if ("refused" in checked) {
					const reason = checked.refused.toWellFormed();
					const entry = { answer: value, reason };
					refusalBytes += Buffer.byteLength(JSON.stringify(entry));
					if (refusalBytes > MAX_REFUSED_BYTES) {
						throw errorWith({
							reason: "LIMIT",
							message: "The refused answers exceed the journal limit.",
						});
					}
					refused.push(entry);
					return { refused: reason };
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
			trace = {
				...promptFor(
					request.prompt,
					parts,
					request.data,
					practice.about,
					request.schema !== undefined,
					await scope.gaps(),
					sizes.prompt,
				),
				schema: request.schema,
			};
			const task = trace;
			if (journal.answer !== undefined) {
				searched = new Set(journal.answer.searched);
				const checked = await validate(journal.answer.value);
				if ("accepted" in checked) {
					scope.observeParts(parts, searched);
					return checked.accepted;
				}
				searched.clear();
			}
			const value = await runQueued(message.signal, async () => {
				if (input.budget !== null && spent >= input.budget) {
					throw new AwayError("BUDGET");
				}
				const output = await abortable(message.signal, async () =>
					outside.runAgent({
						...task,
						call: journal.id,
						practice: practice.key,
						model,
						effort,
						reads: request.tools ? { sources: scope.sources } : false,
						answer: validate,
						searchedWhole: (source) => {
							if (request.tools && scope.sources.includes(source)) {
								searched.add(source);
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
				spent += tokens;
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
			await end(
				call,
				journal.id,
				{ answer: value, refused, searched: [...searched] },
				tokens,
				trace,
			);
			scope.observeParts(parts, searched);
			return value;
		} catch (error) {
			if (endsAttempt(error)) {
				stop(error);
				throw error;
			}
			const failure = workflowFailure(error, message.at);
			await end(call, journal.id, { failure, refused }, tokens, trace);
			throw errorWith(failure);
		}
	}

	const capture = (async () => {
		signal.throwIfAborted();
		return openCapture(outside.folder);
	})();

	async function program(
		pack: WorkflowPackage,
		file: string,
		args: Json,
		programSignal: AbortSignal,
		frame?: {
			call: Call;
			id: string;
			scope: Scope;
			practice: ReviewPractice;
			models: readonly ModelChoice[];
		},
	): Promise<Json> {
		const root = frame === undefined;
		const logs: string[] = [];
		const initial = await frame?.scope.initial();
		const log = (line: string) => {
			if (logs.length < MAX_LOG_LINES) {
				logs.push(line);
			} else if (logs.length === MAX_LOG_LINES) {
				logs.push("The workflow log limit was reached.");
			}
		};
		try {
			return await runProgram(
				{
					code: pack.files,
					file,
					args,
					root,
					kind: input.kind,
					name: input.name,
					about: frame?.practice.about ?? null,
					primary: initial?.primary ?? null,
					item: initial?.itemEvidence === undefined ? null : input.item,
					itemEvidence: initial?.itemEvidence,
					diff: initial?.diff ?? null,
					budget: input.budget,
					spent,
				},
				{
					signal: programSignal,
					spent: () => spent,
					log,
					mark: (path) => {
						if (frame === undefined) {
							throw new Error("review.ts cannot read the work.");
						}
						frame.scope.mark(path);
					},
					stop,
					request: async (message) => {
						const { request } = message;
						if (request.op === "workflow") {
							const phase = phaseOf(message, request.phase);
							if (frame === undefined) {
								const argument = json.parse(request.args);
								const practice = parsePractice(argument);
								if (practice === undefined || practice.workflow !== request.name) {
									throw new Error("review.ts must start a practice with its frozen workflow.");
								}
								const work = await capture;
								const scope = work.scope(practice, input.kind, input.item, sizes.part);
								handled.set(practice.key, { scope });
								const name = practice.workflow;
								const frozen = Object.hasOwn(input.workflows, name)
									? input.workflows[name]
									: undefined;
								if (frozen === undefined) {
									throw new Error(`The workflow ${name} was not frozen with the review.`);
								}
								const answer = await called(
									frozen,
									"workflow.ts",
									json.parse({ practice }),
									message,
									undefined,
									undefined,
									practice,
									scope,
									practice.models,
									phase,
									practice.name,
								);
								handled.set(practice.key, { scope, result: answer });
								return answer;
							}
							if (!PACKAGE_NAME.test(request.name)) {
								throw new Error(`Invalid workflow name ${request.name}.`);
							}
							const dir = file.slice(0, file.lastIndexOf("/") + 1);
							const next = `${dir}workflows/${request.name}/workflow.ts`;
							if (!Object.hasOwn(pack.files, next)) {
								throw new Error(`The package has no workflow ${request.name}.`);
							}
							return called(
								pack,
								next,
								request.args ?? null,
								message,
								frame.call,
								frame.id,
								frame.practice,
								frame.scope,
								allowedModels(message.meta.models, frame.models),
								phase,
								request.name,
							);
						}
						if (request.op === "save") {
							if (!root) {
								throw new Error("Only review.ts can save a result.");
							}
							const practice = practices.get(request.practice);
							if (practice === undefined) {
								throw new Error("The review has no such practice.");
							}
							const read = handled.get(practice.key);
							programSignal.throwIfAborted();
							if (request.failure === undefined) {
								if (
									read === undefined ||
									read.result === undefined ||
									canonicalJson(read.result) !== canonicalJson(request.result)
								) {
									throw new Error("The practice did not return this result.");
								}
								const parsed = result.safeParse(request.result);
								await server.save(
									practice.key,
									parsed.success
										? { result: parsed.data, read: read.scope.snapshot() }
										: { failure: workflowFailure(parsed.error, "workflow.ts:1:1") },
								);
							} else {
								await server.save(practice.key, { failure: request.failure });
							}
							return null;
						}
						if (frame === undefined) {
							throw new Error("review.ts cannot read a practice's work or call an agent.");
						}
						const { scope } = frame;
						switch (request.op) {
							case "agent": {
								return runAgent(
									message,
									frame.call,
									frame.id,
									frame.practice,
									scope,
									allowedModels(message.meta.models, frame.models),
								);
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
							case "parts": {
								const found = await scope.parts(
									request.sources ?? scope.reviewed,
									request.atMost,
									message.signal,
								);
								if (found.omitted.length > 0) {
									log(
										`work.parts() left out ${found.omitted.length} part(s): ${found.omitted.join(", ")}`.slice(
											0,
											MAX_LOG_CHARS,
										),
									);
								}
								return found.parts;
							}
						}
					},
				},
			);
		} finally {
			if (frame !== undefined && logs.length > 0 && !programSignal.aborted && !signal.aborted) {
				await server.log(frame.id, logs);
			}
		}
	}

	function parsePractice(argument: Json) {
		const { data } = z.object({ practice: z.object({ key: z.string() }) }).safeParse(argument);
		return data === undefined ? undefined : practices.get(data.practice.key);
	}

	async function called(
		pack: WorkflowPackage,
		file: string,
		args: Json,
		message: ProgramRequest,
		parent: Call | undefined,
		parentId: string | undefined,
		practice: ReviewPractice,
		scope: Scope,
		models: readonly ModelChoice[],
		phase: string | undefined,
		label: string,
	) {
		let digest = digests.get(pack);
		if (digest === undefined) {
			digest = hash(canonicalJson(pack.files));
			digests.set(pack, digest);
		}
		const call: Call = {
			key: key(parent, [digest, file, args]),
			parent: parentId,
			kind: "WORKFLOW",
			practice: practice.key,
			phase,
			label,
		};
		const begun = await server.begin(call);
		try {
			// Re-run the code to re-establish its reads and checks. Its accepted agent answers replay by key.
			const answer = await program(pack, file, args, message.signal, {
				call,
				id: begun.id,
				scope,
				practice,
				models,
			});
			await end(call, begun.id, { answer }, 0);
			return answer;
		} catch (error) {
			if (endsAttempt(error)) {
				stop(error);
				throw error;
			}
			const failure = workflowFailure(error, message.at);
			await end(call, begun.id, { failure }, 0);
			throw errorWith(failure);
		}
	}

	try {
		await capture;
		await program(input.review, "workflow.ts", json.parse({ practices: input.practices }), signal);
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

function phaseOf(message: ProgramRequest, phase: string | undefined) {
	if (phase !== undefined && !message.meta.phases.some(({ title }) => title === phase)) {
		throw new Error(`The phase ${phase} is absent from meta.`);
	}
	return phase;
}

function allowedModels(
	declared: readonly ModelChoice[] | undefined,
	inherited: readonly ModelChoice[],
) {
	return (declared ?? ["strong"]).filter((model) => inherited.includes(model));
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
