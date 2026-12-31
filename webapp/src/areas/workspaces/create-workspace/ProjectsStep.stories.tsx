import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { GitLabGroup } from "@/api/types.gen";
import { expectNoPageOverflow } from "@/stories/reflow";

import { makeGroup, withWizardState } from "@/stories/workspace-wizard";
import { ProjectScopeField } from "./ProjectScopeField";
import { ProjectsStep } from "./ProjectsStep";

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
 * The last step of connecting a group: the choice of its projects and a summary of the connection.
 */
const meta = preview.meta({
	component: ProjectsStep,
	args: { projects: allProjects },
	parameters: {
		layout: "padded",
		docs: {
			description: {
				component:
					"Choose the projects to monitor and review the server, the group and the token owner.",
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
 * The step as it opens: every project, and the summary says so.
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
 * A server of the team's own: the summary shows its address.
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
