import { type ComponentProps, useReducer } from "react";
import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import type { GitLabGroup, GitLabProject } from "@/api/types.gen";
import { setupForName } from "@/domain/integrations/setup";
import { settledDrawerPanel } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

import { levelPath, levelTool, OverIntegrations } from "./connection-level-fixtures";
import { GitLabConnectSteps } from "./gitlab-setup/GitLabConnectSteps";
import type { PagedChoices } from "./gitlab-setup/PagedChoiceList";
import {
	createInitialWizardState,
	type WizardState,
	wizardReducer,
} from "./gitlab-setup/wizard-context";
import { makeGroup } from "./gitlab-setup/wizard-fixtures";
import { WorkspaceGitLabSetup } from "./WorkspaceGitLabSetup";

type Steps = ComponentProps<typeof GitLabConnectSteps>;

const setup = setupForName("GitLab");
if (!setup.add) {
	throw new Error("Missing group setup action");
}
const gitlab = levelTool("GITLAB", "acme/platform", setup.scope);
const HEADING_ID = "gitlab-setup-step";
const SERVER = "https://gitlab.com";
const TOKEN = "glpat-abc123def456";
const group = makeGroup(1, "Hephaestus", "ls1intum/hephaestus");

function list<Item>(choices: PagedChoices<Item>) {
	return { choices, onSearch: fn(), onPreviousPage: fn(), onNextPage: fn() };
}

function page<Item>(items: Item[]): PagedChoices<Item> {
	return { status: "ready", items, page: 1, hasNextPage: false, search: "" };
}

const onCheck = fn();
const onConnect = fn();
const onRetry = fn();

function stepProps(state: Partial<WizardState> = {}, changes: Partial<Steps> = {}): Steps {
	return {
		headingId: HEADING_ID,
		state: { ...createInitialWizardState(SERVER), ...state },
		dispatch: fn(),
		checking: false,
		checkError: undefined,
		onCheck,
		groups: list(page([group])),
		loadingGroups: false,
		projects: list<GitLabProject>({ status: "loading" }),
		onScopeChange: fn(),
		connecting: false,
		onNext: fn(),
		onBack: fn(),
		onConnect,
		...changes,
	};
}

/** The steps, as the route gives them to the level. */
function steps(state?: Partial<WizardState>, changes?: Partial<Steps>) {
	return <GitLabConnectSteps {...stepProps(state, changes)} />;
}

/** The steps behind the wizard's own reducer, as the route moves them: a check that GitLab accepts opens the groups. */
function Walk() {
	const [state, dispatch] = useReducer(wizardReducer, SERVER, createInitialWizardState);
	return (
		<GitLabConnectSteps
			{...stepProps()}
			state={state}
			dispatch={dispatch}
			onCheck={(request) => {
				dispatch({
					type: "SET_TOKEN_VALIDATION_RESULT",
					result: { userId: 1, username: "ada" },
					request,
				});
				dispatch({ type: "ADVANCE_TO_GROUPS", request });
			}}
			onNext={() => dispatch({ type: "ADVANCE_TO_CONFIGURE" })}
			onBack={() => dispatch({ type: "GO_BACK" })}
		/>
	);
}

/**
 * What an admin sees before a GitLab group is connected: the level that "Add group" opens, with the
 * server of the instance in its header, and three steps. Each step has one button that goes on.
 */
const meta = preview.meta({
	component: WorkspaceGitLabSetup,
	tags: ["drawer-level"],
	parameters: {
		docs: isolatedDocs,
		layout: "fullscreen",
		router: { initialUrl: "/w/acme/admin/integrations" },
	},
	args: {
		level: { path: levelPath() },
		title: setup.add.label,
		tool: gitlab.name,
		headingId: HEADING_ID,
		setup: { status: "ready" },
		serverUrl: SERVER,
		children: steps(),
	},
	argTypes: { children: { control: false } },
	render: (args) => (
		<OverIntegrations tool={gitlab} level={args.level} connected={false}>
			{(level) => <WorkspaceGitLabSetup {...args} level={level} />}
		</OverIntegrations>
	),
});

/** The first step asks for one thing, the token, and has one button. */
export const Token = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText(`GitLab · ${SERVER}`)).toBeVisible();
		await expect(panel.getAllByRole("button", { name: /next|check|validate/iu })).toHaveLength(1);
	},
});

/** GitLab refuses the token. The token stays in the field, and the step does not go on. */
export const TokenRefused = meta.story({
	args: {
		children: steps(
			{ accessToken: TOKEN },
			{
				checkError: {
					status: 422,
					detail:
						"GitLab does not accept this token. Check that you copied all of it and that it has not expired, then try again.",
				},
			},
		),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("alert")).toHaveTextContent(/Token not accepted/u);
		await expect(panel.getByLabelText("Access token")).toHaveValue(TOKEN);
	},
});

export const ChooseGroup = meta.story({
	args: { children: steps({ step: 2, accessToken: TOKEN }) },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("radio", { name: /Hephaestus/u })).toBeVisible();
		await expect(panel.getByRole("button", { name: "Next" })).toBeDisabled();
	},
});

/** The token reads no group, so nothing can be connected with it. */
export const NoGroups = meta.story({
	args: {
		children: steps({ step: 2, accessToken: TOKEN }, { groups: list(page<GitLabGroup>([])) }),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText(/No groups found/u)).toBeVisible();
		await expect(panel.queryByRole("radio")).toBeNull();
		await expect(panel.getByRole("button", { name: "Previous step" })).toBeEnabled();
	},
});

export const ChooseProjects = meta.story({
	args: {
		children: steps({
			step: 3,
			accessToken: TOKEN,
			selectedGroup: group,
			tokenValidationResult: { userId: 1, username: "ada" },
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("radio", { name: /All projects/u })).toBeChecked();
		await expect(panel.getByRole("button", { name: "Connect" })).toBeEnabled();
	},
});

/** The whole way by keyboard: a token, Enter, a group, its projects, Connect. Focus follows each step. */
export const FromTokenToConnect = meta.story({
	args: { children: <Walk /> },
	play: async ({ userEvent }) => {
		onConnect.mockClear();
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByLabelText("Access token"));
		await userEvent.paste(TOKEN);
		await userEvent.keyboard("{Enter}");
		await expect(await panel.findByRole("heading", { name: "Group" })).toHaveFocus();

		await userEvent.click(panel.getByRole("radio", { name: /Hephaestus/u }));
		await userEvent.click(panel.getByRole("button", { name: "Next" }));
		await expect(await panel.findByRole("heading", { name: "Projects" })).toHaveFocus();
		await expect(panel.getByText("ada")).toBeVisible();

		await userEvent.click(panel.getByRole("button", { name: "Connect" }));
		await expect(onConnect).toHaveBeenCalledOnce();
	},
});

/** Past the second that the outline waits, so a quick read flashes nothing. */
export const Loading = meta.story({
	args: { setup: { status: "loading" }, serverUrl: undefined, children: undefined },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(
			await panel.findByText("Loading the GitLab setup…", undefined, { timeout: 3000 }),
		).toHaveRole("status");
	},
});

export const LoadFailed = meta.story({
	args: {
		setup: {
			status: "error",
			error: { status: 503, detail: "The server is not available." },
			onRetry,
			pending: false,
		},
		serverUrl: undefined,
		children: undefined,
	},
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Couldn’t load GitLab setup")).toBeVisible();
		await userEvent.click(panel.getByRole("button", { name: "Retry" }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

export const OnAPhone = meta.story({
	args: { children: steps({ step: 3, accessToken: TOKEN, selectedGroup: group }) },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("button", { name: "Connect" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByLabelText("Access token")).toBeVisible();
	},
});
