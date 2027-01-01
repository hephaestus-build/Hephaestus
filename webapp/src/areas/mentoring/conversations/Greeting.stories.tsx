import type { Decorator } from "@storybook/react-vite";
import { Link } from "@tanstack/react-router";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { type WorkOption, WorkOptionsContext } from "@/domain/items/work-options";

import { Greeting } from "./Greeting";

/**
 * The welcome of a conversation that has not started. Its example questions are about the
 * workspace's practices, so each one works before any review of the developer's work.
 */
const meta = preview.meta({
	component: Greeting,
	parameters: { layout: "centered" },
	args: { onAsk: fn(), goalsLink: <Link to="/our-work" />, practiceReviews: true },
});

/**
 * What a person sees first in a new workspace: what Hephaestus does here, a question to start with,
 * and the way to their learning goals. Selecting an example hands its words to the composer; it sends nothing.
 */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByText(/Hephaestus checks your work against the practices/u),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Set a learning goal" })).toHaveAttribute(
			"href",
			"/our-work",
		);
		const examples = canvas.getByRole("list", { name: "Example questions" });
		await expect(examples).toBeVisible();
		await userEvent.click(
			canvas.getByRole("button", { name: "Which practices apply in this workspace?" }),
		);
		await expect(args.onAsk).toHaveBeenLastCalledWith("Which practices apply in this workspace?");
	},
});

const change = {
	key: "gitlab.merge_request",
	statuses: [],
	provider: "GITLAB",
	kind: "gitlab.merge_request",
	group: "Code changes",
	name: { one: "merge request", many: "merge requests" },
	part: { one: "file", many: "files" },
	roles: ["AUTHOR"],
	events: [],
	peopleRoles: [],
	onWork: [],
} satisfies WorkOption;

const documentOption = {
	key: "outline.document",
	statuses: [],
	provider: "OUTLINE",
	kind: "outline.document",
	group: "Documents",
	name: { one: "document", many: "documents" },
	part: { one: "section", many: "sections" },
	roles: ["AUTHOR"],
	events: [],
	peopleRoles: [],
	onWork: [],
} satisfies WorkOption;

function withKinds(...options: WorkOption[]): Decorator {
	return function WithKinds(Story) {
		return (
			<WorkOptionsContext value={options}>
				<Story />
			</WorkOptionsContext>
		);
	};
}

export const GitLabWork = meta.story({
	decorators: [withKinds(change)],
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", {
				name: "What does a merge request that meets this workspace’s practices look like?",
			}),
		).toBeVisible();
	},
});

export const Documents = meta.story({
	decorators: [withKinds(documentOption)],
	play: async ({ canvas, userEvent, args }) => {
		const question = "What does a document that meets this workspace’s practices look like?";
		await userEvent.click(canvas.getByRole("button", { name: question }));
		await expect(args.onAsk).toHaveBeenLastCalledWith(question);
	},
});

export const MixedWork = meta.story({
	decorators: [withKinds(change, documentOption)],
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", {
				name: "What does a piece of work that meets this workspace’s practices look like?",
			}),
		).toBeVisible();
	},
});

/** A workspace that reviews no practices makes no claim about reviews of the person's work. */
export const WithoutPracticeReviews = meta.story({
	args: { practiceReviews: false },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/Hephaestus checks your work/u)).toBeNull();
		await expect(canvas.getByText(/Ask why you got feedback/u)).toBeVisible();
	},
});

/** Without a way to ask, the welcome offers no examples. Without a page of goals, it names none. */
export const WithoutExamples = meta.story({
	args: { onAsk: undefined, goalsLink: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list", { name: "Example questions" })).toBeNull();
		await expect(canvas.queryByRole("link", { name: "Set a learning goal" })).toBeNull();
	},
});
