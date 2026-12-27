import { expect, it } from "vitest";

import { groupExamples } from "./docs-examples";

const play = () => undefined;
const initial = { moduleExport: {} };
const keyboard = { moduleExport: { play, parameters: { docs: { source: {}, description: {} } } } };

it("lists each interaction next to its starting point without repeating that preview", () => {
	const pressed = { moduleExport: { args: { pressed: true } } };
	const pointer = { moduleExport: { name: "Pointer", play } };
	expect(groupExamples([initial, keyboard, pressed, pointer])).toStrictEqual([
		{ story: initial, interactions: [keyboard, pointer] },
		{ story: pressed, interactions: [] },
	]);
});

it("keeps the first preview and every distinct setup, even when all stories have plays", () => {
	const stories = [
		keyboard,
		{ moduleExport: { render: () => null, play } },
		{ moduleExport: { globals: { theme: "dark" }, play } },
		{ moduleExport: { parameters: { docs: { story: { inline: false } } }, play } },
		{ moduleExport: { parameters: { router: { initialUrl: "/admin" } }, play } },
		{ moduleExport: { decorators: [() => null], play } },
		{ moduleExport: { play }, usesMount: true },
	];
	expect(groupExamples(stories)).toStrictEqual(
		stories.map((story) => ({ story, interactions: [] })),
	);
});
