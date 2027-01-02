import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { z } from "zod";

const request = z.object({
	model: z.literal("stand-in"),
	stream: z.boolean(),
	messages: z.array(
		z.object({
			role: z.string(),
			content: z
				.union([
					z.string(),
					z.array(
						z.object({
							text: z.string().optional(),
							image_url: z.object({ url: z.string() }).optional(),
						}),
					),
				])
				.nullish(),
		}),
	),
	tools: z.array(z.object({ function: z.object({ name: z.string() }) })),
});
export interface CourseQuestion {
	text: string;
	filter: string;
	kind: string;
	partType: string;
	title: string;
	answer: string;
	link: string;
}

const hit = z.object({
	item: z.string().min(1),
	kind: z.string(),
	title: z.string(),
	link: z.string(),
});
const found = z.object({ state: z.literal("candidates"), items: z.array(hit) });
const opened = z.object({
	state: z.literal("opened"),
	item: z.string(),
	partType: z.string(),
	content: z.array(z.object({ content: z.string() })),
});

/** The question supplies no address. Only a search hit can lead to the text used in the reply. */
function questionModel(question: CourseQuestion) {
	let item: string | undefined;
	let stage: "question" | "find" | "open" | "done" = "question";
	return {
		get stage() {
			return stage;
		},
		text: question.text,
		answer({ messages, tools, stream }: z.infer<typeof request>) {
			const { kind, filter, partType, title, answer, link } = question;
			if (stage === "question") {
				stage = "find";
				return completion(stream, tools, { name: "find", args: { kind, filter } });
			}
			const result = messages.findLast((m) => m.role === "tool");
			assert.ok(result);
			const output =
				typeof result.content === "string"
					? result.content
					: result.content?.map((row) => row.text).join("");
			assert.ok(output !== undefined && output.length > 0);
			const value: unknown = JSON.parse(output);
			if (stage === "find") {
				const match = found
					.parse(value)
					.items.find((row) => row.kind === kind && row.title === title && row.link === link);
				assert.ok(match);
				item = match.item;
				stage = "open";
				return completion(stream, tools, { name: "open", args: { item: match.item, partType } });
			}
			assert.equal(stage, "open");
			const read = opened.parse(value);
			assert.equal(read.item, item);
			assert.equal(read.partType, partType);
			assert.ok(read.content.some((row) => row.content.includes(answer)));
			stage = "done";
			return completion(stream, tools, { name: "reply", args: { text: `${answer} ${link}` } });
		},
	};
}

export interface CourseExample {
	question?: CourseQuestion;
	title: string;
	passage: string;
	place: string;
	explanation: string;
	objection: string;
	comment: string;
	correction: string;
	/** Words from a comment that the first Review must receive. */
	context?: string;
	frameImage?: string;
	/** A part type that the request does not show. The model opens it before it answers. */
	open?: string;
	/** What the author says in private before the review, with its reason, and what Hephaestus saves of it. */
	preference?: { said: string; reason: string; words: string };
}

/** The page under its number that holds these words, and the whole line with them. */
function quoteOf(prompt: string, words: string) {
	for (const page of prompt.split(/^\[page (?=\d+\] )/mu).slice(1)) {
		const quote = page.split("\n").find((line, i) => i > 0 && line.includes(words));
		if (quote !== undefined) {
			return { page: Number.parseInt(page, 10), quote: quote.trimStart() };
		}
	}
	throw new Error("Missing evidence for the recorded answer");
}

const problem = "The fallback for `limit` needs an explanation.";

/** The answer to the question of the workspace's own practice, before and after the objection of the author. */
function review(example: CourseExample, prompt: string, recheck: boolean) {
	assert.ok(prompt.includes("“Explain the fallback”") && prompt.includes(example.title));
	const question = "follows-the-practice";
	assert.ok(prompt.includes(`## ${question}: `));
	const quotes = [quoteOf(prompt, recheck ? example.explanation : example.passage)];
	const answer = { subject: 1, question, applies: true, quotes };
	if (recheck) {
		return { answers: [{ ...answer, option: "yes" }], findings: [] };
	}
	const finding = {
		n: 1,
		kind: "NEGATIVE",
		subject: 1,
		statement: problem,
		why: example.comment,
		severity: "MAJOR",
		quotes,
	};
	return { answers: [{ ...answer, option: "no", findings: [1] }], findings: [finding] };
}

function say(
	place: string,
	entry: string,
	text: string,
	input?: Record<string, string | undefined>,
) {
	return {
		name: input ? "edit" : "comment",
		args: {
			kind: input ? "takeBack" : "tell",
			covers: [entry],
			dependsOn: ["revision"],
			text,
			words: [{ entry, text }],
			input: input ?? { place },
		},
	};
}

/** What the recorded reviewer meant. Every other text in the discussion asks for nothing. */
const verdicts = [
	{ text: "Raise it to 100.", clarity: "problem", tone: "about_the_code" },
	{ text: "Fix this.", clarity: "only_wrong", tone: "order" },
];

/** Answers each question of a request with criteria from the words of its comment. */
function answers(prompt: string) {
	const about = prompt
		.split(/^### Subject (?=\d+: )/mu)
		.slice(1)
		.map((text) => {
			const subject = Number(/^\d+/u.exec(text)?.[0]);
			const pages = [...text.matchAll(/^\[page (?<n>\d+)\] .*\n(?<words>.*)$/gmu)];
			const own = pages.find(({ groups }) =>
				verdicts.some((one) => groups?.words?.includes(one.text) === true),
			)?.groups;
			const words = own?.words ?? "";
			const questions = /^Questions: (?<keys>.*)$/mu.exec(text)?.groups?.keys?.split(", ") ?? [];
			const verdict = verdicts.find((one) => words.includes(one.text));
			const quotes = [{ page: Number(own?.n), quote: words }];
			return { subject, questions, verdict, quotes };
		});
	assert.ok(about.length > 0);
	return {
		answers: about.flatMap(({ subject, questions, verdict, quotes }) =>
			questions.map((question) => {
				if (!verdict) {
					return { subject, question, applies: false, because: "It asks for nothing." };
				}
				const option = question === "comment-clarity" ? verdict.clarity : verdict.tone;
				const findings = option === "only_wrong" ? [subject] : [];
				return { subject, question, applies: true, option, quotes, findings };
			}),
		),
		findings: about.flatMap(({ subject, verdict, quotes }) =>
			verdict?.clarity === "only_wrong"
				? [
						{
							n: subject,
							kind: "NEGATIVE",
							subject,
							statement: "The comment does not name the change that it asks for.",
							why: "The author has to ask before they can do anything.",
							severity: "MINOR",
							quotes,
						},
					]
				: [],
		),
	};
}

/** Answer only the model requests. The session must see the plan and the actual comment that Java offers to edit. */
export class CourseModel {
	private readonly example: CourseExample;
	private question?: ReturnType<typeof questionModel>;

	constructor(example: CourseExample) {
		this.example = example;
		if (example.question) {
			this.expectQuestion(example.question);
		}
	}

	expectQuestion(question: CourseQuestion) {
		this.question = questionModel(question);
	}

	get stage() {
		return this.question && this.question.stage !== "done" ? this.question.stage : this.reviewStage;
	}
	private reviewStage: "review" | "open" | "comment" | "recheck" | "objection" | "edit" | "done" =
		"review";
	failed = false;
	private entry?: string;
	private preferred: "no" | "saved" | "yes" = "no";

	verify() {
		assert.equal(this.preferred, this.example.preference === undefined ? "no" : "yes");
		assert.equal(this.failed, false);
		if (this.question) {
			assert.equal(this.question.stage, "done");
		}
		assert.equal(this.stage, "done");
	}

	/** What the first answer needs and the request does not show. */
	private get unseen() {
		const { frameImage, open, place } = this.example;
		if (frameImage !== undefined) {
			return { partType: "node", partKey: place, as: "picture" };
		}
		return open === undefined ? undefined : { partType: open };
	}

	private judge(first: string, prompt: string, pixels: string[]) {
		const item = /"item":"(?<id>[^"]+)","partTypes":\[/u.exec(first)?.groups?.id;
		assert.ok(item !== undefined);
		if (this.reviewStage === "review") {
			if (this.example.context !== undefined) {
				assert.ok(first.includes(this.example.context));
			}
			if (this.unseen) {
				assert.ok(first.includes(this.unseen.partKey ?? this.unseen.partType));
				this.reviewStage = "open";
				return { name: "open", args: { item, ...this.unseen } };
			}
		}
		if (this.reviewStage === "review" || this.reviewStage === "open") {
			const { frameImage } = this.example;
			assert.deepEqual(
				pixels,
				frameImage === undefined ? [] : [`data:image/png;base64,${frameImage}`],
			);
			const args = review(this.example, prompt, false);
			this.reviewStage = "comment";
			return { name: "respond", args };
		}
		const partKey = /Read reply (?<key>\S+) in thread /u.exec(first)?.groups?.key;
		assert.ok(partKey !== undefined);
		const reply = new RegExp(`^\\[page \\d+\\] ${RegExp.escape(partKey)}\\b`, "mu");
		if (this.reviewStage === "recheck" && !reply.test(first)) {
			this.reviewStage = "objection";
			return { name: "open", args: { item, partType: "comment", partKey } };
		}
		assert.ok(this.reviewStage === "recheck" || this.reviewStage === "objection");
		const { index } = reply.exec(prompt) ?? {};
		assert.ok(index !== undefined);
		const [, ...words] =
			prompt
				.slice(index)
				.split(/\n(?=\[page |#)/u)[0]
				?.split("\n") ?? [];
		assert.ok(words.join("\n").includes(this.example.objection));
		const args = review(this.example, prompt, true);
		this.reviewStage = "edit";
		return { name: "respond", args };
	}

	private session(prompt: string) {
		const now = prompt.split("Now. This replaces every earlier copy.").at(-1) ?? "";
		const { preference } = this.example;
		if (preference !== undefined) {
			if (prompt.includes(preference.said) && this.preferred !== "yes") {
				if (this.preferred === "saved") {
					this.preferred = "yes";
					return "I will keep it to one sentence.";
				}
				this.preferred = "saved";
				const { words } = preference;
				const change = JSON.stringify({ op: "preference", on: "always", words });
				return { name: "profile", args: { change } };
			}
			// The session of the work reads how the author wants feedback, and nothing else that they said.
			if (now.includes("On item:")) {
				assert.ok(!prompt.includes(preference.reason));
				assert.ok(now.includes(preference.words));
			}
		}
		const entry = /^- (?<entry>\S+\|work): for .* on the work, planned/mu.exec(now)?.groups?.entry;
		// The plan names no practice. It gives the words of the Finding.
		if (this.reviewStage === "comment" && entry !== undefined && now.includes(problem)) {
			this.entry = entry;
			this.reviewStage = "recheck";
			return say(this.example.place, entry, this.example.comment);
		}
		const previous = this.entry;
		if (
			this.reviewStage === "edit" &&
			previous !== undefined &&
			now
				.split("\n")
				.some((line) => line.startsWith(`- ${previous}: `) && line.includes("a correction is owed"))
		) {
			const original =
				/^ {2}Earlier: (?<originalKey>[^,]+), a comment of \S+(?: in thread (?<thread>\S+))? "(?<text>.*)"$/mu.exec(
					now,
				)?.groups;
			assert.ok(original?.originalKey !== undefined && original.text === this.example.comment);
			this.reviewStage = "done";
			const correction = say(this.example.place, previous, this.example.correction, {
				originalKey: original.originalKey,
				thread: original.thread,
			});
			return this.example.frameImage === undefined
				? correction
				: { ...correction, name: "correct" };
		}
		return { name: "end", args: { reason: "No further action is due." } };
	}

	answer(raw: unknown) {
		const parsed = request.parse(raw);
		const { messages, tools, stream } = parsed;
		const inputs = messages
			.filter((m) => m.role === "user")
			.map(({ content }) =>
				typeof content === "string"
					? content
					: (content?.map((part) => part.text).join("\n") ?? ""),
			);
		const prompt = inputs.join("\n");
		if (stream && this.question && this.question.stage !== "done") {
			const current = prompt
				.split("Input of this turn.")
				.at(-1)
				?.split("Earlier in this conversation:")[0];
			if (current?.includes(this.question.text) === true) {
				return this.question.answer(parsed);
			}
		}
		const pixels = messages.flatMap(({ content }) =>
			Array.isArray(content)
				? content.flatMap((part) => (part.image_url ? [part.image_url.url] : []))
				: [],
		);
		const [first = ""] = inputs;
		if (stream) {
			return completion(stream, tools, this.session(prompt));
		}
		assert.ok(first.includes("# Questions\n"));
		return completion(
			stream,
			tools,
			first.includes("“Explain the fallback”")
				? this.judge(first, prompt, pixels)
				: { name: "respond", args: answers(first) },
		);
	}
}

type Turn = string | { name: string; args: object };

export function recordedSession(
	raw: unknown,
	respond: (prompt: string, lastTool: string | undefined) => Turn,
) {
	const { messages, tools, stream } = request.parse(raw);
	assert.ok(stream);
	const text = ({ content }: (typeof messages)[number]) =>
		typeof content === "string" ? content : (content?.map((part) => part.text).join("\n") ?? "");
	const prompt = messages
		.filter((m) => m.role === "user" || m.role === "tool")
		.map(text)
		.join("\n");
	const latest = messages.findLast((m) => m.role === "tool");
	return completion(stream, tools, respond(prompt, latest && text(latest)));
}

function completion(stream: boolean, tools: z.infer<typeof request>["tools"], turn: Turn) {
	if (typeof turn !== "string") {
		assert.ok(tools.some((tool) => tool.function.name === turn.name));
	}
	const message =
		typeof turn === "string"
			? { role: "assistant", content: turn }
			: {
					role: "assistant",
					tool_calls: [
						{
							index: 0,
							id: randomUUID(),
							type: "function",
							function: { name: turn.name, arguments: JSON.stringify(turn.args) },
						},
					],
				};
	const usage = { prompt_tokens: 100, completion_tokens: 20 };
	const choice = { index: 0, finish_reason: typeof turn === "string" ? "stop" : "tool_calls" };
	if (stream) {
		const chunk = {
			id: "course",
			created: 1,
			model: "stand-in",
			object: "chat.completion.chunk",
			choices: [{ ...choice, delta: message }],
			usage,
		};
		return {
			type: "text/event-stream",
			body: `data: ${JSON.stringify(chunk)}\n\ndata: [DONE]\n\n`,
		};
	}
	return {
		type: "application/json",
		body: JSON.stringify({
			choices: [{ ...choice, message: { ...message, content: null } }],
			usage,
		}),
	};
}
