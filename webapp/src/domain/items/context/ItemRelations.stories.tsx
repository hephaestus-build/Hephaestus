import type { StoryContext } from "@storybook/react-vite";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import {
	figma,
	github,
	gitlab,
	outline,
	slack,
	wordsFor,
} from "@/stories/integrations/context-examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ItemRelations } from "./ItemRelations";

const meta = preview.meta({
	component: ItemRelations,
	parameters: { layout: "padded" },
	args: { here: github.here, relations: github.relations, wordsFor },
});

function rowsOf(canvas: StoryContext["canvas"]) {
	return within(canvas.getByRole("list", { name: "Linked work" }))
		.getAllByRole("listitem")
		.map((row) => row.textContent);
}

/**
 * A pull request. The status belongs to its place in the Project, and people have their own list.
 * The tool gave the mention first. The rows keep the order of the groups, with the mention last.
 */
export const GitHub = meta.story({
	play: async ({ canvas, args }) => {
		const rows = rowsOf(canvas);
		await expect(args.relations.slice(0, 1)).toMatchObject([{ type: "mentions" }]);
		await expect(rows).toHaveLength(5);
		await expect(rows[0]).toMatch(/^Closes.*#41/u);
		await expect(rows[2]).toMatch(/^Project.*Atlas roadmap.*Status: In review/u);
		await expect(rows[4]).toMatch(/^Mentioned in.*#52.*found in a comment$/u);
		// The comment is named once, as the place of the words.
		await expect(rows[4]).not.toMatch(/comment.*comment/u);
		await expect(canvas.queryByText("Moss Pier")).toBeNull();
	},
});

/** An issue. GitLab names both directions of a block, and the closing merge request points here. */
export const GitLab = meta.story({
	args: { here: gitlab.here, relations: gitlab.relations },
	play: async ({ canvas }) => {
		const rows = rowsOf(canvas);
		await expect(rows[0]).toMatch(/^Parent.*Offline routes/u);
		await expect(rows.find((row) => row.startsWith("Is blocked by"))).toMatch(/#4/u);
		await expect(rows.find((row) => row.startsWith("Blocks"))).toMatch(/#9/u);
		await expect(rows.find((row) => row.startsWith("Closed by"))).toMatch(/!18/u);
	},
});

/** A thread. A message in it names an issue in another tool, and a message elsewhere shares it. */
export const Slack = meta.story({
	args: { here: slack.here, relations: slack.relations },
	play: async ({ canvas }) => {
		const rows = rowsOf(canvas);
		await expect(rows[0]).toMatch(/^In.*maps/u);
		await expect(rows.find((row) => row.startsWith("Also sent to"))).toMatch(/maps/u);
		await expect(rows.find((row) => row.startsWith("Shared in"))).toMatch(/in a message$/u);
		await expect(rows.find((row) => row.startsWith("Mentions"))).toMatch(
			/#41.*found in a message/u,
		);
	},
});

/** A document. A backlink is a relation of Outline. A link in its text to a pull request is found. */
export const Outline = meta.story({
	args: { here: outline.here, relations: outline.relations },
	play: async ({ canvas }) => {
		const rows = rowsOf(canvas);
		await expect(rows[0]).toMatch(/^Collection.*Field notes/u);
		await expect(rows[1]).toMatch(/^Nested under.*Routes/u);
		await expect(rows[2]).toMatch(/^Nested document.*Ferry timetable/u);
		await expect(rows.find((row) => row.startsWith("Backlink"))).toMatch(/Harbour handbook/u);
		await expect(rows.find((row) => row.startsWith("Links to"))).toMatch(/#18.*found in the text/u);
	},
});

/** A design file. A branch of a file, an instance and a dev resource are relations of Figma alone. */
export const Figma = meta.story({
	args: { here: figma.here, relations: figma.relations },
	play: async ({ canvas }) => {
		const rows = rowsOf(canvas);
		await expect(rows[0]).toMatch(/^Project.*Mobile/u);
		await expect(rows[1]).toMatch(/^Branch(?! of).*Saved stops/u);
		await expect(rows.find((row) => row.startsWith("Dev resource"))).toMatch(/#18/u);
		await expect(rows.find((row) => row.startsWith("Instance of"))).toMatch(
			/Trail library.*in a layer$/u,
		);
		await expect(rows.find((row) => row.startsWith("Mentioned in"))).toMatch(
			/found in a message$/u,
		);
	},
});

/** The reader cannot open one end. The row stays, and the end says so in one sentence. */
export const EndNotAvailable = meta.story({
	args: {
		relations: [
			{
				from: { reference: github.here },
				type: "closes",
				to: { reference: { availability: "UNAVAILABLE" } },
				fields: {},
				origin: "PROVIDER",
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(rowsOf(canvas)).toEqual(["ClosesWork unavailable"]);
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

/**
 * The reader cannot see the start of a relation, so its tool is not known.
 * The tool of this work names the relation: "Is blocked by" in GitLab, not "Blocked by".
 */
export const StartNotAvailable = meta.story({
	args: {
		here: gitlab.here,
		relations: [
			...gitlab.relations.filter(({ type }) => type === "blocks"),
			{
				from: { reference: { availability: "UNAVAILABLE" } },
				type: "blocks",
				to: { reference: gitlab.here },
				fields: {},
				origin: "PROVIDER",
			},
		],
	},
	play: async ({ canvas }) => {
		const rows = rowsOf(canvas);
		await expect(rows).toContain("Is blocked byWork unavailable");
		await expect(rows.filter((row) => row.startsWith("Blocked by"))).toHaveLength(0);
	},
});

/** A type that this build does not know keeps its own name. */
export const UnknownType = meta.story({
	args: {
		relations: github.relations
			.slice(1, 2)
			.map((relation) => ({ ...relation, type: "github.tracked_in" })),
	},
	play: async ({ canvas }) => {
		await expect(rowsOf(canvas)[0]).toMatch(/^Tracked in.*#41/u);
	},
});

/**
 * The same type, read from its other end. Nobody knows its words from there.
 * The row says only that the other work links here, and keeps the name of the type as a note.
 */
export const UnknownTypeFromTheOtherEnd = meta.story({
	args: {
		relations: github.relations.slice(1, 2).map(({ from, to, ...relation }) => ({
			...relation,
			from: to,
			to: from,
			type: "github.tracked_in",
		})),
	},
	play: async ({ canvas }) => {
		await expect(rowsOf(canvas)[0]).toMatch(/^Linked from.*#41.*tracked in$/u);
	},
});

/** The same type with a person at its other end is not linked work. People lists it. */
export const UnknownTypeWithAPerson = meta.story({
	args: {
		relations: github.relations
			.filter(({ type }) => type === "author_of" || type === "assigned_to")
			.map((relation) => ({ ...relation, type: "github.subscribed_to" })),
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

/** A read can return relations of the work nearby. Only a relation with one end here is a row. */
export const OnlyThisWork = meta.story({
	args: {
		here: figma.here,
		relations: [
			...figma.relations.slice(0, 1),
			{
				from: { reference: figma.here, part: { type: "node", key: "12:48" } },
				type: "figma.instance_of",
				to: { reference: figma.here, part: { type: "node", key: "3:7" } },
				fields: {},
				origin: "PROVIDER",
			},
			...github.relations.slice(1, 2),
		],
	},
	play: async ({ canvas }) => {
		await expect(rowsOf(canvas)).toEqual([expect.stringMatching(/^Project.*Mobile/u)]);
	},
});

/** The read gave less than the tool has. The list says so and concludes nothing from it. */
export const Missing = meta.story({
	args: { missing: "REFUSED" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The tool refused to give part of this.")).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { relations: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list")).toBeNull();
		await expect(canvas.queryByRole("paragraph")).toBeNull();
	},
});

/** A value without a space, such as a branch name, breaks inside the narrow page. */
export const Reflow = meta.story({
	args: {
		relations: github.relations.map((relation) =>
			relation.type === "planned_in"
				? { ...relation, fields: { ...relation.fields, branch: "release_candidate_".repeat(6) } }
				: relation,
		),
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(rowsOf(canvas)).toHaveLength(5);
		await expectNoPageOverflow();
	},
});
