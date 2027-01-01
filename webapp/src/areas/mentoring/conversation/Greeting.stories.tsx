import type { Decorator } from "@storybook/react-vite";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { type WorkOption, WorkOptionsContext } from "@/lib/work-options";

import { Greeting } from "./Greeting";

/**
 * The welcome of a conversation that has not started. Its example questions are about the
 * workspace's practices, so each one works before any review of the developer's work.
 */
const meta = preview.meta({
	component: Greeting,
	parameters: { layout: "centered" },
	args: { onAsk: fn() },
});

/** Selecting an example hands its words to the composer; it sends nothing. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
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

/** Without a way to ask, the welcome offers no examples. */
export const WithoutExamples = meta.story({
	args: { onAsk: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list", { name: "Example questions" })).toBeNull();
	},
});
