import { defineTool } from "@earendil-works/pi-durable";
import { arr, bool, obj, opt, str } from "@earendil-works/pi-schema";
import { z } from "zod";
import type { Delivery } from "#src/contract/session.ts";
import { profile } from "#src/session/java.ts";
import { answered, keyed, placed, report, returned, type Desk } from "#src/session/tools.ts";
import { delivery } from "#src/session/wire.ts";
import { quote } from "#src/together/render.ts";

export const place = `You are this person's Mentor. This conversation is private: only this person reads it.
Their profile holds their learning goals and how they want feedback. A preference changes how you say a thing, never whether a serious problem is told.
Before you talk about a problem of an item, take its plan entry with take. If it is refused, do not talk about that problem now.
To let something from here reach the work, use brief or send: show the person the exact words first.
Call reply once for a useful answer. Otherwise call end.`;

const change = z.discriminatedUnion("op", [
	z.strictObject({
		op: z.literal("goal"),
		id: z.string().min(1),
		words: z.string().min(1),
		state: z.enum(["active", "reached", "ended"]),
	}),
	z.strictObject({
		op: z.literal("preference"),
		on: z.union([z.literal("always"), z.strictObject({ kind: z.string(), id: z.string() })]),
		words: z.string().min(1),
		remove: z.literal(true).optional(),
	}),
]);

export function tools(desk: Desk) {
	const { storage, journal, java } = desk;
	return [
		defineTool({
			name: "reply",
			description: "Answer the person in this conversation.",
			parameters: obj({ text: str() }),
			replay: "safe",
			execute: async (a, api) => {
				const { turn } = placed(desk, api);
				const text = z.string().trim().min(1).parse(a.text);
				const back = returned(desk, turn, text);
				if (back) {
					return back;
				}
				const to = turn.asked?.surface ?? { kind: "app" };
				storage.transactionSync(() =>
					journal.timeline.progress(
						turn,
						journal.next(),
						"WRITING",
						undefined,
						to.kind === "app" ? text : undefined,
					),
				);
				let status: Delivery = { state: "confirmed", nativeId: `reply:${turn.position}` };
				if (to.kind === "tool") {
					// A direct message leaves through Java. The app message is a row of this store.
					const key = await keyed(desk, turn, "reply", { to, text });
					status = await java
						.call(
							"reply",
							{ key, to, answers: turn.asked?.nativeId, replyTo: turn.asked?.replyTo, text },
							delivery,
							key,
						)
						.catch(() => ({ state: "uncertain", reason: "No delivery receipt" }));
				}
				if (journal.current(turn)) {
					storage.transactionSync(() => journal.finish(turn, status, text));
				}
				return report(
					status.state === "confirmed" ? "Sent." : `Not confirmed: ${status.reason}`,
					true,
				);
			},
		}),
		defineTool({
			name: "take",
			description:
				'Take the private plan entries of an item before you talk about their problems. The answer holds the evidence, and what must be taken back. Set "asked" only if the person asked you about these points and waits for your answer. Then you may also talk about what Hephaestus already said on the work.',
			parameters: obj({ item: str(), entries: arr(str()), asked: opt(bool()) }),
			replay: "safe",
			execute: async (a, api) => {
				const { turn } = placed(desk, api);
				// The token is the key. The end of the turn frees or settles what it holds.
				const token = await keyed(desk, turn, "take", a, a.item);
				const taken = await java.together("take", token, {
					item: a.item,
					mentor: java.address,
					token,
					entries: a.entries,
					...(a.asked === true ? { asked: true } : {}),
				});
				answered(desk, turn, token, taken);
				if (!taken.ok) {
					return report(
						`Refused (${taken.reason}). Do not talk about these problems now.${
							taken.reason === "held" ? " Somebody is saying them or has said them." : ""
						}`,
					);
				}
				return report(
					[
						"Taken. Only you tell these now, in this turn.",
						...taken.evidence.map((one) => `- ${one.entry}: ${quote(one.text)}`),
						...taken.takeBack.map(
							(entry) => `- ${entry}: the result changed after you said it. Correct it in words.`,
						),
					].join("\n"),
				);
			},
		}),
		defineTool({
			name: "profile",
			description:
				'Change the person\'s profile when they ask for it or agree: a learning goal {"op":"goal","id":"new id or the goal\'s id","words":"...","state":"active"} or how they want feedback {"op":"preference","on":"always","words":"..."}.',
			parameters: obj({ change: str() }),
			replay: "safe",
			execute: async (a, api) => {
				const { turn } = placed(desk, api);
				const asked = change.parse(JSON.parse(a.change));
				const key = await keyed(desk, turn, "profile", asked);
				const saved = await java.call(
					"profile",
					{
						key,
						change:
							asked.op === "goal"
								? { op: "goal", goal: { ...asked, op: undefined, startedBy: "mentor" } }
								: {
										op: "preference",
										preference: { on: asked.on, words: asked.words },
										remove: asked.remove,
									},
					},
					profile,
					key,
				);
				answered(desk, turn, key, saved);
				return report("Saved in the profile.");
			},
		}),
	];
}
