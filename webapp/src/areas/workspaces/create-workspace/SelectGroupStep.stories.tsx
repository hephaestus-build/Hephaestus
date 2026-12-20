import { expect, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { AlertRegion } from "@/components/ui/alert";

import { NoGroupsFound, SelectGroupStep } from "./SelectGroupStep";
import { makeGroup, withWizardState } from "./stories-utils";

const hephaestusGroup = makeGroup(1, "Hephaestus", "ls1intum/hephaestus", {
	visibility: "public",
});

const sampleGroups = [
	hephaestusGroup,
	makeGroup(2, "Artemis", "ls1intum/artemis", { visibility: "internal" }),
	makeGroup(3, "Athena", "ls1intum/athena"),
	makeGroup(4, "IRIS", "ls1intum/iris", { visibility: "public" }),
	makeGroup(5, "Design System", "ls1intum/design-system"),
];

/**
 * Group picker step in the GitLab workspace creation wizard.
 * Displays a searchable list of GitLab groups with radio selection,
 * avatars, and visibility badges.
 */
const meta = preview.meta({
	component: SelectGroupStep,
	parameters: {
		layout: "centered",
		docs: {
			description: {
				component:
					"Searchable radio-group list of GitLab groups. Uses WizardContext for state and dispatch.",
			},
		},
	},
	decorators: [
		withWizardState({ step: 2, groups: sampleGroups }),
		(Story) => (
			<div className="w-96">
				<Story />
			</div>
		),
	],
	tags: ["autodocs"],
});

/**
 * Default state with multiple groups, none selected.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		// The empty live region in the list leaves the last group without a dividing line.
		const groups = canvas.getAllByRole("radio");
		const lastRow = groups.at(-1)?.closest("label");
		if (lastRow === null || lastRow === undefined) {
			throw new Error("The last group must render in a row.");
		}
		await expect(getComputedStyle(lastRow).borderBottomWidth).toBe("0px");
	},
});

/**
 * A group is pre-selected (highlighted row).
 */
export const WithSelection = meta.story({
	decorators: [withWizardState({ step: 2, groups: sampleGroups, selectedGroup: hephaestusGroup })],
});

/**
 * No groups: the step renders no list, and the wizard shows its message in a live region that was
 * mounted before the step (the route test checks that order).
 */
export const EmptyGroups = meta.story({
	decorators: [withWizardState({ step: 2, groups: [] })],
	render: () => (
		<>
			<AlertRegion>
				<NoGroupsFound />
			</AlertRegion>
			<SelectGroupStep />
		</>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(/No groups found/u);
		await expect(canvas.queryByRole("radiogroup")).not.toBeInTheDocument();
	},
});

/**
 * A search that matches nothing. The live region is in the list, empty, before the search, so the
 * message that the search brings is announced (ARIA22).
 */
export const SearchMatchesNothing = meta.story({
	play: async ({ canvas }) => {
		const region = canvas.getByRole("status");
		await expect(region).toBeEmptyDOMElement();
		await userEvent.type(canvas.getByRole("textbox", { name: "Search groups" }), "zzz");
		await waitFor(async () => expect(region).toHaveTextContent("No groups match “zzz”"));
	},
});

/**
 * Single group available.
 */
export const SingleGroup = meta.story({
	decorators: [withWizardState({ step: 2, groups: [hephaestusGroup] })],
});

const VISIBILITIES = ["public", "internal", "private"];

/**
 * Many groups to demonstrate scroll behavior.
 */
export const ManyGroups = meta.story({
	decorators: [
		withWizardState({
			step: 2,
			groups: Array.from({ length: 20 }, (_, i) =>
				makeGroup(i + 100, `Group ${i + 1}`, `org/group-${i + 1}`, {
					visibility: VISIBILITIES[i % 3],
				}),
			),
		}),
	],
});

/**
 * Groups without avatar URLs — shows fallback initials.
 */
export const NoAvatars = meta.story({
	decorators: [
		withWizardState({
			step: 2,
			groups: sampleGroups.map((g) => ({ ...g, avatarUrl: undefined })),
		}),
	],
});
