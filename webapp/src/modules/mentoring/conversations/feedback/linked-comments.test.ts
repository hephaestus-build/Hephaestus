import { expect, it } from "vitest";

import { linkedComments } from "./linked-comments";

it("keeps both receipts for a shared destination, omitting only comments with no link", () => {
	const postedAt = new Date("2026-12-01T10:00:00Z");
	const url = "https://review.example.org/comment/7";
	const copy = { kind: "REVIEW", postedAt, externalUrl: url };
	expect(
		linkedComments([
			{ ...copy, id: "one" },
			{ ...copy, id: "other", externalUrl: " " },
			{ ...copy, id: "two" },
		]),
	).toStrictEqual([
		{ id: "one", url },
		{ id: "two", url },
	]);
});
