import { expect, it } from "vitest";
import { threadAuthors, threadFacts, unknownAccount } from "./thread-facts";

const at = new Date("2026-03-02T09:00:00Z");
const message = (ts: string, author: string, reply: boolean, authorName?: string) => ({
	ts,
	sentAt: at,
	author,
	authorName,
	reply,
	edited: false,
	text: "Text",
});

it("never names an account from its member ID", () => {
	const author = threadAuthors();
	expect(author({ author: "U07MAYA" })).toBe(unknownAccount);
	expect(author({ author: "U07MAYA", authorName: "Maya Okafor" }).name).toBe("Maya Okafor");
});

it("counts replies and people only for a complete thread", () => {
	const messages = [
		message("1", "U1", false, "Maya Okafor"),
		message("2", "U2", true),
		message("3", "U3", true),
		message("4", "U1", true, "Maya Okafor"),
	];
	const whole = threadFacts({ threadTs: "1", partial: false, messages });
	expect(whole.replies).toBe(3);
	expect(whole.people?.map(({ name }) => name)).toStrictEqual(["Maya Okafor"]);
	expect(whole.unknownPeople).toBe(2);

	const part = threadFacts({ threadTs: "1", partial: true, messages: messages.slice(1) });
	expect(part).toStrictEqual({ started: undefined });
});
