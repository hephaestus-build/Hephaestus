import { expect, it } from "vitest";
import { workComments } from "./work-comments";

it("puts the problems of one unconfirmed comment together, and leaves out a state it does not know", () => {
	const entry = { state: "SAYING", unsure: true, sendKey: "w-1" } as const;
	const checks = [
		{
			problems: [
				{ id: "p1", summary: "First." },
				{ id: "p2", summary: "Second." },
			],
		},
	];
	const decidedAt = new Date(Date.UTC(2026, 2, 21, 8, 20, 1));
	const plain = { answered: undefined, removal: undefined, removalKey: undefined };
	expect(
		workComments(
			{
				n: 4,
				canDecide: true,
				entries: [
					{ ...entry, problemId: "p1", person: 7 },
					{ ...entry, problemId: "p2", person: 7 },
					{ problemId: "p3", state: "SAID", unsure: false, decidedBy: "Lena", decidedAt },
					{ problemId: "p1", person: 8, state: "PLANNED", unsure: false },
					// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- A later server can send a new state.
					{ problemId: "p4", state: "LATER" as "SAID", unsure: false },
				],
			},
			checks,
		),
	).toStrictEqual([
		{ id: "w-1", state: "unconfirmed", problems: ["First.", "Second."], ...plain },
		{ id: "p3/", state: "sent", problems: [], ...plain, answered: { by: "Lena", at: decidedAt } },
		{ id: "p1/8", state: "waiting", problems: ["First."], ...plain },
	]);
});

it("joins the problems of one comment that its author can have removed", () => {
	const said = { state: "SAID", unsure: false, commentKey: "c-1" } as const;
	expect(
		workComments(
			{
				n: 4,
				canDecide: true,
				entries: [
					{ ...said, problemId: "p1", removal: "HELD" },
					{ ...said, problemId: "p2", removal: "HELD" },
					// An admin sees what became of the request, and has no key for one.
					{ ...said, problemId: "p3", commentKey: undefined, removal: "REMOVED" },
					{ problemId: "p4", state: "SAYING", unsure: false, removal: "REMOVED" },
					{ problemId: "p5", state: "SAYING", unsure: true, removal: "REMOVED" },
				],
			},
			[],
		).map(({ id, state, removal, removalKey }) => ({ id, state, removal, removalKey })),
	).toStrictEqual([
		{ id: "c-1", state: "sent", removal: "held", removalKey: "c-1" },
		{ id: "p3/", state: "removed", removal: undefined, removalKey: undefined },
		{ id: "p4/", state: "removed", removal: undefined, removalKey: undefined },
		{ id: "p5/", state: "removed", removal: undefined, removalKey: undefined },
	]);
});
