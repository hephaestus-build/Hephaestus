import type { StoryContext } from "@storybook/react-vite";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { figma, github, gitlab, outline, slack, wordsFor } from "./fixtures";
import { ItemPeople } from "./ItemPeople";

const meta = preview.meta({
	component: ItemPeople,
	parameters: { layout: "padded" },
	args: { here: github.here, relations: github.relations, wordsFor },
});

function rolesOf(canvas: StoryContext["canvas"]) {
	return within(canvas.getByLabelText("People"))
		.getAllByRole("term")
		.map((term) => `${term.textContent}: ${term.nextElementSibling?.textContent ?? ""}`);
}

/** A pull request. A review is asked of one person and of a team, and each request has a state. */
export const GitHub = meta.story({
	play: async ({ canvas }) => {
		const roles = rolesOf(canvas);
		await expect(roles).toHaveLength(4);
		await expect(roles[0]).toMatch(/^Author: .*Moss Pier/u);
		await expect(roles[2]).toMatch(
			/^Reviewer: .*Dune Lark.*State: Approved.*Maintainers.*State: Awaiting review/u,
		);
		await expect(roles[3]).toMatch(/^Participant: .*Jetty Fern.*tidekeeper.*Bot$/u);
		await expect(canvas.queryByText(/Atlas roadmap/u)).toBeNull();
	},
});

/** An issue with two assignees. */
export const GitLab = meta.story({
	args: { here: gitlab.here, relations: gitlab.relations },
	play: async ({ canvas }) => {
		const roles = rolesOf(canvas);
		await expect(roles[1]).toMatch(/^Assignee: .*Sol Marek.*Kit Oyelaran/u);
	},
});

/** A thread. Slack names who replied. An app that replied is listed with them. */
export const Slack = meta.story({
	args: { here: slack.here, relations: slack.relations },
	play: async ({ canvas }) => {
		const roles = rolesOf(canvas);
		await expect(roles[0]).toMatch(/^Author: .*Iza Mora/u);
		await expect(roles[1]).toMatch(/^Replied: .*Teo Bell.*Nori West.*Switchyard.*App$/u);
	},
});

/** A document. Outline names who created it, who edited it last and who worked on it. */
export const Outline = meta.story({
	args: { here: outline.here, relations: outline.relations },
	play: async ({ canvas }) => {
		const roles = rolesOf(canvas);
		await expect(roles[0]).toMatch(/^Created by: .*Ada Quist/u);
		await expect(roles[1]).toMatch(/^Last edited by: .*Ben Harrow/u);
		await expect(roles[2]).toMatch(/^Collaborator: .*Ben Harrow.*Cleo Marsh/u);
	},
});

/** A design file. Figma names who created the file and who commented. Nobody says who drew a layer. */
export const Figma = meta.story({
	args: { here: figma.here, relations: figma.relations },
	play: async ({ canvas }) => {
		await expect(rolesOf(canvas)).toEqual([
			expect.stringMatching(/^Author: .*Rhea Lindqvist/u),
			expect.stringMatching(/^Participant: .*Omar Vance/u),
		]);
	},
});

/** The reader cannot see one person. The role stays, and the entry says so in one sentence. */
export const PersonNotAvailable = meta.story({
	args: {
		relations: [
			{
				from: { reference: { availability: "UNAVAILABLE" } },
				type: "author_of",
				to: { reference: github.here },
				fields: {},
				origin: "PROVIDER",
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(rolesOf(canvas)[0]).toMatch(/^Author: \S/u);
	},
});

export const Missing = meta.story({
	args: { relations: [], missing: "unsupported" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The tool does not give this.")).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { relations: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByLabelText("People")).toBeNull();
		await expect(canvas.queryByRole("paragraph")).toBeNull();
	},
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(rolesOf(canvas)).toHaveLength(4);
		await expectNoPageOverflow();
	},
});
