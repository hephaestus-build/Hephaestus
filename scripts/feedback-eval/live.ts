import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { z } from "zod";
import { readers as readerSchema } from "../../docker/agents/practice-scripts/host/input.ts";

import type {
	AgentTask,
	FeedbackEnd,
	Reader,
	ReviewInput,
	RunAgent,
	Server,
} from "../../docker/agents/practice-scripts/host/contract.ts";
import { runReview } from "../../docker/agents/practice-scripts/host/review.ts";
import type { Json } from "../../docker/agents/practice-scripts/lib/workflow.ts";

const resources = new URL("../../server/application/src/main/resources/", import.meta.url);
const resource = (file: string) => readFileSync(new URL(file, resources), "utf8");
const guide = readFileSync(
	new URL("../../docs/contributor/practice-feedback-language.mdx", import.meta.url),
	"utf8",
);
const writing = guide.slice(guide.indexOf("## Writing feedback\n")).split("\n## ")[0]?.trim() ?? "";
const feedback = {
	enabled: true,
	measuring: false,
	code: resource("workflows/feedback.ts"),
	style: `${resource("agent/feedback-style.md")}\n\n${writing}`,
	work: resource("agent/review-feedback-work.md"),
	page: resource("agent/review-feedback-page.md"),
};
const reply = z.object({
	model: z.string().min(1).optional(),
	choices: z.array(z.object({ message: z.object({ content: z.string().nullish() }) })),
	usage: z.object({ total_tokens: z.int().nonnegative() }).optional(),
});

export function connection(reasoningEffort: string, maxOutputTokens: number, calls: number) {
	const base = process.env.HEPHAESTUS_LIVE_LLM_BASE_URL?.replace(/\/+$/u, "");
	const key = process.env.HEPHAESTUS_LIVE_LLM_API_KEY;
	const id = process.env.HEPHAESTUS_LIVE_LLM_MODEL;
	if (
		base === undefined ||
		base.length === 0 ||
		key === undefined ||
		key.length === 0 ||
		id === undefined ||
		id.length === 0
	) {
		throw new Error("Set the three live model variables.");
	}
	const url = `${base}${base.endsWith("/v1") ? "" : "/v1"}/chat/completions`;
	const model = {
		id,
		reasoningEffort,
		maxOutputTokens,
		endpointSha256: createHash("sha256").update(base).digest("hex"),
	};
	return { url, key, model, calls };
}

export async function writeSyntheticFeedback(
	readers: readonly Reader[],
	options: Omit<ReturnType<typeof connection>, "key"> & {
		key?: string;
		recordInputs?: boolean;
		replayWork?: { reader: string; answer: Json };
	},
	check: Server["checkFeedback"],
	failReader?: string,
) {
	let submission: FeedbackEnd | undefined;
	let requests = 0;
	let answers = 0;
	let providerFailed = false;
	const models = new Map<string, Set<string>>();
	const inputs = new Map<string, Pick<AgentTask, "system" | "prompt" | "schema">>();
	const modelCalls = new Map<
		string,
		{
			system: string;
			prompt: string;
			model?: string;
			output?: string | null;
		}[]
	>();
	const refusals: string[] = [];
	const server: Server = {
		begin: async (call) => {
			const id = call.reader ?? "";
			const replay = options.replayWork;
			return replay?.reader === id ? { id, answer: { value: replay.answer, tokens: 0 } } : { id };
		},
		start: async () => undefined,
		end: async (_id, end) =>
			"answer" in end ? { value: end.answer, tokens: end.tokens ?? 0 } : undefined,
		log: async () => undefined,
		evidence: async () => {
			throw new Error("Feedback reads no work evidence through tools.");
		},
		save: async () => {
			throw new Error("This run has no practice to measure.");
		},
		readers: async () => readerSchema.parse(structuredClone(readers)),
		checkFeedback: async (id, answer) =>
			id === failReader ? "The evaluator refuses this invented answer." : check(id, answer),
		feedback: async (end) => {
			submission = end;
		},
		finish: async () => undefined,
	};
	const runAgent: RunAgent = async (task) => {
		const served = new Set<string>();
		models.set(task.call, served);
		if (options.recordInputs === true) {
			inputs.set(task.call, { system: task.system, prompt: task.prompt, schema: task.schema });
		}
		const callTrace: NonNullable<ReturnType<typeof modelCalls.get>> = [];
		if (options.recordInputs === true) {
			modelCalls.set(task.call, callTrace);
		}
		let tokens = 0;
		let correction = "";
		for (let call = 0; call < task.maxModelCalls && requests < options.calls; call += 1) {
			requests += 1;
			const prompt = `${task.prompt}
Return a JSON object following this schema: ${JSON.stringify(task.schema)}
${correction}`;
			const recorded: (typeof callTrace)[number] = { system: task.system, prompt };
			if (options.recordInputs === true) {
				callTrace.push(recorded);
			}
			const response = await fetch(options.url, {
				method: "POST",
				redirect: "error",
				headers: {
					"Content-Type": "application/json",
					...(options.key === undefined ? {} : { Authorization: `Bearer ${options.key}` }),
				},
				signal: task.signal,
				body: JSON.stringify({
					model: options.model.id,
					reasoning_effort: options.model.reasoningEffort.toLowerCase(),
					max_completion_tokens: options.model.maxOutputTokens,
					response_format: { type: "json_object" },
					messages: [
						{ role: "system", content: task.system },
						{
							role: "user",
							content: prompt,
						},
					],
				}),
			}).catch(() => undefined);
			if (response?.ok !== true) {
				providerFailed = true;
				throw new Error("The model endpoint did not answer.");
			}
			answers += 1;
			const body = reply.safeParse(await response.json().catch(() => null));
			if (body.data?.model !== undefined) {
				served.add(body.data.model);
				recorded.model = body.data.model;
			}
			recorded.output = body.data?.choices[0]?.message.content;
			tokens += body.data?.usage?.total_tokens ?? 0;
			const value = z.json().safeParse(parseAnswer(body.data?.choices[0]?.message.content));
			if (value.success) {
				const checked = await task.answer(value.data);
				if ("accepted" in checked) {
					return { answer: checked.accepted, tokens };
				}
				correction = checked.refused;
			} else {
				correction = "Return one JSON object.";
				task.refuse({ answer: null, reason: correction });
			}
			refusals.push(correction);
		}
		throw new Error("The model did not give an accepted feedback answer.");
	};
	const input: ReviewInput = {
		kind: "scm.pull_request",
		name: "Synthetic work",
		item: null,
		scope: "ITEM",
		trial: false,
		people: [],
		practices: [],
		workflows: {},
		review: { digest: "0".repeat(64), files: {} },
		feedback,
		deadline: Date.now() + 120_000,
		budget: null,
		models: {
			strong: { id: options.model.id, contextTokens: 128_000, efforts: ["medium"] },
			quick: null,
		},
		limits: { agentsAtOnce: 1, calls: 1, modelCallsOfAgent: options.calls, answerBytes: 131_072 },
	};
	await runReview(input, { server, runAgent, folder: ".", signal: new AbortController().signal });
	const pieces = submission !== undefined && "pieces" in submission ? submission.pieces : [];
	return {
		requests,
		answers,
		refused: refusals,
		providerFailed,
		readers: readers.map(({ id, place, results, earlier }) => {
			const answer = pieces.find((piece) => piece.reader === id)?.answer ?? null;
			let status = "FAILED";
			if (answer !== null) {
				status = typeof answer === "object" && "nothing" in answer ? "NOTHING_TO_SAY" : "WRITTEN";
			}
			return {
				id,
				place,
				model: [...(models.get(id) ?? [])],
				input: inputs.get(id),
				modelCalls: modelCalls.get(id),
				answer,
				...(options.recordInputs === true && place === "PAGE" ? { results, earlier } : {}),
				status,
			};
		}),
	};
}

function parseAnswer(text?: string | null): unknown {
	try {
		return JSON.parse(text ?? "");
	} catch {
		return undefined;
	}
}
