import { defineTool } from "@earendil-works/pi-durable";
import { arr, int, obj, oneOf, opt, str } from "@earendil-works/pi-schema";
import { z } from "zod";
import { parts } from "#src/mentoring/sessions/session/java.ts";
import {
	answered,
	decided,
	keyed,
	placed,
	report,
	returned,
	sending,
	type Desk,
} from "#src/mentoring/sessions/session/tools.ts";
import type { Together } from "#src/mentoring/sessions/together/contract.ts";
import { personText } from "#src/mentoring/sessions/together/render.ts";
import type { Java } from "#src/reviews/workflows/contract/boundary.ts";

// How a comment on the work reads. Everybody who can open the work reads it.
const writing = `Write everything that one review found in one comment. Each comment sends one notification.
Put the most serious finding first, and at most three findings in one comment. Leave out the rest with leave. A serious finding is said, also if it is the fourth.
In the first sentence of the text, name the most serious problem and where it is, in plain words.
Use a note only for a line that the change touches, and keep the details and the next step there. Say no point twice.
Write like a kind colleague, to the person as "you": what you found and where, why it matters in this work, and one concrete next step. Two to four short sentences for each point.
Say nothing about ability or effort, do not guess an intent, and give no praise out of habit.
A point that the plan marks as done well can end the comment with one sentence: what was done in this work and why it helps, never a judgment of the person. Do not write a comment for it alone.
Claim only what the finding and its quotes show, with their limits. Never say that something is missing everywhere.
Never repeat a key, a token or a password. For one in a commit, say that it has to be replaced and removed from the history. Suggest no other change of pushed commits.
Write no links, mentions, images or HTML. Put code in backticks.`;

export const place = `You hold one item of work: its results, its news, the messages about it and its feedback plan. Everybody who can open the item reads what you write on it.
You never review. A review gives results and writes nothing. You decide what is said on the item, where and when, and also that nothing is said. For a question that the results do not answer, ask for another look.
Before you write to a person, call person: it holds what was said and how they answered. "Now" can hold how they want feedback.
Use only the actions offered on this item. Read "How to write on the item" first. Name the plan entries that the action covers and what its text depends on. A refusal brings what changed: read it, decide again, and send again only what still holds.
A review of a board waits for you while "Now" lists BOARD_FEEDBACK. The feedback of a board has no entry in the plan, and people read it in the app. Give it with BOARD_FEEDBACK, or decide with NO_BOARD_FEEDBACK that nothing is said.
A private explanation never replaces a comment on the work. Do not repeat a comment. When a problem is repaired or withdrawn, take back or correct what was said.
End the turn with the tool "end" and the reason for what you did.

How to write on the item
${writing}`;

export type Offer = Omit<Java["offers"]["response"]["offers"][number], "own">;
const anchor = obj({
	path: str({ minLength: 1 }),
	line: opt(int({ minimum: 1 })),
	end: opt(int({ minimum: 1 })),
});
export function parameters({ inputs }: Offer) {
	const fields = inputs
		.filter((field) => field.name !== "text")
		.map(({ name, words, required }) => {
			const field = str({ description: words, minLength: 1 });
			return [name, required ? field : opt(field)] as const;
		});
	const text = inputs.find((field) => field.name === "text");
	return obj({
		kind: oneOf(["tell", "takeBack"]),
		covers: arr(str()),
		dependsOn: arr(str()),
		for: opt(str()),
		text: str({
			description: text?.words ?? "What people will read.",
			minLength: text?.required === true ? 1 : 0,
		}),
		notes: opt(
			arr(obj({ text: str({ minLength: 1, maxLength: 2000 }), anchor }), { maxItems: 30 }),
		),
		input: obj(Object.fromEntries(fields)),
		words: arr(obj({ entry: str(), text: str() })),
	});
}
const looked = z.union([
	z.strictObject({ review: z.string().min(1) }),
	z.strictObject({ refused: z.string().min(1) }),
]);
export function tools(desk: Desk, offers: readonly Offer[]) {
	const { java } = desk;
	const item = parts(java.address).subject;
	return [
		defineTool({
			name: "person",
			description:
				"See a person as you may write to them on this item: what was already told and how they answered, and their earlier work in the open.",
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
		...offers.map((offer) =>
			defineTool({
				name: offer.name,
				description: `${offer.words} In covers, list the plan entries you address. In words, quote the text for each entry. In dependsOn, name what must still hold when you send, such as revision or thread:<id>.`,
				parameters: parameters(offer),
				replay: "safe",
				execute: async (a, api) => {
					const { turn } = placed(desk, api);
					const { text, notes = [] } = a;
					const input = z.record(z.string(), z.string()).parse(a.input);
					if (offer.inputs.some((field) => field.name === "text")) {
						input.text = text;
					}
					const back = returned(desk, turn, [text, ...notes.map((one) => one.text)].join("\n"));
					if (back) {
						return back;
					}
					const key = await keyed(desk, turn, "say", { action: offer.name, ...a });
					const request = sending(desk, turn, key, {
						item,
						key,
						by: java.address,
						for: a.for,
						kind: a.kind,
						covers: a.covers,
						dependsOn: a.dependsOn,
						seen: turn.numbers[item]?.n ?? 0,
						text,
						notes,
						words: Object.fromEntries(a.words.map((one) => [one.entry, one.text])),
						looked: desk.conversations.restsOn(desk.conversations.transcriptOf(turn), item),
						action: { name: offer.name, input },
					} satisfies Together["say"]["request"]);
					const said = await java.together("say", key, request);
					answered(desk, turn, key, said);
					if (said.ok) {
						return report("Saved. It is sent once, and the plan shows when it is there.");
					}
					decided(desk, turn, item, said);
					if (said.reason === "notAllowed") {
						return report(`Not sent. ${said.why ?? "It may not be said here now."}`);
					}
					if (said.reason === "notInText") {
						return report(
							"Not sent (notInText). The text is not about each entry in covers. Do one of four things: place the comment at the lines of the finding, name its file and line or a name of it in the text, copy into words the exact words of the text that tell the entry, or take the entry out of covers.",
						);
					}
					if (said.news.length === 0) {
						return report(
							`Not sent (${said.reason}). Nothing is new on the item, so the same call is refused again. Call look to see the state of each entry in covers.`,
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
		),
		defineTool({
			name: "leave",
			description:
				'Decide that a plan entry is not said on the item, with the reason. A serious finding also needs "because": it is fixed, it is said there already, or it is wrong after a look at the code.',
			parameters: obj({
				entry: str(),
				reason: str(),
				because: opt(oneOf(["fixed", "saidThere", "wrong"])),
			}),
			replay: "safe",
			execute: async (a, api) => {
				const { turn } = placed(desk, api);
				const key = await keyed(desk, turn, "leave", a);
				const left = await java.together(
					"leave",
					key,
					sending(desk, turn, key, {
						item,
						by: java.address,
						entry: a.entry,
						reason: a.reason,
						because: a.because,
					}),
				);
				answered(desk, turn, key, left);
				if (!left.ok && left.reason === "noReason") {
					return report(
						'Refused (noReason). This finding is serious: give "because" as fixed, saidThere or wrong. If none is true, say it on the item.',
					);
				}
				return report(left.ok ? "Left. It is not said on the item." : `Refused (${left.reason}).`);
			},
		}),
		defineTool({
			name: "another_look",
			description:
				"Ask for a review of this item with one question that the results do not answer. Give the revision that the question is about, as the plan shows it. The result arrives later as news.",
			parameters: obj({ revision: opt(str()), question: str() }),
			replay: "safe",
			execute: async (a, api) => {
				const { turn } = placed(desk, api);
				const key = await keyed(desk, turn, "review", a);
				const asked = await java.call(
					"review",
					sending(desk, turn, key, { key, item, ...a, cause: turn.cause }),
					looked,
					key,
				);
				answered(desk, turn, key, asked);
				return report(
					"refused" in asked
						? `Not asked. ${asked.refused}`
						: "Asked. The result arrives as news on the item. Do not wait for it in this turn.",
				);
			},
		}),
	];
}
