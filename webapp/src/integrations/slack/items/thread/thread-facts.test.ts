import { expect, it } from "vitest";
import { exampleReference } from "@/stories/integrations/test-data";
import { authorOf, threadFacts, unknownAccount } from "./thread-facts";

const at = new Date("2026-03-02T09:00:00Z");
const maya = exampleReference({
	provider: "SLACK",
	kind: "person",
	id: "U07MAYA",
	title: "Maya Okafor",
});
const message = (id: string, reply: boolean, author?: typeof maya) => ({
	id,
	sentAt: at,
	author,
	reply,
	edited: false,
	text: "Text",
});

it("names an account only by the name that the tool gave", () => {
	expect(authorOf({ author: maya }).name).toBe("Maya Okafor");
	expect(authorOf({})).toBe(unknownAccount);
	expect(authorOf({ author: { ...maya, title: undefined, nativeLabel: undefined } })).toBe(
		unknownAccount,
	);
});

it("counts replies and people only for a complete thread", () => {
	const messages = [
		message("1", false, maya),
		message("2", true),
		message("3", true),
		message("4", true, maya),
	];
	const whole = threadFacts({ messages, incomplete: false, hasEarlier: false });
	expect(whole.replies).toBe(3);
	expect(whole.people?.map(({ person }) => person.name)).toStrictEqual(["Maya Okafor"]);
	expect(whole.hasUnnamed).toBe(true);

	const started = { by: authorOf({ author: maya }), at };
	expect(threadFacts({ messages, incomplete: false, hasEarlier: true })).toStrictEqual({ started });
	expect(
		threadFacts({ messages: messages.slice(1), incomplete: true, hasEarlier: false }),
	).toStrictEqual({ started: undefined });
});
