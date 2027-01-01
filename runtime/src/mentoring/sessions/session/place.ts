import type { AssistantMessage } from "@earendil-works/pi-ai";
import { obj, oneOf, opt, str } from "@earendil-works/pi-schema";
import { z } from "zod";
import type { Line, PlaceNews } from "#src/reviews/workflows/contract/session.ts";
import { quote } from "#src/mentoring/sessions/together/render.ts";
import { answerOf } from "./tools.ts";

// What a turn knows of its place. The entry of the question keeps it, so a retry decides on the same.
export const told = z.object({
	// What the person wrote.
	words: z.string(),
	// Everybody sees the question. So everybody may see the answer.
	fromTop: z.boolean(),
	// The news held words of Hephaestus from this thread.
	spoke: z.boolean(),
	reach: z.array(z.enum(["TOP", "BOTH"])),
	// The other threads that this conversation has heard of.
	threads: z.array(z.string()),
});
type Told = z.infer<typeof told> & { thread: string };

export const destination = obj({
	place: oneOf(["here", "thread", "top", "both"], {
		description:
			"here: in the thread of the question. thread: in the other thread that you name. top: where everybody sees it. both: one message in the thread of the question that everybody sees too.",
	}),
	thread: opt(str({ description: "For thread: the id of that thread." })),
	asked: opt(
		str({
			description:
				"For top and both, if the question was asked in a thread: the exact words with which the person asks you to tell everybody.",
		}),
	),
	text: str({ minLength: 1, description: "The whole message. Nothing else is sent." }),
});
const call = z.object({
	place: z.enum(["here", "thread", "top", "both"]),
	thread: z.string().optional(),
	asked: z.string().optional(),
	text: z.string().trim().min(1),
});
const plain = (text: string) =>
	text
		.toLowerCase()
		.replaceAll(/[^\p{L}\p{N}]+/gu, " ")
		.trim();
// One word is in many messages. It shows no wish.
const asks = (words: string, asked = "") =>
	plain(asked).includes(" ") && ` ${plain(words)} `.includes(` ${plain(asked)} `);

interface Message {
	text: string;
	to: { thread: string; question?: string; reach?: "TOP" | "BOTH" };
}
// Where a message may go is a rule of this tool and not of the instructions. Returns the message, or why not.
export function addressed(input: unknown, { words, fromTop, reach, threads, thread }: Told) {
	const parsed = call.safeParse(input);
	if (!parsed.success) {
		return "Give a place and a text.";
	}
	const { place, text, asked } = parsed.data;
	switch (place) {
		case "here": {
			return { text, to: { thread } } satisfies Message;
		}
		case "thread": {
			const other = parsed.data.thread?.trim() ?? "";
			if (other === thread) {
				return { text, to: { thread } } satisfies Message;
			}
			return threads.includes(other)
				? ({ text, to: { thread: other, question: thread } } satisfies Message)
				: "You have not heard of this thread. Name a thread from what you were told, or answer here.";
		}
		case "top":
		case "both": {
			const wide = place === "top" ? "TOP" : "BOTH";
			if (!reach.includes(wide)) {
				return `Hephaestus cannot write to ${place} in this place. Answer here.`;
			}
			return fromTop || asks(words, asked)
				? ({ text, to: { thread, reach: wide } } satisfies Message)
				: "Nobody asked you to tell everybody. Answer here.";
		}
	}
}
// The one message of a turn: the call of `reply` that stands, or the final text.
export function messageOf(answer: AssistantMessage | undefined, asked: Told): Message | undefined {
	for (const part of answer?.content ?? []) {
		if (part.type === "toolCall" && part.name === "reply") {
			const message = addressed(part.arguments, asked);
			if (typeof message !== "string") {
				return message;
			}
		}
	}
	const text = answerOf(answer);
	return text ? { text, to: { thread: asked.thread } } : undefined;
}

const line = ({ by, at, text }: Line) => `${at} ${by ?? "You"}: ${quote(text)}`;
const section = (title: string, rows: readonly string[]) =>
	rows.length === 0 ? [] : [`${title}\n${rows.map((row) => `- ${row}`).join("\n")}`];
// What a conversation knew and could not read again.
export const lostText = (items: readonly string[]) =>
	items.length === 0
		? []
		: [
				`You knew ${items.map((item) => `item:${item}`).join(", ")} before. It could not be read again, so its content is not here now. If you need it for your answer, open it. If that fails, say that you cannot read that tool now. If you do not need it, do not mention it.`,
			];
// What the conversation has not heard. `answering` names the threads where another turn answers now.
export function newsText(
	news: PlaceNews,
	first: boolean,
	reach: readonly string[],
	answering: readonly string[],
) {
	const places = `Your message can go: here, thread${reach.includes("TOP") ? ", top" : ""}${reach.includes("BOTH") ? ", both" : ""}.`;
	if (news.state === "unavailable") {
		return [
			"The other messages of this place cannot be read now. Do not say that there are none.",
			places,
		].join("\n\n");
	}
	return [
		...(news.more ? ["This is not everything. Older messages are left out."] : []),
		...section(
			first
				? "Where everybody sees it"
				: "New where everybody sees it, since your last turn in this conversation",
			news.top.map(line),
		),
		...section(
			first ? "Other threads" : "Other threads with news since your last turn in this conversation",
			news.others.map(
				({ thread, item, messages, first: start, last }) =>
					`thread ${thread} in item:${item} began with ${line(start)}. ${String(messages)} new. The last one: ${line(last)}`,
			),
		),
		...section(first ? "Here so far" : "New here since your last turn", news.here.map(line)),
		...section("You are answering a question in these threads now", answering),
		places,
	].join("\n\n");
}
