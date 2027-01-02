import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { z } from "zod";
import { answers as schemas, type Reader } from "./workflow-cases.ts";

const resources = new URL("../../server/application/src/main/resources/", import.meta.url);
const resource = (file: string) => readFileSync(new URL(file, resources), "utf8");
const guide = readFileSync(
	new URL("../../docs/contributor/practice-feedback-language.mdx", import.meta.url),
	"utf8",
);
const writing = guide.slice(guide.indexOf("## Writing feedback\n")).split("\n## ")[0]?.trim() ?? "";
const feedback = {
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

type Answer = z.infer<(typeof schemas)[keyof typeof schemas]>;

// A panel scores text for one audience at a time. It cannot start a Review or deliver a message.
export async function writeSyntheticFeedback(
	readers: readonly Reader[],
	options: Omit<ReturnType<typeof connection>, "key"> & {
		key?: string;
		recordInputs?: boolean;
		replayWork?: { reader: string; answer: Answer };
	},
	check: (reader: string, answer: Answer) => Promise<string | undefined>,
	failReader?: string,
) {
	const pieces = new Map<string, Answer>();
	let requests = 0;
	let answers = 0;
	let providerFailed = false;
	const models = new Map<string, Set<string>>();
	const inputs = new Map<string, { system: string; prompt: string; schema: object }>();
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
	const onWork = new Map<string, { text: string; notes: string[] }>();
	const signal = AbortSignal.timeout(120_000);
	async function compose(reader: Reader) {
		const { id, place, person, checks, said } = reader;
		const schema = schemas[place];
		const task = {
			system: [feedback.style, place === "WORK" ? feedback.work : feedback.page].join("\n\n"),
			prompt: JSON.stringify({
				checks,
				said,
				...(place === "PAGE" ? { earlier: reader.earlier ?? [], onWork: onWork.get(person) } : {}),
			}),
			schema: z.toJSONSchema(schema),
		};
		const served = new Set<string>();
		models.set(id, served);
		const callTrace: NonNullable<ReturnType<typeof modelCalls.get>> = [];
		if (options.recordInputs === true) {
			inputs.set(id, task);
			modelCalls.set(id, callTrace);
		}
		let correction = "";
		while (requests < options.calls && !signal.aborted) {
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
				signal,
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
				return null;
			}
			answers += 1;
			const body = reply.safeParse(await response.json().catch(() => null));
			if (body.data?.model !== undefined) {
				served.add(body.data.model);
				recorded.model = body.data.model;
			}
			recorded.output = body.data?.choices[0]?.message.content;
			const value = schema.safeParse(parseAnswer(recorded.output));
			if (value.success) {
				const refusal =
					id === failReader
						? "The evaluator refuses this invented answer."
						: await check(id, value.data);
				if (refusal === undefined) {
					return value.data;
				}
				correction = refusal;
			} else {
				correction = "Return one JSON object that matches the schema.";
			}
			refusals.push(correction);
		}
		return null;
	}
	if (new Set(readers.map(({ id }) => id)).size !== readers.length) {
		throw new Error("Each reader needs a distinct ID.");
	}
	for (const place of ["WORK", "PAGE"] as const) {
		for (const reader of readers.filter((item) => item.place === place)) {
			const replay = options.replayWork;
			const answer =
				place === "WORK" && replay?.reader === reader.id
					? schemas.WORK.parse(replay.answer)
					: await compose(reader);
			if (answer) {
				pieces.set(reader.id, answer);
				if ("text" in answer) {
					onWork.set(reader.person, {
						text: answer.text,
						notes: answer.notes.map((note) => note.text),
					});
				}
			}
		}
	}
	return {
		requests,
		answers,
		refused: refusals,
		providerFailed,
		readers: readers.map(({ id, place, checks, earlier, said }) => {
			const answer = pieces.get(id) ?? null;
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
				...(options.recordInputs === true ? { checks, earlier, said } : {}),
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
