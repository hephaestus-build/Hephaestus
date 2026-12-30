import { type ComponentProps, useState } from "react";
import { expect, fireEvent, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { CatalogGroup, CatalogPractice } from "@/api/types.gen";
import { mockPracticeDefinitionOptions, mockIssueReviewFields } from "@/mocks/fixtures/practice";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import type { CatalogSearch } from "./catalog-search";
import { CatalogPage } from "./CatalogPage";
import { catalogGroup, catalogPractice, catalogPracticeDefinition } from "./fixtures";

const reviewReadyGroup = catalogGroup();

const excludedGroup = catalogGroup({
	slug: "not-offered",
	position: 2,
	name: "Legacy conventions",
	description: null,
	icon: null,
	color: null,
	excluded: true,
	offered: false,
});

const smallFocusedPrs = catalogPractice({
	slug: "small-focused-prs",
	groupSlug: "review-ready-work",
	definition: catalogPracticeDefinition({ name: "Keep a change to one concern" }),
});

const explainsTheChange = catalogPractice({
	slug: "explains-the-change",
	position: 1,
	groupSlug: "review-ready-work",
	definition: catalogPracticeDefinition({ name: "Say what changed and why" }),
	state: "UPDATE_WAITING",
	changeKind: "REVIEW",
});

const groups: CatalogGroup[] = [
	reviewReadyGroup,
	catalogGroup({
		slug: "house-rules",
		position: 1,
		name: "Team conventions",
		description: null,
		icon: "Scale",
		color: "amber",
		state: "YOURS",
	}),
	excludedGroup,
];

const practices: CatalogPractice[] = [
	smallFocusedPrs,
	explainsTheChange,
	catalogPractice({
		slug: "reworded-upstream",
		position: 2,
		groupSlug: "review-ready-work",
		definition: catalogPracticeDefinition({ name: "Respond to each review comment" }),
		state: "UPDATE_WAITING",
		changeKind: "WORDING",
	}),
	catalogPractice({
		slug: "our-release-notes",
		groupSlug: "house-rules",
		definition: catalogPracticeDefinition({
			name: "Write the release note with the change",
			reviewedBy: { by: "NOBODY", humanReason: null, limits: [] },
		}),
		state: "YOURS",
	}),
	catalogPractice({
		slug: "link-the-issue",
		kind: "scm.issue",
		definition: catalogPracticeDefinition({
			name: "Link the issue the change closes",
			...mockIssueReviewFields,
			reviewedBy: {
				by: "PEOPLE",
				humanReason: {
					code: "NEEDS_PRODUCT_CONTEXT",
					description: "Only the team knows which issue a change closes.",
				},
				limits: [],
			},
		}),
		state: "NO_LONGER_SHIPPED",
	}),
	catalogPractice({
		slug: "orphaned-practice",
		groupSlug: "a-group-hephaestus-stopped-shipping",
		definition: catalogPracticeDefinition({ name: "Outlived the group it was filed under" }),
		state: "NO_LONGER_SHIPPED",
		excluded: true,
		offered: false,
	}),
];

const meta = preview.meta({
	component: CatalogPage,
	parameters: { layout: "fullscreen", chromatic: { viewports: [1440] } },
	decorators: [withStandardPage],
	args: {
		groups,
		practices,
		search: {},
		onSearchChange: fn(),
		onPracticeStatusChange: fn(),
		onGroupStatusChange: fn(),
		onReorderGroups: fn(),
		onPlacePractice: fn(),
		onResetOrder: fn(),
	},
	tags: ["page"],
});

export const Everything = meta.story({
	args: { itemTypes: mockPracticeDefinitionOptions.itemTypes },
});

/** A screen reader hears the save: the row's live region is there before it and then names the group. */
export const SavingIsAnnounced = meta.story({
	render: (args) => <GroupSave {...args} />,
	play: async ({ canvas }) => {
		const regions = canvas.getAllByRole("status");
		await expect(regions.map((region) => region.textContent)).not.toContain(
			"Saving Legacy conventions…",
		);

		await userEvent.click(
			canvas.getByRole("switch", { name: "Include Legacy conventions for workspaces" }),
		);

		const announced = await waitFor(
			() => {
				const region = canvas
					.getAllByRole("status")
					.find((candidate) => candidate.textContent === "Saving Legacy conventions…");
				if (region === undefined) {
					throw new Error("No row announces the save yet");
				}
				return region;
				// The text waits a second, so a quick save says nothing.
			},
			{ timeout: 5000 },
		);
		await expect(regions).toContain(announced);
	},
});

export const ReviewsByPeopleAndNobodyAreVisible = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Guidance only")).toBeVisible();
		await expect(canvas.getByText("Reviewed by people")).toBeVisible();
	},
});

export const PendingChangesAreSummarized = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("3 Hephaestus changes need review")).toBeVisible();
		await expect(canvas.getByText("1 update would change review rules")).toBeVisible();
		await expect(canvas.getByText("1 update would change wording or guidance")).toBeVisible();
		await expect(canvas.getByText("1 entry is no longer in Hephaestus defaults")).toBeVisible();
	},
});

export const RestoringTheHephaestusOrder = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Use Hephaestus order" }));
		const dialog = await screen.findByRole("alertdialog");
		await expect(dialog).toHaveAccessibleDescription(/Definitions and inclusion will not change/u);
		await userEvent.click(within(dialog).getByRole("button", { name: "Use Hephaestus order" }));
		await expect(args.onResetOrder).toHaveBeenCalledOnce();
	},
});

export const OnlyIncluded = meta.story({ args: { search: { status: "OFFERED" } } });

export const APracticeWhoseGroupIsGone = meta.story({
	play: async ({ args, canvas }) => {
		await canvas.findByText("Outlived the group it was filed under");
		await canvas.findByText("Group no longer exists");
		const grip = canvas.getByRole("button", {
			name: "Reorder Outlived the group it was filed under",
		});
		// The reason is only worth writing if a keyboard reader can reach the grip that holds it.
		grip.focus();
		await expect(grip).toHaveFocus();
		await expect(grip).toHaveAttribute("aria-disabled", "true");
		await expect(grip).toHaveAccessibleDescription(
			"The group no longer exists. Use the actions menu to move this practice.",
		);
		await fireEvent.keyDown(grip, { key: " " });
		await fireEvent.keyDown(grip, { key: "ArrowDown" });
		await expect(grip.closest("[data-moving]")).toBeNull();
		await expect(args.onPlacePractice).not.toHaveBeenCalled();
		await expect(
			canvas.getByRole("switch", {
				name: "Outlived the group it was filed under cannot be included until it is moved out of the missing group",
			}),
		).toHaveAttribute("aria-disabled", "true");
		await userEvent.click(
			canvas.getByRole("button", {
				name: "More actions for Outlived the group it was filed under",
			}),
		);
		const disabledMove = await screen.findByRole("menuitem", {
			name: "Move to Unassigned or an included group first",
		});
		await expect(disabledMove).toHaveAttribute("aria-disabled", "true");
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(disabledMove).not.toBeInTheDocument());
		await userEvent.click(
			canvas.getByRole("button", {
				name: "More actions for Outlived the group it was filed under",
			}),
		);
		await userEvent.click(await screen.findByRole("menuitemradio", { name: "Unassigned" }));
		await expect(args.onPlacePractice).toHaveBeenCalledWith("orphaned-practice", null, 1);
	},
});

export const UnavailableMoveDestinationIsNamed = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "More actions for Link the issue the change closes" }),
		);
		await screen.findByRole("menuitemradio", {
			name: "Legacy conventions (excluded)",
		});
	},
});

/** Marks the group a switch saves as pending, as the route does while the write runs. */
function GroupSave(props: ComponentProps<typeof CatalogPage>) {
	const [pendingGroupSlugs, setPendingGroupSlugs] = useState<ReadonlySet<string>>(new Set());
	return (
		<CatalogPage
			{...props}
			pendingGroupSlugs={pendingGroupSlugs}
			onGroupStatusChange={(group, offered) => {
				props.onGroupStatusChange(group, offered);
				setPendingGroupSlugs(new Set([group.slug]));
			}}
		/>
	);
}

function FilterTransition(props: ComponentProps<typeof CatalogPage>) {
	const [search, setSearch] = useState<CatalogSearch>(props.search);
	return <CatalogPage {...props} search={search} onSearchChange={setSearch} />;
}

export const FilteringOpensMatchingGroups = meta.story({
	args: { itemTypes: [{ kind: "docs.document" }] },
	render: (args) => <FilterTransition {...args} />,
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas }) => {
		const group = canvas.getByRole("button", { name: /^Packaging work for review 3$/u });
		await userEvent.click(group);
		await userEvent.click(canvas.getByRole("combobox", { name: "Filter by kind of work" }));
		await expect(await screen.findByRole("option", { name: "Documents" })).toBeVisible();
		await userEvent.click(await screen.findByRole("option", { name: "Code changes" }));
		await canvas.findByText("Keep a change to one concern");
		await expect(group).toHaveAttribute("aria-expanded", "true");
		await expect(group).toHaveAttribute("aria-disabled", "true");
	},
});

export const SearchOpensTheGroupHoldingTheMatch = meta.story({
	args: { search: { q: "release note" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Write the release note with the change");
	},
});

export const NothingHasBeenChanged = meta.story({
	args: {
		practices: practices.map((practice) => ({
			...practice,
			state: "FROM_HEPHAESTUS",
			changeKind: "NONE",
			excluded: false,
		})),
		groups: groups.map((group) => ({
			...group,
			state: "FROM_HEPHAESTUS",
			changeKind: "NONE",
			excluded: false,
		})),
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/Hephaestus changes? needs? review/u)).not.toBeInTheDocument();
	},
});

/** Excluding one practice runs at once: the route offers Undo, so no dialog asks first. */
export const ExcludingAPracticeRunsAtOnce = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas }) => {
		await userEvent.click(
			await canvas.findByRole("switch", {
				name: "Include Keep a change to one concern for workspaces",
			}),
		);
		await expect(args.onPracticeStatusChange).toHaveBeenCalledWith(smallFocusedPrs, false);
		await expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument();
	},
});

export const ExcludingAGroupListsItsPractices = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas }) => {
		await userEvent.click(
			await canvas.findByRole("switch", {
				name: "Include Packaging work for review for workspaces",
			}),
		);
		const dialog = await screen.findByRole("alertdialog");
		await within(dialog).findByText(/also excludes 3 included practices/u);
		await within(dialog).findByText("Say what changed and why");
	},
});

const blockedReason =
	"Workspaces cannot adopt this practice, because it still has a script. Practice scripts are now workflows. Save the practice without the script, or restore the Hephaestus default.";

export const ScriptNeedsReplacement = meta.story({
	args: {
		groups: [reviewReadyGroup],
		practices: [
			{
				...explainsTheChange,
				definition: { ...explainsTheChange.definition, script: "export default 1;" },
				offered: false,
				blockedReason,
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(blockedReason)).toBeVisible();
		await expect(canvas.queryByText("Excluded because its group is excluded")).toBeNull();
		await expect(canvas.queryByRole("switch", { name: /Say what changed and why/u })).toBeNull();
		await expect(canvas.getByRole("link", { name: "Say what changed and why" })).toBeVisible();
		await userEvent.click(
			canvas.getByRole("button", { name: "More actions for Say what changed and why" }),
		);
		await expect(await screen.findByRole("menuitem", { name: "Edit practice" })).toBeEnabled();
		await expect(screen.queryByRole("menuitem", { name: "Include for workspaces" })).toBeNull();
		await expect(screen.getByRole("menuitem", { name: "Exclude from workspaces" })).toBeEnabled();
	},
});

export const PracticeInsideExcludedGroup = meta.story({
	args: {
		groups: [excludedGroup],
		practices: [
			{ ...smallFocusedPrs, groupSlug: excludedGroup.slug, offered: false },
			{
				...explainsTheChange,
				groupSlug: excludedGroup.slug,
				excluded: true,
				offered: false,
			},
		],
	},
	play: async ({ canvas }) => {
		const inheritedSwitch = await canvas.findByRole("switch", {
			name: "Keep a change to one concern is excluded because its group is excluded",
		});
		await expect(inheritedSwitch).not.toBeChecked();
		await expect(inheritedSwitch).toHaveAttribute("aria-disabled", "true");
		const directlyExcludedSwitch = await canvas.findByRole("switch", {
			name: "Say what changed and why is excluded from workspaces",
		});
		await expect(directlyExcludedSwitch).not.toBeChecked();
		await expect(directlyExcludedSwitch).toHaveAttribute("aria-disabled", "true");
	},
});

export const ExcludingAGroupCountsOnlyIncludedPractices = meta.story({
	args: {
		groups: [reviewReadyGroup],
		practices: [smallFocusedPrs, { ...explainsTheChange, excluded: true, offered: false }],
	},
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas }) => {
		await userEvent.click(
			await canvas.findByRole("switch", {
				name: "Include Packaging work for review for workspaces",
			}),
		);
		const dialog = await screen.findByRole("alertdialog");
		await within(dialog).findByText(/also excludes 1 included practice/u);
		await within(dialog).findByText("Keep a change to one concern");
		await expect(within(dialog).queryByText("Say what changed and why")).not.toBeInTheDocument();
	},
});

export const ExcludingAGroupDoesNotRecountExcludedPractices = meta.story({
	args: {
		groups: [reviewReadyGroup],
		practices: [{ ...smallFocusedPrs, excluded: true, offered: false }],
	},
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas }) => {
		await userEvent.click(
			await canvas.findByRole("switch", {
				name: "Include Packaging work for review for workspaces",
			}),
		);
		await screen.findByText(/No additional practices are affected/u);
	},
});

export const MobileReflow = meta.story({
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});

export const Empty = meta.story({
	args: {
		groups: [],
		practices: [],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The catalog is empty")).toBeVisible();
	},
});

export const RetiredKind = meta.story({
	args: { search: { kind: "old.chapter" } },
	render: (args) => <FilterTransition {...args} />,
	play: async ({ canvas, userEvent: interaction }) => {
		const filter = canvas.getByRole("combobox", { name: "Filter by kind of work" });
		await expect(filter).toHaveTextContent("Other work");
		await interaction.click(filter);
		await interaction.click(await screen.findByRole("option", { name: "All work" }));
		await expect(filter).toHaveTextContent("All work");
		await canvas.findByText("Keep a change to one concern");
	},
});

export const ClearFilters = meta.story({
	args: { search: { q: "no matching practice", review: true } },
	render: (args) => <FilterTransition {...args} />,
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Clear search and filters" }));
		await expect(canvas.getByRole("searchbox")).toHaveValue("");
		await canvas.findByText("Keep a change to one concern");
	},
});
