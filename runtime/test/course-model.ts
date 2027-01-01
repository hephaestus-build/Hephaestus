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
const evidence = z.object({
	evidence: z.array(
		z.object({
			pages: z.array(
				z.object({
					source: z.string(),
					revision: z.string(),
					lines: z.array(z.tuple([z.number(), z.string()])),
				}),
			),
		}),
	),
});
const recheckInput = z.object({
	instruction: z.string(),
	evidence: z.array(z.object({ receipt: z.object({ pin: z.object({ work: z.string() }) }) })),
});
const reply = z.object({
	result: z.object({
		receipt: z.object({
			status: z.literal("complete"),
			query: z.object({
				op: z.literal("open"),
				part: z.enum(["discussion", "comments"]),
				member: z.string(),
			}),
		}),
		pages: z.array(z.object({ lines: z.array(z.tuple([z.number(), z.string()])) })),
	}),
});
export interface CourseQuestion {
	text: string;
	filter: string;
	kind: string;
	part: string;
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
	part: z.string(),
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
			const { kind, filter, part, title, answer, link } = question;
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
				return completion(stream, tools, { name: "open", args: { item: match.item, part } });
			}
			assert.equal(stage, "open");
			const read = opened.parse(value);
			assert.equal(read.item, item);
			assert.equal(read.part, part);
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
	discussion: "discussion" | "comments";
	/** Words from a comment that the first Review must receive. */
	context?: string;
	frameImage?: string;
	/** What the author says in private before the review, with its reason, and what Hephaestus saves of it. */
	preference?: { said: string; reason: string; words: string };
}

function review(example: CourseExample, prompt: string, recheck: boolean) {
	const { explanation: description, passage: code, comment, correction } = example;
	assert.ok(prompt.includes("Explain the fallback") && prompt.includes(example.title));
	const quote = recheck ? description : code;
	const outcome = recheck ? "MET" : "NOT_MET";
	const summary = recheck ? correction : comment;
	const claim = recheck
		? { statement: description }
		: { statement: "The fallback for `limit` needs an explanation.", severity: "MAJOR" };
	if (prompt.startsWith("{")) {
		const reads = evidence.parse(JSON.parse(prompt));
		for (const { source, revision, lines } of reads.evidence.flatMap((read) => read.pages)) {
			const match = lines.find(([, text]) => text.includes(quote));
			if (match) {
				const [line, text] = match;
				const quotes = [{ source, revision, from: line, to: line, quote: text }];
				const observations = [{ kind: "observed", ...claim, quotes }];
				return {
					kind: "check",
					judgment: { outcome, summary, [recheck ? "evidence" : "findings"]: observations },
				};
			}
		}
	} else {
		const pages = prompt.split(/^=== Page /mu).slice(1);
		const page = pages.findIndex((text) => text.includes(quote)) + 1;
		assert.ok(page > 0);
		return { outcome, summary, observations: [{ page, quote, ...claim }] };
	}
	throw new Error("Missing evidence for the recorded answer");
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
	{ text: "Raise it to 100.", clarity: "clear", tone: "about_the_code" },
	{ text: "Fix this.", clarity: "unclear", tone: "order" },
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
				const findings = option === "unclear" ? [subject] : [];
				return { subject, question, applies: true, option, quotes, findings };
			}),
		),
		findings: about.flatMap(({ subject, verdict, quotes }) =>
			verdict?.clarity === "unclear"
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
	private reviewStage: "review" | "image" | "comment" | "recheck" | "objection" | "edit" | "done" =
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

	private judge(inputs: string[], pixels: string[]) {
		const [first, second] = inputs;
		assert.ok(first !== undefined);
		if (this.reviewStage === "review" && this.example.context !== undefined) {
			assert.ok(first.includes(this.example.context));
		}
		if (this.reviewStage === "review" && this.example.frameImage !== undefined) {
			const { evidence: reads } = recheckInput.parse(JSON.parse(first));
			const item = reads[0]?.receipt.pin.work;
			assert.ok(item !== undefined && item.length > 0 && first.includes(this.example.place));
			this.reviewStage = "image";
			return { name: "open", args: { item, part: "image", member: this.example.place } };
		}
		if (this.reviewStage === "review" || this.reviewStage === "image") {
			if (this.reviewStage === "image") {
				assert.ok(this.example.frameImage !== undefined);
				assert.deepEqual(pixels, [`data:image/png;base64,${this.example.frameImage}`]);
			}
			const args = review(this.example, first, false);
			this.reviewStage = "comment";
			return { name: "respond", args };
		}
		const { instruction, evidence: reads } = recheckInput.parse(JSON.parse(first));
		const member = /Read reply (?<member>\S+) in thread /u.exec(instruction)?.groups?.member;
		const item = reads[0]?.receipt.pin.work;
		assert.ok(member !== undefined && item !== undefined);
		if (this.reviewStage === "recheck") {
			this.reviewStage = "objection";
			return { name: "open", args: { item, part: this.example.discussion, member } };
		}
		assert.ok(this.reviewStage === "objection" && second !== undefined);
		const { result } = reply.parse(JSON.parse(second));
		assert.equal(result.receipt.query.member, member);
		assert.equal(result.receipt.query.part, this.example.discussion);
		assert.ok(
			result.pages.some((page) =>
				page.lines.some(([, line]) => line.includes(this.example.objection)),
			),
		);
		const args = review(this.example, first, true);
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
		if (
			this.reviewStage === "comment" &&
			entry !== undefined &&
			now.includes("Explain the fallback")
		) {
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
		if (first.includes("# Questions\n")) {
			return completion(stream, tools, { name: "respond", args: answers(first) });
		}
		return completion(stream, tools, stream ? this.session(prompt) : this.judge(inputs, pixels));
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
