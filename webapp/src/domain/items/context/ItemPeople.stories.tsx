import type { StoryContext } from "@storybook/react-vite";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import {
	figma,
	github,
	gitlab,
	outline,
	slack,
	wordsFor,
} from "@/stories/integrations/context-examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ItemPeople } from "./ItemPeople";

const meta = preview.meta({
	component: ItemPeople,
	parameters: { layout: "padded" },
	args: { here: github.here, relations: github.relations, wordsFor },
});

function rolesOf(canvas: StoryContext["canvas"]) {
	return within(canvas.getByLabelText("People"))
		.getAllByRole("term")
		.map((term) => {
			const group = term.parentElement ?? term;
			const entries = within(group).getAllByRole("definition");
			return `${term.textContent}: ${entries.map((entry) => entry.textContent).join(", ")}`;
		});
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

/** A thread. Everyone who wrote in it takes part, and an app that wrote is listed with them. */
export const Slack = meta.story({
	args: { here: slack.here, relations: slack.relations },
	play: async ({ canvas }) => {
		const roles = rolesOf(canvas);
		await expect(roles[0]).toMatch(/^Author: .*Iza Mora/u);
		await expect(roles[1]).toMatch(/^Participant: .*Teo Bell, .*Nori West, .*Switchyard.*App$/u);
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

/**
 * The reader cannot see one person. The entry says so, and the role keeps the word of the tool
 * of this work: "Created by" in Outline, not "Author".
 */
export const PersonNotAvailable = meta.story({
	args: {
		here: outline.here,
		relations: [
			{
				from: { reference: { availability: "UNAVAILABLE" } },
				type: "author_of",
				to: { reference: outline.here },
				fields: {},
				origin: "PROVIDER",
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(rolesOf(canvas)).toEqual(["Created by: Not available"]);
	},
});

/**
 * A type that this build does not know, with a person at its other end, is a relation with people.
 * From its start the type gives the role. From its other end nobody knows the role.
 */
export const UnknownType = meta.story({
	args: {
		relations: [
			...github.relations
				.filter(({ type, fields }) => type === "requested_from" && fields.state === "Approved")
				.map((relation) => ({ ...relation, fields: {}, type: "github.suggested_reviewer" })),
			...github.relations
				.filter(({ type }) => type === "author_of")
				.map((relation) => ({ ...relation, type: "github.subscribed_to" })),
		],
	},
	play: async ({ canvas }) => {
		await expect(rolesOf(canvas)).toEqual([
			expect.stringMatching(/^Suggested reviewer: .*Dune Lark/u),
			expect.stringMatching(/^Connected: .*Moss Pier.*subscribed to$/u),
		]);
	},
});

/** A renamed account says so once, beside its name. */
export const RenamedAccount = meta.story({
	args: {
		relations: github.relations
			.filter(({ type }) => type === "author_of")
			.map((relation) => ({
				...relation,
				from: {
					reference: isVisibleReference(relation.from.reference)
						? { ...relation.from.reference, traits: [{ code: "RENAMED", name: "Renamed" }] }
						: relation.from.reference,
				},
			})),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText(/Renamed/u)).toHaveLength(1);
	},
});

/** A read can return the people of the work nearby. Only a person of this work is listed. */
export const OnlyThisWork = meta.story({
	args: { here: gitlab.here },
	play: async ({ canvas }) => {
		await expect(canvas.queryByLabelText("People")).toBeNull();
	},
});

export const Missing = meta.story({
	args: { relations: [], missing: "UNSUPPORTED" },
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

/** A value without a space breaks inside the narrow page. */
export const Reflow = meta.story({
	args: {
		relations: github.relations.map((relation) =>
			relation.type === "requested_from"
				? { ...relation, fields: { state: "awaiting_review_".repeat(6) } }
				: relation,
		),
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(rolesOf(canvas)).toHaveLength(4);
		await expectNoPageOverflow();
	},
});
