import { defineTool } from "@earendil-works/pi-durable";
import { arr, obj, opt, str } from "@earendil-works/pi-schema";
import { z } from "zod";
import { replyId, type Turn } from "#src/mentoring/sessions/session/conversations.ts";
import { profile } from "#src/mentoring/sessions/session/java.ts";
import type { Link } from "#src/mentoring/sessions/session/timeline.ts";
import {
	answered,
	itemId,
	keyed,
	placed,
	report,
	returned,
	sending,
	type Desk,
} from "#src/mentoring/sessions/session/tools.ts";
import { delivery } from "#src/mentoring/sessions/session/wire.ts";
import { quote } from "#src/mentoring/sessions/together/render.ts";
import type { Delivery, DueFeedback } from "#src/reviews/workflows/contract/session.ts";

export const place = `This conversation is private: only this person reads it.
Their profile holds their goals and how they want feedback. A preference changes how you say a thing, never whether a serious problem is told. It also shapes the comments on their work that Hephaestus writes to them, where other people read the result but not the preference.
Before you talk about a problem of an item, take its plan entry with take. If it is refused, do not talk about that problem now.
checks show what Hephaestus observed in their work. When your answer is about a check, name it in links of reply with one sentence about it, and never write its id in the text.
When the person asks a question, answer it with your final text. Use reply to include check links or to send feedback when nobody asked. To remain silent, call end.`;

export const keep =
	"Only a saved preference shapes what Hephaestus writes on the work. You cannot pass on anything else from here yet. Never promise it. If the person asks for it, say so.";

// What is due goes into each request and not into the transcript, so the facts are never older than the request.
export const dueText = ({ id, name, question, work }: DueFeedback) =>
	[
		`Feedback is due for the person's own page. The same question was not met in several pieces of their work.
Page name: ${quote(name)}
Question: ${quote(question)}
Work, newest first:
${work
	.map(
		(one) =>
			`- item:${one.item}${one.name === undefined ? ", no name" : ` ${quote(one.name)}`}, ${one.at}, answer ${quote(one.answer)}${one.statements.length === 0 ? "" : `: ${one.statements.map((text) => quote(text)).join("; ")}`}`,
	)
	.join("\n")}`,
		`Save it with the tool feedback and the id ${id}. It needs no plan entry. Then call end. Do not write to the person about it.
- headline: name only the problem and where it occurs. The page shows its name beside it.
- text: one sentence for each piece of work, in the order above. Name the work, say in plain words what the review found and why it matters. If the work has no name, describe it from its result. End after the last piece of work.
- nextStep: the one change that helps most in the next piece of work. Do not combine changes.
Never count problems against the person or compare people. Never quote code or text from the work. Follow how the person wants feedback. If the text would add nothing useful, call end without saving.`,
	].join("\n\n");

const checks = z.discriminatedUnion("op", [
	z.strictObject({
		op: z.literal("list"),
		since: z.iso.datetime().optional(),
		limit: z.int().positive().optional(),
	}),
	z.strictObject({ op: z.literal("one"), id: z.string().min(1) }),
]);
const change = z.discriminatedUnion("op", [
	z
		.strictObject({
			op: z.literal("goal"),
			id: z.string().min(1).optional(),
			words: z.string().min(1).optional(),
			state: z.enum(["active", "reached", "ended"]),
		})
		.refine((goal) => goal.id !== undefined || goal.words !== undefined, "A new goal needs words"),
	z.strictObject({
		op: z.literal("preference"),
		on: z.union([z.literal("always"), z.strictObject({ kind: z.string(), id: z.string() })]),
		words: z.string().min(1),
		remove: z.literal(true).optional(),
	}),
]);

/** What a personal session reads after it took entries. An entry without evidence has words that cannot be read now. */
export function holds(
	entries: readonly string[],
	evidence: readonly { entry: string; text: string }[],
	takeBack: readonly string[],
): string {
	const named = new Set([...evidence.map((one) => one.entry), ...takeBack]);
	return [
		evidence.length === 0
			? "Taken, but you can tell none of these now."
			: "Taken. Only you tell these now, in this turn.",
		...evidence.map((one) => `- ${one.entry}: ${quote(one.text)}`),
		...entries
			.filter((entry) => !named.has(entry))
			.map((entry) => `- ${entry}: its words cannot be read now. Do not tell it.`),
		...takeBack.map(
			(entry) => `- ${entry}: the result changed after you said it. Correct it in words.`,
		),
	].join("\n");
}

export async function respond(
	desk: Desk,
	turn: Turn,
	text: string,
	references: readonly { id: string; text: string }[] = [],
) {
	const { storage, conversations, java } = desk;
	const to = turn.asked?.surface ?? { kind: "app" };
	// The app displays one link for each check.
	const links = new Map<string, Link>();
	for (const link of to.kind === "app" ? references : []) {
		const id = link.id.trim();
		const sentence = link.text.trim();
		if (id === "" || sentence === "") {
			return report("Not sent. A link needs the id of its check and one sentence about it.");
		}
		if (!links.has(id)) {
			const { found } = await java.checks({ op: "one", id });
			if (!found) {
				return report(
					`Not sent. No check has the id ${id}. Use an id from checks, or leave the link out.`,
				);
			}
		}
		links.set(id, { kind: "CHECK", id, text: sentence });
	}
	// The conversation can change while Java answers.
	if (!conversations.current(turn)) {
		return report("Superseded", true);
	}
	storage.transactionSync(() =>
		conversations.timeline.progress(
			turn,
			conversations.next(),
			"WRITING",
			undefined,
			to.kind === "app" ? text : undefined,
		),
	);
	let status: Delivery = { state: "confirmed", nativeId: replyId(turn) };
	if (to.kind === "tool") {
		// A direct message leaves through Java. The app message is a row of this store.
		const key = await keyed(desk, turn, "reply", { to, text });
		status = await java
			.call(
				"reply",
				sending(desk, turn, key, {
					key,
					to: { kind: "tool", place: to.place },
					message: replyId(turn),
					text,
				}),
				delivery,
				key,
			)
			.catch(() => ({ state: "uncertain", reason: "No delivery receipt" }));
	}
	// The message has left, also when the transcript was dropped meanwhile.
	const now = conversations.turn(turn.position);
	if (now && conversations.current(now)) {
		storage.transactionSync(() => conversations.finish(now, status, text, [...links.values()]));
	}
	return report(status.state === "confirmed" ? "Sent." : `Not confirmed: ${status.reason}`, true);
}

export function tools(desk: Desk) {
	const { java } = desk;
	return [
		defineTool({
			name: "quiet",
			description:
				"Pause feedback until the day the person requests (YYYY-MM-DD). Omit the date to resume. Serious findings still reach the person.",
			parameters: obj({ until: opt(str()) }),
			replay: "safe",
			execute: async (a, api) => {
				if (a.until !== undefined && !z.iso.date().safeParse(a.until).success) {
					return report("Give a date in YYYY-MM-DD format.");
				}
				const { turn } = placed(desk, api);
				const key = await keyed(desk, turn, "quiet", a);
				const answer = await java.together(
					"quiet",
					key,
					sending(desk, turn, key, { personal: java.address, key, ...a }),
				);
				answered(desk, turn, key, answer);
				return report(
					a.until === undefined
						? "Feedback has resumed."
						: `Feedback is paused until ${a.until} except for serious findings.`,
				);
			},
		}),
		defineTool({
			name: "reply",
			description:
				"Answer the person in this conversation. links names the checks that the answer is about: the id from checks, and one sentence about it.",
			parameters: obj({ text: str(), links: opt(arr(obj({ id: str(), text: str() }))) }),
			replay: "safe",
			execute: async (a, api) => {
				const { turn } = placed(desk, api);
				const text = z.string().trim().min(1).parse(a.text);
				const back = returned(desk, turn, text);
				if (back) {
					return back;
				}
				return respond(desk, turn, text, a.links);
			},
		}),
		defineTool({
			name: "checks",
			description:
				'What Hephaestus observed in this person\'s work. {"op":"list"} lists the checks, newest first; add "since" (a time) or "limit". {"op":"one","id":"..."} shows one in full, with its evidence.',
			parameters: obj({ request: str() }),
			replay: "safe",
			execute: async (a, api) => {
				const { text, items } = await java.checks(checks.parse(JSON.parse(a.request)));
				if (items) {
					desk.showed.set(api.callId, items);
				}
				return report(text);
			},
		}),
		defineTool({
			name: "feedback",
			description:
				"Save the feedback that is due on the person's own page. It sends no message. id is the id of what is due.",
			parameters: obj({ id: str(), headline: str(), text: str(), nextStep: str() }),
			replay: "safe",
			execute: async (a, api) => {
				const { turn } = placed(desk, api);
				const feedback = z
					.strictObject({
						id: z.uuid(),
						headline: z.string().trim().min(1),
						text: z.string().trim().min(1),
						nextStep: z.string().trim().min(1),
					})
					.safeParse(a);
				if (!feedback.success) {
					return report(
						"Not saved. Give the id of what is due, a headline, a text and a next step.",
					);
				}
				const { headline, text, nextStep } = feedback.data;
				const back = returned(desk, turn, [headline, text, nextStep].join("\n"));
				if (back) {
					return back;
				}
				const key = await keyed(desk, turn, "recurring", feedback.data);
				const { saved, refused } = await java.keep(
					sending(desk, turn, key, {
						feedback: feedback.data,
						looked: desk.conversations.restsOn(desk.conversations.transcriptOf(turn)),
					}),
					key,
				);
				answered(desk, turn, key, { saved, refused });
				return report(saved ? "Saved on the person's page." : `Not saved. ${refused ?? ""}`.trim());
			},
		}),
		defineTool({
			name: "take",
			description:
				"Take the private plan entries of an item before you talk about their problems. The answer holds the evidence, and what must be taken back.",
			parameters: obj({ item: str(), entries: arr(str()) }),
			replay: "safe",
			execute: async (a, api) => {
				const { turn } = placed(desk, api);
				// The token is the key. The end of the turn frees or settles what it holds.
				const item = itemId(a.item);
				const token = await keyed(desk, turn, "take", a, item);
				const taken = await java.together(
					"take",
					token,
					sending(desk, turn, token, {
						item,
						personal: java.address,
						token,
						entries: a.entries,
						// The person wrote in this turn, so a second voice on a point is an answer to them.
						...(turn.asked === undefined ? {} : { asked: true as const }),
					}),
				);
				answered(desk, turn, token, taken);
				desk.showed.set(api.callId, [item]);
				if (!taken.ok) {
					return report(
						taken.reason === "told"
							? "Refused (told). It stands on the work already. You may say that it is there, and explain it when the person asks."
							: `Refused (${taken.reason}). Do not talk about these points now.${taken.why === undefined ? "" : ` ${taken.why}`}${
									taken.reason === "held" ? " Somebody is saying them or has said them." : ""
								}`,
					);
				}
				return report(holds(a.entries, taken.evidence, taken.takeBack));
			},
		}),
		defineTool({
			name: "profile",
			description:
				'Change the person\'s profile when they ask for it or agree. The words are about this person only and name nobody else: a goal {"op":"goal","id":"the ID of a goal that you change, none for a new goal","words":"what they want to reach, none to keep the words of a goal that you change","state":"active, reached or ended"} or how they want feedback {"op":"preference","on":"always","words":"..."}. A new goal counts only in this workspace. Only the person can let it count everywhere, on the page of their goals. The words of a preference say only how, never why, and nothing else that the person told you.',
			parameters: obj({ change: str() }),
			replay: "safe",
			execute: async (a, api) => {
				const { turn } = placed(desk, api);
				const asked = change.parse(JSON.parse(a.change));
				const key = await keyed(desk, turn, "profile", asked);
				const saved = await java.call(
					"profile",
					sending(desk, turn, key, {
						key,
						change:
							asked.op === "goal"
								? { op: "goal", goal: { id: asked.id, words: asked.words, state: asked.state } }
								: {
										op: "preference",
										preference: { on: asked.on, words: asked.words },
										remove: asked.remove,
									},
					}),
					profile,
					key,
				);
				answered(desk, turn, key, saved);
				// The person can remove a goal while you talk. An ended goal is not shown to you.
				if (
					asked.op === "goal" &&
					asked.state !== "ended" &&
					!saved.goals.some(
						(goal) =>
							(asked.id === undefined || goal.id === asked.id) &&
							(asked.words === undefined || goal.words === asked.words) &&
							goal.state === asked.state,
					)
				) {
					return report("Not saved. The person has removed this goal.");
				}
				return report("Saved in the profile.");
			},
		}),
	];
}
