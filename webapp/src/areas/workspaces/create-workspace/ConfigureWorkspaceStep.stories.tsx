import { useId } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { GitLabGroup } from "@/api/types.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { Button } from "@/components/ui/button";
import { CredentialChallenge, expectCredentialChallenge } from "@/stories/credential-confirmation";
import { expectNoPageOverflow } from "@/stories/reflow";

import { ConfigureWorkspaceStep } from "./ConfigureWorkspaceStep";
import { ProjectScopeField } from "./ProjectScopeField";
import { makeGroup, withWizardReducer, withWizardState } from "./stories-utils";

const defaultGroup: GitLabGroup = makeGroup(1, "Hephaestus", "ls1intum/hephaestus", {
	visibility: "public",
});

/** The project choice as the step opens: every project, no list read. */
const allProjects = (
	<ProjectScopeField
		scope="ALL"
		onScopeChange={fn()}
		selectedIds={[]}
		onSelectedChange={fn()}
		choices={{ status: "loading" }}
		onSearch={fn()}
		onPreviousPage={fn()}
		onNextPage={fn()}
	/>
);

/**
 * The GitLab project choice and summary. A new workspace also needs a name and a short name.
 */
const meta = preview.meta({
	component: ConfigureWorkspaceStep,
	args: { projects: allProjects },
	parameters: {
		layout: "padded",
		docs: {
			description: {
				component:
					"Choose the projects to monitor and review the group and token owner. An existing workspace keeps its name and address.",
			},
		},
	},
	decorators: [
		withWizardState({
			step: 3,
			selectedGroup: defaultGroup,
			tokenValidationResult: { username: "admin-user", userId: 42 },
		}),
		(Story) => (
			<div className="mx-auto w-full max-w-96">
				<Story />
			</div>
		),
	],
});

/**
 * Default state — auto-populates name from group, generates slug, and monitors all projects.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: /^All projects/u })).toBeChecked();
		await expect(canvas.getByText("All projects", { selector: "dd" })).toBeVisible();
	},
});

/**
 * Two projects chosen: the summary counts them, whichever page they were chosen on.
 */
export const SelectedProjects = meta.story({
	globals: { viewport: { value: "phone390" } },
	args: {
		projects: (
			<ProjectScopeField
				scope="SELECTED"
				onScopeChange={fn()}
				selectedIds={[11, 13]}
				onSelectedChange={fn()}
				choices={{
					status: "ready",
					items: [
						{ id: 11, name: "API", fullPath: "ls1intum/hephaestus/api" },
						{ id: 12, name: "Docs", fullPath: "ls1intum/hephaestus/docs" },
					],
					page: 1,
					hasNextPage: true,
					search: "",
				}}
				onSearch={fn()}
				onPreviousPage={fn()}
				onNextPage={fn()}
			/>
		),
	},
	decorators: [
		withWizardState({
			step: 3,
			selectedGroup: defaultGroup,
			tokenValidationResult: { username: "admin-user", userId: 42 },
			projectScope: "SELECTED",
			selectedProjectIds: [11, 13],
		}),
	],
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expect(canvas.getByText("2 selected projects", { selector: "dd" })).toBeVisible();
		await expect(canvas.getByRole("checkbox", { name: "API" })).toBeChecked();
	},
});

/**
 * Pre-filled with a custom display name and slug already set.
 */
export const PreFilled = meta.story({
	decorators: [
		withWizardState({
			step: 3,
			selectedGroup: defaultGroup,
			displayName: "My Custom Workspace",
			workspaceSlug: "my-custom-workspace",
			slugManuallyEdited: true,
			tokenValidationResult: { username: "admin-user", userId: 42 },
		}),
	],
});

/**
 * Typing inside the slug keeps the caret where the typing is. The field keeps what was typed, and
 * leaving it shows the slug the workspace gets: lowercase, with hyphens for spaces.
 */
export const TypingInsideTheSlug = meta.story({
	decorators: [
		withWizardReducer({
			step: 3,
			selectedGroup: defaultGroup,
			displayName: "My Custom Workspace",
			workspaceSlug: "my-custom-workspace",
			slugManuallyEdited: true,
			tokenValidationResult: { username: "admin-user", userId: 42 },
		}),
	],
	play: async ({ canvas, userEvent }) => {
		const slug = canvas.getByRole<HTMLInputElement>("textbox", { name: "Short name" });
		await userEvent.type(slug, "New ", { initialSelectionStart: 3, initialSelectionEnd: 3 });
		await expect(slug).toHaveValue("my-New custom-workspace");
		await expect(slug.selectionStart).toBe(7);
		await expect(canvas.getByText("my-new-custom-workspace")).toBeVisible();
		await userEvent.tab();
		await expect(slug).toHaveValue("my-new-custom-workspace");
		await expect(slug).toBeValid();
		// Replacing a letter with its capital normalizes to the same slug; the caret still stays.
		await userEvent.type(slug, "N", { initialSelectionStart: 3, initialSelectionEnd: 4 });
		await expect(slug).toHaveValue("my-New-custom-workspace");
		await expect(slug.selectionStart).toBe(4);
	},
});

/**
 * Self-hosted GitLab instance — summary shows custom server URL.
 */
export const SelfHosted = meta.story({
	decorators: [
		withWizardState({
			step: 3,
			selectedGroup: defaultGroup,
			serverUrl: "https://gitlab.example.com",
			tokenValidationResult: { username: "devops-lead", userId: 42 },
		}),
	],
});

/**
 * Group with a long name to test truncation in the summary panel.
 */
export const LongGroupName = meta.story({
	decorators: [
		withWizardState({
			step: 3,
			selectedGroup: {
				...defaultGroup,
				name: "Very Long Department Name That Should Truncate",
				fullPath: "org/department/sub-team/very-long-group-path-name",
			},
			tokenValidationResult: { username: "admin-user", userId: 42 },
		}),
	],
});

/** The short-slug problem, as a reader sees it under the field. */
const shortSlug = "Enter a short name of 3 to 51 characters: a to z, 0 to 9, or hyphens";

/** A group with a short name, as the step opens for it: the slug made from the name is too short. */
const shortName = withWizardState({
	step: 3,
	selectedGroup: makeGroup(2, "QA", "ls1intum/qa"),
	displayName: "QA",
	workspaceSlug: "qa",
	tokenValidationResult: { username: "admin-user", userId: 42 },
});

/**
 * A short name makes a slug that is too short. The step opens quietly, and the slug says what to fix
 * once the reader leaves it.
 */
export const SlugTooShortFromName = meta.story({
	decorators: [shortName],
	play: async ({ canvas, userEvent }) => {
		const slug = canvas.getByRole("textbox", { name: "Short name" });
		await expect(slug).toHaveValue("qa");
		await expect(slug).not.toHaveAttribute("aria-invalid");
		await expect(canvas.queryByRole("alert")).not.toBeInTheDocument();

		await userEvent.click(slug);
		await userEvent.tab();
		await expect(slug).toBeInvalid();
		await expect(slug).toHaveAccessibleDescription(`Used in URLs: /w/qa ${shortSlug}`);
	},
});

function CreateForm(args: React.ComponentProps<typeof ConfigureWorkspaceStep>) {
	const formId = useId();
	return (
		<>
			<ConfigureWorkspaceStep {...args} formId={formId} />
			<form id={formId} onSubmit={(event) => event.preventDefault()}>
				<Button type="submit">Create workspace</Button>
			</form>
		</>
	);
}

/** Submitting a generated short name brings the user to the field that needs a correction. */
export const SlugTooShortAfterCreate = meta.story({
	render: (args) => <CreateForm {...args} />,
	decorators: [shortName],
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Create workspace" }));
		const slug = canvas.getByRole("textbox", { name: "Short name" });
		await expect(slug).toHaveFocus();
		await expect(slug).toHaveAttribute("aria-invalid", "true");
		await expect(slug).toHaveAccessibleDescription(`Used in URLs: /w/qa ${shortSlug}`);
		await expect(canvas.getByRole("textbox", { name: "Display name" })).toBeValid();
	},
});

/**
 * A name with no letters from a to z makes no slug at all. After "Create workspace", the field says
 * what to enter, and the address under it is only an example.
 */
export const SlugEmptyFromNonLatinNameAfterCreate = meta.story({
	render: (args) => <CreateForm {...args} />,
	decorators: [
		withWizardState({
			step: 3,
			selectedGroup: makeGroup(3, "Команда", "ls1intum/komanda"),
			displayName: "Команда",
			workspaceSlug: "",
			tokenValidationResult: { username: "admin-user", userId: 42 },
		}),
	],
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Create workspace" }));
		const slug = canvas.getByRole("textbox", { name: "Short name" });
		await expect(slug).toHaveFocus();
		await expect(slug).toHaveValue("");
		await expect(slug).toBeInvalid();
		await expect(slug).toHaveAccessibleDescription(
			`Used in URLs, such as /w/my-workspace. ${shortSlug}`,
		);
	},
});

/** A slug the reader enters stays quiet until they leave the field, then says what to fix. */
export const SlugEnteredNotYetLeft = meta.story({
	decorators: [
		withWizardState({
			step: 3,
			selectedGroup: defaultGroup,
			displayName: "Hephaestus",
			workspaceSlug: "he",
			slugManuallyEdited: true,
			tokenValidationResult: { username: "admin-user", userId: 42 },
		}),
	],
	play: async ({ canvas, userEvent }) => {
		const slug = canvas.getByRole("textbox", { name: "Short name" });
		await expect(slug).not.toHaveAttribute("aria-invalid");
		await expect(canvas.queryByRole("alert")).not.toBeInTheDocument();
		await expect(slug).toHaveAccessibleDescription("Used in URLs: /w/he");

		await userEvent.click(slug);
		await userEvent.tab();
		await expect(slug).toBeInvalid();
		await expect(slug).toHaveAccessibleDescription(`Used in URLs: /w/he ${shortSlug}`);
	},
});

export const ConfirmAccess = meta.story({
	decorators: [
		withWizardReducer({
			step: 3,
			selectedGroup: defaultGroup,
			displayName: "Hephaestus",
			workspaceSlug: "hephaestus",
			tokenValidationResult: { username: "admin-user", userId: 42 },
		}),
	],
	render: (args) => (
		<CredentialChallenge returnFocusId="wizard-heading">
			{(ask) => (
				<>
					<PageHeader headingId="wizard-heading" title="Configure workspace" />
					<ConfigureWorkspaceStep {...args} formId="workspace-details" />
					<form
						id="workspace-details"
						onSubmit={(event) => {
							event.preventDefault();
							ask();
						}}
					>
						<Button type="submit">Create workspace</Button>
					</form>
				</>
			)}
		</CredentialChallenge>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(canvas.getByRole("textbox", { name: "Display name" }), "{Enter}");
		await expectCredentialChallenge();
	},
});

export const ExistingWorkspace = meta.story({
	args: { workspaceSlug: "harbor" },
	globals: { viewport: { value: "reflow" } },
	decorators: [
		withWizardState({
			serverUrl: "https://gitlab.example.org",
			step: 3,
			selectedGroup: makeGroup(17, "Navigation", "harbor/navigation"),
			tokenValidationResult: { username: "harbor-bot", userId: 27 },
		}),
	],
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expect(canvas.getByText("harbor")).toBeVisible();
		await expect(canvas.getByText("harbor/navigation")).toBeVisible();
		await expect(canvas.queryByRole("textbox", { name: "Short name" })).not.toBeInTheDocument();
	},
});
