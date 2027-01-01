import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { GitLabGroup, GitLabProject } from "@/api/types.gen";

import { makeGroup } from "@/stories/workspace-wizard";
import { GitLabConnectSteps } from "./GitLabConnectSteps";
import type { PagedChoices } from "./PagedChoiceList";
import { createInitialWizardState, type WizardState } from "./wizard-context";

const group = makeGroup(1, "Hephaestus", "ls1intum/hephaestus");

function state(changes: Partial<WizardState> = {}): WizardState {
	return { ...createInitialWizardState("https://gitlab.com"), ...changes };
}

function list<Item>(choices: PagedChoices<Item>) {
	return { choices, onSearch: fn(), onPreviousPage: fn(), onNextPage: fn() };
}

function page<Item>(items: Item[]): PagedChoices<Item> {
	return { status: "ready", items, page: 1, hasNextPage: false, search: "" };
}

/** The steps of a new GitLab connection: a token, then a group, then its projects. */
const meta = preview.meta({
	component: GitLabConnectSteps,
	parameters: { layout: "padded" },
	args: {
		state: state(),
		dispatch: fn(),
		headingId: "gitlab-step",
		checking: false,
		checkError: undefined,
		onCheck: fn(),
		groups: list<GitLabGroup>({ status: "loading" }),
		loadingGroups: false,
		projects: list<GitLabProject>({ status: "loading" }),
		onScopeChange: fn(),
		connecting: false,
		onNext: fn(),
		onBack: fn(),
		onConnect: fn(),
	},
});

/** The step has one button. It checks the token, and the route goes on when GitLab accepts it. */
export const Token = meta.story({
	args: { state: state({ accessToken: "glpat-abc123def456" }) },
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getAllByRole("button", { name: /next|check|validate/iu })).toHaveLength(1);
		await userEvent.click(canvas.getByRole("button", { name: "Next" }));
		await expect(args.onCheck).toHaveBeenCalledWith({
			accessToken: "glpat-abc123def456",
			serverUrl: "https://gitlab.com",
		});
		await expect(args.onNext).not.toHaveBeenCalled();
	},
});

/** Without a token, the button says what is missing and moves focus to the field. */
export const TokenMissing = meta.story({
	play: async ({ canvas, args, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Next" }));
		await expect(canvas.getByText("Enter an access token")).toBeVisible();
		await expect(canvas.getByLabelText("Access token")).toHaveFocus();
		await expect(args.onCheck).not.toHaveBeenCalled();
	},
});

export const TokenChecking = meta.story({
	args: { state: state({ accessToken: "glpat-abc123def456" }), checking: true },
	play: async ({ canvas, args, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Checking token…" });
		await expect(button).toHaveAttribute("aria-disabled", "true");
		await userEvent.click(button);
		await expect(args.onCheck).not.toHaveBeenCalled();
	},
});

export const TokenRefused = meta.story({
	args: { checkError: { status: 401, title: "Unauthorized", detail: "GitLab refused the token." } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("GitLab refused the token.")).toBeVisible();
	},
});

const accepted = state({
	accessToken: "glpat-abc123def456",
	tokenValidationResult: { userId: 1, username: "ada" },
});

export const LoadingGroups = meta.story({
	args: { state: accepted, loadingGroups: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /Loading groups…/u })).toBeVisible();
	},
});

/** The step stays, with the token, and the button asks GitLab again. */

export const GroupsFailed = meta.story({
	args: {
		state: accepted,
		groups: list<GitLabGroup>({
			status: "error",
			error: { status: 503, detail: "GitLab is not available." },
			pending: false,
			onRetry: fn(),
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t load your groups")).toBeVisible();
	},
});

export const Group = meta.story({
	args: { state: state({ step: 2 }), groups: list(page([group])) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Next" })).toBeDisabled();
		await expect(canvas.getByRole("radio", { name: /Hephaestus/u })).toBeVisible();
	},
});

/** A token that reads no group can't go on. */
export const NoGroups = meta.story({
	args: { state: state({ step: 2 }), groups: list(page<GitLabGroup>([])) },
});

export const Projects = meta.story({
	args: { state: state({ step: 3, selectedGroup: group }) },
	play: async ({ canvas, args, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Connect" }));
		await expect(args.onConnect).toHaveBeenCalledOnce();
		await userEvent.click(canvas.getByRole("button", { name: "Previous step" }));
		await expect(args.onBack).toHaveBeenCalledOnce();
	},
});

export const Connecting = meta.story({
	args: { state: state({ step: 3, selectedGroup: group }), connecting: true },
});
