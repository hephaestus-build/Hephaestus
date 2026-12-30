import { defineTool } from "@earendil-works/pi-durable";
import { arr, obj, oneOf, opt, str } from "@earendil-works/pi-schema";
import { z } from "zod";
import { parts } from "#src/session/java.ts";
import { answered, keyed, placed, report, returned, type Desk } from "#src/session/tools.ts";
import { personText } from "#src/together/render.ts";

export const place = `You hold one item of work: its results, its news, the messages about it and its feedback plan. Everybody who can open the item reads what you write on it.
You never review. You receive results and decide what is said on the item, where and when. For a question that the results do not answer, ask for another look.
Before you write to a person, call person: it holds how to say it to them, what was said and how they answered.
Write on the item only with act. Name the plan entries that the action covers and what its text depends on. A refusal brings what changed: read it, decide again, and send again only what still holds.
Say nothing twice. When a problem is repaired or withdrawn, take back or correct what was said.
End the turn with the tool "end" and the reason for what you did.`;

// Where a comment on a line of a file stands, by the names of its input.
const anchor = z.object({
	path: z.string().min(1),
	line: z.coerce.number().int().positive(),
	end: z.coerce.number().int().positive().optional(),
});
const looked = z.strictObject({ review: z.string().min(1) });
export function tools(desk: Desk) {
	const { storage, journal, java } = desk;
	const item = parts(java.address).subject;
	return [
		defineTool({
			name: "person",
			description:
				"See a person as you may write to them on this item: the advice that applies now, what was already told and how they answered, and their earlier work in the open.",
			parameters: obj({ person: str() }),
			replay: "safe",
			execute: async (a, api) => {
				placed(desk, api);
				return report(
					personText(
						await java.together("person", `person:${api.callId}`, {
							session: java.address,
							item,
							person: a.person,
						}),
					),
				);
			},
		}),
		defineTool({
			name: "act",
			description:
				'Do one action that the integration offers on this item, such as a comment or an answer in a thread. "covers" names the plan entries that it tells or takes back. "dependsOn" names what its text rests on: "revision", "result:<problem>", "thread:<id>", "briefing:<person>". "input" is the action\'s input as a JSON object of texts. The text must be about each entry in "covers": it stands at the lines of the problem, or names something in it. For a problem without a place or a name, give in "words" the exact words of your text that tell it.',
			parameters: obj({
				kind: oneOf(["tell", "takeBack"]),
				covers: arr(str()),
				dependsOn: arr(str()),
				for: opt(str()),
				action: str(),
				input: str(),
				words: opt(arr(obj({ entry: str(), text: str() }))),
			}),
			replay: "safe",
			execute: async (a, api) => {
				const { turn } = placed(desk, api);
				const input = z.record(z.string(), z.string()).parse(JSON.parse(a.input));
				const back = returned(desk, turn, Object.values(input).join("\n"));
				if (back) {
					return back;
				}
				const key = await keyed(desk, turn, "say", a);
				const said = await java.together("say", key, {
					item,
					key,
					by: java.address,
					for: a.for,
					kind: a.kind,
					covers: a.covers,
					dependsOn: a.dependsOn,
					seen: turn.numbers[item]?.n ?? 0,
					text: input.text ?? Object.values(input).join("\n"),
					anchor: anchor.safeParse(input).data,
					words: Object.fromEntries((a.words ?? []).map((one) => [one.entry, one.text])),
					action: { name: a.action, input },
				});
				answered(desk, turn, key, said);
				if (said.ok) {
					return report("Saved. It is sent once, and the plan shows when it is there.");
				}
				// The refusal carries the news since the number that the turn read. The model
				// reads them here, so the next send is decided on the refusal's number.
				storage.transactionSync(() => {
					const news = said.news.some((one) => one.touches.includes("revision"));
					turn.numbers[item] = {
						n: said.n,
						revision: news ? undefined : turn.numbers[item]?.revision,
					};
					journal.learn(turn, said.news);
					journal.save(turn);
				});
				if (said.reason === "notInText") {
					return report(
						"Not sent (notInText). The text is not about each entry in covers. Say what is missing, or cover only what the text tells.",
					);
				}
				return report(
					[
						`Not sent (${said.reason}). This is new on the item:`,
						...said.news.map(
							(one) =>
								`- ${one.what}${one.touches.length === 0 ? "" : ` (${one.touches.join(", ")})`}${one.stops === "always" ? ": it changes what may be sent" : ""}`,
						),
						"Decide again. Send again only what still holds.",
					].join("\n"),
				);
			},
		}),
		defineTool({
			name: "leave",
			description: "Decide that a plan entry is not said on the item, with the reason.",
			parameters: obj({ entry: str(), reason: str() }),
			replay: "safe",
			execute: async (a, api) => {
				const { turn } = placed(desk, api);
				const key = await keyed(desk, turn, "leave", a);
				const left = await java.together("leave", key, {
					item,
					by: java.address,
					entry: a.entry,
					reason: a.reason,
				});
				answered(desk, turn, key, left);
				return report(left.ok ? "Left. It is not said on the item." : `Refused (${left.reason}).`);
			},
		}),
		defineTool({
			name: "another_look",
			description:
				"Ask for a review of this item at a revision with one question that the results do not answer. The result arrives later as news.",
			parameters: obj({ revision: opt(str()), question: str(), for: opt(str()) }),
			replay: "safe",
			execute: async (a, api) => {
				const { turn } = placed(desk, api);
				const key = await keyed(desk, turn, "review", a);
				const asked = await java.call(
					"review",
					{ key, item, ...a, cause: turn.cause },
					looked,
					key,
				);
				answered(desk, turn, key, asked);
				return report(
					"Asked. The result arrives as news on the item. Do not wait for it in this turn.",
				);
			},
		}),
	];
}
