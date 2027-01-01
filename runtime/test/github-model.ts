import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { z } from "zod";

const request = z.object({
	model: z.literal("stand-in"),
	stream: z.boolean(),
	messages: z.array(
		z.object({
			role: z.string(),
			content: z.union([z.string(), z.array(z.object({ text: z.string().optional() }))]).nullish(),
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
const code = "const limit = input || 10;";
const description = "The default limit is ten to protect the queue.";
const comment = "Explain why the default limit is ten.";
const correction = "The description explains the default limit of ten. I missed that.";

function review(prompt: string, recheck: boolean) {
	assert.ok(prompt.includes("Explain the fallback") && prompt.includes("limits.ts"));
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

function say(entry: string, text: string, input?: Record<string, string | undefined>) {
	return {
		name: input ? "edit" : "comment",
		args: {
			kind: input ? "takeBack" : "tell",
			covers: [entry],
			dependsOn: ["revision"],
			text,
			words: [{ entry, text }],
			input: input ?? { place: "limits.ts#L1" },
		},
	};
}

/** Answer only the model requests. The session must see the plan and the actual comment that Java offers to edit. */
export class GitHubModel {
	stage: "review" | "comment" | "recheck" | "edit" | "done" = "review";
	failed = false;
	private entry?: string;

	verify() {
		assert.equal(this.failed, false);
		assert.equal(this.stage, "done");
	}

	private next(stream: boolean, prompt: string) {
		if (!stream) {
			assert.ok(this.stage === "review" || this.stage === "recheck");
			const args = review(prompt, this.stage === "recheck");
			this.stage = this.stage === "review" ? "comment" : "edit";
			return { name: "respond", args };
		}
		const now = prompt.split("Now. This replaces every earlier copy.").at(-1) ?? "";
		const entry = /^- (?<entry>\S+\|work): for .* on the work, planned/mu.exec(now)?.groups?.entry;
		if (this.stage === "comment" && entry !== undefined && now.includes("Explain the fallback")) {
			this.entry = entry;
			this.stage = "recheck";
			return say(entry, comment);
		}
		const previous = this.entry;
		if (
			this.stage === "edit" &&
			previous !== undefined &&
			now
				.split("\n")
				.some((line) => line.startsWith(`- ${previous}: `) && line.includes("a correction is owed"))
		) {
			const original =
				/^ {2}Earlier: (?<originalKey>[^,]+), a comment of \S+(?: in thread (?<thread>\S+))? "(?<text>.*)"$/mu.exec(
					now,
				)?.groups;
			assert.ok(original?.originalKey !== undefined && original.text === comment);
			this.stage = "done";
			return say(previous, correction, {
				originalKey: original.originalKey,
				thread: original.thread,
			});
		}
		return { name: "end", args: { reason: "No further action is due." } };
	}

	answer(raw: unknown) {
		const { messages, tools, stream } = request.parse(raw);
		const prompt = messages
			.filter((m) => m.role === "user")
			.map(({ content }) =>
				typeof content === "string" ? content : content?.map((part) => part.text).join("\n"),
			)
			.join("\n");
		const { name, args } = this.next(stream, prompt);
		assert.ok(tools.some((tool) => tool.function.name === name));
		const call = {
			index: 0,
			id: randomUUID(),
			type: "function",
			function: { name, arguments: JSON.stringify(args) },
		};
		const message = { role: "assistant", tool_calls: [call] };
		const usage = { prompt_tokens: 100, completion_tokens: 20 };
		const choice = { index: 0, finish_reason: "tool_calls" };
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
}
