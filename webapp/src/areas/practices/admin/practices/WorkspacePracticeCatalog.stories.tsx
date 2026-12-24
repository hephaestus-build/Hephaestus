import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { currentDefinition } from "@/areas/practices/admin/practices/practice-definition-fields";

import type { Practice, PracticeDefinition } from "@/api/types.gen";
import { FEEDBACK_MODE_LABELS } from "@/lib/practice-feedback-mode";
import { expectNoPageOverflow } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";
import { nextFrame } from "@/test/async";

import {
	catalogOrigin,
	chosenFeedbackMode,
	inheritedFeedbackMode,
	mockGroups,
	mockPracticeLongText,
	mockPractices,
	mockUnassignedPractice,
} from "./fixtures";
import { WorkspacePracticeCatalog } from "./WorkspacePracticeCatalog";

const [reviewReadyGroup, issueAuthoringGroup] = mockGroups;
const [prDescriptionPractice, reviewThoroughnessPractice, testCoveragePractice] = mockPractices;
if (
	!reviewReadyGroup ||
	!issueAuthoringGroup ||
	!prDescriptionPractice ||
	!reviewThoroughnessPractice ||
	!testCoveragePractice
) {
	throw new Error("The shared practice fixtures no longer cover two groups and three practices");
}

function withDefinition(practice: Practice, definition: Partial<PracticeDefinition>): Practice {
	return {
		...practice,
		currentVersion: {
			...practice.currentVersion,
			definition: { ...currentDefinition(practice), ...definition },
		},
	};
}

const nameOf = (practice: Practice) => currentDefinition(practice).name;

/** How close to a viewport edge a held drag pointer starts the page scrolling (`@ui-sdk/core` auto-scroll). */
const AUTO_SCROLL_EDGE = 48;

/**
 * Scrolls the page so the middles of `elements` sit inside the viewport, away from its edges. While a
 * drag is held near an edge, the page scrolls and the dragged practice follows whatever group then
 * lies under the pointer, so a drop that a play holds there lands wherever the scroll has reached. A
 * layout in which the elements do not fit fails here instead of in the drop.
 */
async function keepDragAwayFromEdges(...elements: HTMLElement[]) {
	const middles = () =>
		elements.map((element) => {
			const rect = element.getBoundingClientRect();
			return rect.top + rect.height / 2;
		});
	const before = middles();
	window.scrollBy({
		top: (Math.min(...before) + Math.max(...before)) / 2 - window.innerHeight / 2,
		behavior: "instant",
	});
	await nextFrame();
	for (const middle of middles()) {
		await expect(middle).toBeGreaterThan(AUTO_SCROLL_EDGE);
		await expect(middle).toBeLessThan(window.innerHeight - AUTO_SCROLL_EDGE);
	}
}

const longNamedGroup = {
	...reviewReadyGroup,
	name: "Packaging work so reviewers can understand its purpose without reconstructing context",
	shownToPeople: false,
};

const groups = [longNamedGroup, issueAuthoringGroup];

const longTextPractice = {
	...withDefinition(mockPracticeLongText, { script: "export default {};" }),
	groupSlug: longNamedGroup.slug,
};

const issuePractice = { ...mockUnassignedPractice, kind: "scm.issue" };

const practices = [
	longTextPractice,
	{ ...testCoveragePractice, groupSlug: longNamedGroup.slug, position: 1 },
	issuePractice,
];

const scaleGroupNames = [
	"Submitting review-ready work with enough context for someone joining the project",
	"Writing issues a maintainer can act on",
	"Reviewing other people's work",
	"Testing what changed",
	"Documentation",
	"Keeping the build green",
	"Talking about work in the open",
	"Dependencies and supply chain",
	"Maintaining the release process",
	"Responding to feedback",
	"Making the project easier to run",
	"Planning the next change",
];

const scaleGroups = scaleGroupNames.map((name, index) => ({
	...reviewReadyGroup,
	id: String(100 + index),
	slug: `scale-group-${index}`,
	name,
	position: index,
}));

const densePracticeName = (index: number) =>
	`Change ${index + 1} explains its purpose and includes the steps a reviewer can run`;
const scalePractices = [
	...scaleGroups.slice(0, -1).flatMap((group, groupIndex) =>
		Array.from({ length: groupIndex === 0 ? 40 : 2 }, (_, position) => ({
			...withDefinition(prDescriptionPractice, {
				name:
					groupIndex === 0
						? densePracticeName(position)
						: `${group.name}: check ${position + 1} has steps a reviewer can run`,
			}),
			id: String(1000 + groupIndex * 100 + position),
			slug: `${group.slug}-${position}`,
			groupSlug: group.slug,
			position,
		})),
	),
	mockUnassignedPractice,
];

const idlePending = {
	groupSlugs: new Set<string>(),
	practiceSlugs: new Set<string>(),
	groupStructure: false,
	blockedMoveDestinationSlugs: new Set<string>(),
	blockedPracticeOrderBuckets: new Set<string>(),
	creatingGroup: false,
};

const meta = preview.meta({
	component: WorkspacePracticeCatalog,
	parameters: {
		layout: "padded",
		chromatic: { viewports: [320, 1440] },
	},
	globals: { viewport: { value: "reflow" } },
	args: {
		workspaceSlug: "demo",
		groups,
		practices,
		pending: idlePending,
		focusFilter: "ALL",
		onFocusFilterChange: fn(),
		onCreateGroup: fn(async () => true),
		onUpdateGroup: fn(async () => true),
		onSetGroupShownToDevelopers: fn(),
		onDeleteGroup: fn(),
		onResetGroup: fn(),
		onReorderGroups: fn(),
		onSetGroupVisual: fn(),
		onDeletePractice: fn(),
		onStopPractice: fn(),
		onResumePractice: fn(),
		onDownloadPractice: fn(),
		onMovePractice: fn(),
	},
	decorators: [
		(Story) => (
			<div className="mx-auto w-full max-w-5xl">
				<Story />
			</div>
		),
	],
	tags: ["autodocs"],
	render: (args) => (
		<StatefulPatch initial={{ focusFilter: args.focusFilter, groups: args.groups }}>
			{(view, patch) => (
				<WorkspacePracticeCatalog
					{...args}
					focusFilter={view.focusFilter}
					groups={view.groups}
					onFocusFilterChange={(focusFilter) => {
						args.onFocusFilterChange(focusFilter);
						patch({ focusFilter });
					}}
					onSetGroupVisual={(slug, visual) => {
						args.onSetGroupVisual(slug, visual);
						patch({
							groups: view.groups.map((group) =>
								group.slug === slug ? { ...group, ...visual } : group,
							),
						});
					}}
					onSetGroupShownToDevelopers={(slug, shownToPeople) => {
						args.onSetGroupShownToDevelopers(slug, shownToPeople);
						patch({
							groups: view.groups.map((group) =>
								group.slug === slug ? { ...group, shownToPeople } : group,
							),
						});
					}}
				/>
			)}
		</StatefulPatch>
	),
});

export const Populated = meta.story({
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		// The page's own `<h1>` sits above this component, so a group is a level-2 heading, not the
		// level 3 an accordion defaults to — axe cannot see the skip with no `<h1>` in the story.
		await expect(canvas.getAllByRole("heading", { level: 2 })).toHaveLength(groups.length);
	},
});

/** A group's icon and color save as chosen: the arrows move through the grid and save nothing. */
export const ArrowsInTheColorGridSaveNothing = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: `Edit the icon and color for ${longNamedGroup.name}` }),
		);
		const colors = within(await screen.findByRole("group", { name: "Color" }));
		colors.getByRole("button", { name: "Red" }).focus();
		await userEvent.keyboard("{ArrowRight}{ArrowDown}{ArrowRight}");
		await expect(colors.getByRole("button", { name: "Sky" })).toHaveFocus();
		await expect(args.onSetGroupVisual).not.toHaveBeenCalled();

		await userEvent.keyboard("{Enter}");
		await expect(args.onSetGroupVisual).toHaveBeenCalledOnce();
		await expect(args.onSetGroupVisual).toHaveBeenCalledWith(longNamedGroup.slug, { color: "sky" });
	},
});

/** Each group header is one button, so its provenance badge has to be plain text inside it. */
export const WithCatalogProvenance = meta.story({
	args: {
		groups: groups.map((group) => ({ ...group, catalogOrigin: catalogOrigin(group.slug) })),
		practices: practices.map((practice) => ({
			...practice,
			catalogOrigin: catalogOrigin(practice.slug, "UPDATE_WAITING"),
		})),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Same as the catalog")).not.toHaveLength(0);
		await expect(canvas.getAllByText("Catalog update waiting")).not.toHaveLength(0);
	},
});

export const GroupResetToCatalog = meta.story({
	args: {
		groups: [
			{ ...longNamedGroup, catalogOrigin: catalogOrigin(longNamedGroup.slug, "EDITED_HERE") },
			{ ...issueAuthoringGroup, catalogOrigin: catalogOrigin(issueAuthoringGroup.slug) },
		],
	},
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: `More actions for ${issueAuthoringGroup.name}` }),
		);
		await expect(
			within(await screen.findByRole("menu")).queryByRole("menuitem", { name: "Reset to catalog" }),
		).not.toBeInTheDocument();
		await userEvent.keyboard("{Escape}");
		await userEvent.click(
			canvas.getByRole("button", { name: `More actions for ${longNamedGroup.name}` }),
		);
		await userEvent.click(await screen.findByRole("menuitem", { name: "Reset to catalog" }));
		await expect(args.onResetGroup).toHaveBeenCalledWith(longNamedGroup.slug);
	},
});

export const ReviewedByPeople = meta.story({
	args: {
		practices: [
			withDefinition(
				{ ...prDescriptionPractice, groupSlug: longNamedGroup.slug },
				{
					reviewedBy: {
						by: "PEOPLE",
						humanReason: { code: "DESIGN_JUDGEMENT", description: "Design choices need a person." },
						limits: [],
					},
				},
			),
			{ ...testCoveragePractice, groupSlug: longNamedGroup.slug, position: 1 },
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Reviewed by people")).toHaveLength(1);
	},
});

export const WithInstanceCatalog = meta.story({
	args: {
		library: {
			open: true,
			onOpenChange: fn(),
			state: {
				status: "ready",
				practices: [
					{
						slug: "explain-change",
						name: "Explain what changed and why",
						kind: "scm.pull_request",
						whyItMatters:
							"A reviewer who has to reconstruct intent from the diff reviews the code and not the decision.",
						groupSlug: "review-ready-work",
						groupName: "Review-ready work",
						availability: "AVAILABLE",
						reviewedBy: { by: "HEPHAESTUS", humanReason: null, limits: [] },
					},
					{
						slug: longTextPractice.slug,
						name: nameOf(longTextPractice),
						kind: longTextPractice.kind,
						groupSlug: longTextPractice.groupSlug,
						groupName: longNamedGroup.name,
						availability: "ADOPTED",
						reviewedBy: { by: "HEPHAESTUS", humanReason: null, limits: [] },
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		canvas.getByRole("heading", { name: "Instance catalog" });
		await expect(
			canvas.getAllByRole("link", { name: /Explain what changed and why/u }),
		).toHaveLength(1);
	},
});

export const NarrowContainer = meta.story({
	args: WithInstanceCatalog.input.args,
	decorators: [
		(Story) => (
			<div className="w-full max-w-md">
				<Story />
			</div>
		),
	],
	parameters: { chromatic: { viewports: [320, 931, 1440] } },
	play: async ({ canvas }) => {
		const group = canvas.queryByRole("radiogroup", { name: "Filter by kind of work" });
		const controls = [
			...(group
				? within(group).getAllByRole("radio")
				: [canvas.getByRole("combobox", { name: "Filter by kind of work" })]),
			canvas.getByRole("button", { name: "Show catalog" }),
			canvas.getByRole("button", { name: "Create group" }),
			canvas.getByRole("link", { name: "Create practice" }),
		];
		for (const control of controls) {
			const rect = control.getBoundingClientRect();
			const hit = document.elementFromPoint(rect.left + rect.width / 2, rect.top + rect.height / 2);
			await expect(hit?.closest("button, a")).toBe(control);
		}
		await expectNoPageOverflow();
	},
});

/** At 640 px the filter turns from a select into a segmented control, which must still fit the row. */
export const At640 = meta.story({
	args: WithInstanceCatalog.input.args,
	globals: { viewport: { value: "zoom200" } },
	parameters: { chromatic: { viewports: [640] } },
	play: async ({ canvas, userEvent }) => {
		await expect(window.innerWidth).toBe(640);
		const group = canvas.getByRole("radiogroup", { name: "Filter by kind of work" });
		await expectNoPageOverflow();
		// The labels wrap to fit, and the highlight still covers the chosen option exactly.
		await userEvent.click(
			within(group).getByRole("radio", { name: /Pull or merge request reviews/u }),
		);
		const chosen = within(group).getByRole("radio", { checked: true }).getBoundingClientRect();
		await waitFor(async () => {
			const highlight = group
				.querySelector('[data-slot="segmented-control-indicator"]')
				?.getBoundingClientRect();
			await expect(highlight?.top).toBeCloseTo(chosen.top, 0);
			await expect(highlight?.left).toBeCloseTo(chosen.left, 0);
			await expect(highlight?.height).toBeCloseTo(chosen.height, 0);
			await expect(highlight?.width).toBeCloseTo(chosen.width, 0);
		});
	},
});

/** The library is a section of this page, so its failure must not take the tree down with it. */
export const InstanceCatalogFailed = meta.story({
	args: {
		library: {
			open: true,
			onOpenChange: fn(),
			state: {
				status: "error",
				pending: false,
				// 5xx is the classifier's retryable branch; a bare Error renders no Retry button.
				error: { status: 503, detail: "Catalog service unavailable" },
				onRetry: fn(),
			},
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		// The workspace's own practices are still readable beside the failed library.
		await expect(canvas.getByRole("link", { name: nameOf(longTextPractice) })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		const state = args.library?.state;
		await expect(state?.status === "error" && state.onRetry).toHaveBeenCalledOnce();
	},
});

export const InstanceCatalogLoading = meta.story({
	args: {
		library: { open: true, onOpenChange: fn(), state: { status: "loading" } },
	},
	play: async ({ canvas }) => {
		const library = within(canvas.getByRole("region", { name: "Instance catalog" }));
		await expect(library.queryByRole("status")).not.toBeInTheDocument();
		await expect(
			canvas
				.getByRole("region", { name: "Instance catalog" })
				.querySelectorAll('[data-slot="skeleton"]').length,
		).toBeGreaterThan(0);
	},
});

export const FilteredToNothing = meta.story({
	args: { focusFilter: "docs.document" },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("No practices match this filter")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Clear the filter" }));
		await expect(args.onFocusFilterChange).toHaveBeenCalledWith("ALL");
	},
});

export const AtScale = meta.story({
	args: { groups: scaleGroups, practices: scalePractices },
	parameters: { chromatic: { viewports: [320, 1440] } },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("button", { name: /^Reorder /u })).toHaveLength(73);
		await expect(canvas.getByText("No practices here")).toBeVisible();
		await expect(canvas.getByText("Unassigned", { exact: true })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const KeyboardReordersAtScale = meta.story({
	args: AtScale.input.args,
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(window.innerWidth).toBe(320);
		const denseGroup = canvas
			.getByText(scaleGroupNames[0] ?? "")
			.closest('[data-slot="accordion-item"]');
		if (!(denseGroup instanceof HTMLElement)) {
			throw new Error("The group with 40 practices did not render");
		}
		const group = within(denseGroup);
		const name = densePracticeName(0);
		const handle = group.getByRole("button", { name: `Reorder ${name}` });
		const row = handle.closest('[role="listitem"]');
		await expect(group.getAllByRole("listitem")).toHaveLength(40);
		handle.focus();

		await userEvent.keyboard("[Space][End]");
		await expect(group.getAllByRole("listitem").at(-1)).toBe(row);
		await expect(args.onMovePractice).not.toHaveBeenCalled();
		await waitFor(async () => expect(handle).toHaveFocus());
		await userEvent.keyboard("[Space]");

		await expect(args.onMovePractice).toHaveBeenCalledWith("scale-group-0-0", "scale-group-0", 39);
		await expectNoPageOverflow();
	},
});

export const PracticeNameOpensTheDetailLevel = meta.story({
	args: {
		practices: [
			{ ...prDescriptionPractice, groupSlug: longNamedGroup.slug, position: 0 },
			{ ...mockUnassignedPractice, groupSlug: longNamedGroup.slug, position: 1 },
		],
	},
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: nameOf(prDescriptionPractice) });
		await expect(
			new URL(link.getAttribute("href") ?? "", "https://example.test").searchParams.get("detail"),
		).toBe("practice:pr-description-quality");
	},
});

export const Filtered = meta.story({
	args: { focusFilter: "scm.issue" },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Clear the filter to reorder practices.")).toBeVisible();
		// The row the filter keeps loses its handle; the group's own handle stays, because only entry
		// handles are gated on the filter.
		await expect(
			canvas.queryByRole("button", { name: `Reorder ${nameOf(issuePractice)}` }),
		).not.toBeInTheDocument();
		await expect(
			canvas.getByRole("button", { name: `Reorder ${longNamedGroup.name}` }),
		).toBeVisible();
	},
});

export const MoveToUnassigned = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: `More actions for ${nameOf(mockPracticeLongText)}` }),
		);
		await userEvent.click(await screen.findByRole("menuitemradio", { name: "Unassigned" }));
		await expect(args.onMovePractice).toHaveBeenCalledWith(mockPracticeLongText.slug, null, 1);
	},
});

export const DownloadAsFiles = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: `More actions for ${nameOf(mockPracticeLongText)}` }),
		);
		await userEvent.click(await screen.findByRole("menuitem", { name: "Download as files" }));
		await expect(args.onDownloadPractice).toHaveBeenCalledWith(
			expect.objectContaining({ slug: mockPracticeLongText.slug }),
		);
	},
});

export const MoveWithoutDragging = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: `More actions for ${nameOf(mockPracticeLongText)}` }),
		);
		await userEvent.click(await screen.findByRole("menuitem", { name: "Move down" }));
		await expect(args.onMovePractice).toHaveBeenCalledWith(
			mockPracticeLongText.slug,
			longNamedGroup.slug,
			1,
		);
	},
});

export const MoveGroupWithoutDragging = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: `More actions for ${longNamedGroup.name}` }),
		);
		await userEvent.click(await screen.findByRole("menuitem", { name: "Move down" }));
		await expect(args.onReorderGroups).toHaveBeenCalledWith([
			issueAuthoringGroup.slug,
			longNamedGroup.slug,
		]);
	},
});

export const KeyboardReordering = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		const name = nameOf(mockPracticeLongText);
		const second = `position 2 of 2 in ${longNamedGroup.name}`;
		canvas.getByRole("button", { name: `Reorder ${name}` }).focus();
		await userEvent.keyboard("[Space]");
		await screen.findByText(`Picked up ${name}.`);
		await userEvent.keyboard("[ArrowDown]");
		await screen.findByText(`Moving ${name}, ${second}.`);
		await userEvent.keyboard("[Space]");
		await screen.findByText(`Moved ${name} to ${second}.`);
		await expect(args.onMovePractice).toHaveBeenCalledWith(
			mockPracticeLongText.slug,
			longNamedGroup.slug,
			1,
		);
	},
});

export const Reordering = meta.story({
	args: {
		pending: {
			...idlePending,
			blockedPracticeOrderBuckets: new Set([longNamedGroup.slug]),
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", {
				name: `Reorder ${nameOf(mockPracticeLongText)}`,
			}),
		).toHaveAttribute("aria-disabled", "true");
		await expect(
			canvas.getByRole("button", {
				name: `Reorder ${nameOf(mockUnassignedPractice)}`,
			}),
		).not.toHaveAttribute("aria-disabled", "true");
	},
});

export const DeletingGroup = meta.story({
	args: {
		pending: {
			...idlePending,
			groupSlugs: new Set([longNamedGroup.slug]),
			groupStructure: true,
			blockedMoveDestinationSlugs: new Set([longNamedGroup.slug]),
			blockedPracticeOrderBuckets: new Set([longNamedGroup.slug, "__unassigned__"]),
		},
	},
	play: async ({ canvas, userEvent }) => {
		const actions = canvas.getByRole("button", {
			name: `More actions for ${nameOf(mockUnassignedPractice)}`,
		});
		await userEvent.click(actions);
		await expect(
			await screen.findByRole("menuitemradio", { name: issueAuthoringGroup.name }),
		).toBeEnabled();
		await expect(screen.getByRole("menuitemradio", { name: longNamedGroup.name })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const Empty = meta.story({
	args: {
		groups: [],
		practices: [],
		library: { open: false, onOpenChange: fn(), state: { status: "loading" } },
	},
	parameters: { chromatic: { viewports: [1440] } },
});

export const EmptyDestinations = meta.story({
	args: {
		groups: mockGroups,
		practices: [],
	},
	play: async ({ canvas }) => {
		for (const group of mockGroups) {
			const groupSection = canvas.getByText(group.name).closest('[data-slot="accordion-item"]');
			if (!(groupSection instanceof HTMLElement)) {
				throw new Error(`Group ${group.name} not rendered`);
			}
			await expect(within(groupSection).getByText("No practices here")).toBeVisible();
		}
		await expect(canvas.getByText("Nothing unassigned")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const CrossGroupDrag = meta.story({
	args: {
		groups: mockGroups,
		practices: [{ ...prDescriptionPractice, groupSlug: reviewReadyGroup.slug }],
	},
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		const handle = canvas.getByRole("button", { name: `Reorder ${nameOf(prDescriptionPractice)}` });
		const destinationGroup = canvas
			.getByText(issueAuthoringGroup.name)
			.closest('[data-slot="accordion-item"]');
		if (!(destinationGroup instanceof HTMLElement)) {
			throw new Error("Destination group not rendered");
		}
		const destination = within(destinationGroup).getByText("No practices here");
		await keepDragAwayFromEdges(handle, destination);
		const start = handle.getBoundingClientRect();
		const end = destination.getBoundingClientRect();
		const coords = { x: end.left + end.width / 2, y: end.top + end.height / 2 };
		const scrollTop = window.scrollY;

		await userEvent.pointer([
			{
				target: handle,
				coords: { x: start.left + start.width / 2, y: start.top + start.height / 2 },
				keys: "[MouseLeft>]",
			},
			{ target: destination, coords },
		]);
		await expect(
			await within(destinationGroup).findByRole("button", {
				name: `Reorder ${nameOf(prDescriptionPractice)}`,
			}),
		).toBeVisible();
		await expect(args.onMovePractice).not.toHaveBeenCalled();
		await expect(window.scrollY).toBe(scrollTop);

		await userEvent.pointer({ target: destinationGroup, coords, keys: "[/MouseLeft]" });

		await expect(args.onMovePractice).toHaveBeenCalledWith(
			prDescriptionPractice.slug,
			issueAuthoringGroup.slug,
			0,
		);
	},
});

export const BetweenRowsDrag = meta.story({
	args: {
		groups: mockGroups,
		practices: [
			{ ...prDescriptionPractice, groupSlug: reviewReadyGroup.slug },
			{ ...reviewThoroughnessPractice, groupSlug: issueAuthoringGroup.slug, position: 0 },
			{ ...testCoveragePractice, groupSlug: issueAuthoringGroup.slug, position: 1 },
		],
	},
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		const source = prDescriptionPractice;
		const anchor = testCoveragePractice;
		const handle = canvas.getByRole("button", { name: `Reorder ${nameOf(source)}` });
		const anchorRow = canvas
			.getByRole("button", { name: `Reorder ${nameOf(anchor)}` })
			.closest<HTMLElement>('[role="listitem"]');
		if (!anchorRow) {
			throw new Error("Destination practice row not rendered");
		}
		await keepDragAwayFromEdges(handle, anchorRow);
		const start = handle.getBoundingClientRect();
		const end = anchorRow.getBoundingClientRect();

		await userEvent.pointer([
			{
				target: handle,
				coords: { x: start.left + start.width / 2, y: start.top + start.height / 2 },
				keys: "[MouseLeft>]",
			},
			{
				target: handle,
				coords: { x: start.left + start.width / 2, y: start.top + start.height / 2 + 10 },
			},
			{
				target: anchorRow,
				coords: { x: end.left + end.width / 2, y: end.top + end.height * 0.25 },
			},
			{ target: anchorRow, keys: "[/MouseLeft]" },
		]);

		await expect(args.onMovePractice).toHaveBeenCalledWith(
			source.slug,
			issueAuthoringGroup.slug,
			1,
		);
	},
});

export const BlockedDestinationDrag = meta.story({
	args: {
		groups: mockGroups,
		practices: [{ ...prDescriptionPractice, groupSlug: null }],
		pending: {
			...idlePending,
			blockedMoveDestinationSlugs: new Set([issueAuthoringGroup.slug]),
		},
	},
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		const handle = canvas.getByRole("button", { name: `Reorder ${nameOf(prDescriptionPractice)}` });
		const destinationGroup = canvas
			.getByText(issueAuthoringGroup.name)
			.closest<HTMLElement>('[data-slot="accordion-item"]');
		if (!destinationGroup) {
			throw new Error("Blocked destination group not rendered");
		}
		const destination = within(destinationGroup).getByText("No practices here");
		await keepDragAwayFromEdges(handle, destination);
		const start = handle.getBoundingClientRect();
		const end = destination.getBoundingClientRect();

		await userEvent.pointer([
			{
				target: handle,
				coords: { x: start.left + start.width / 2, y: start.top + start.height / 2 },
				keys: "[MouseLeft>]",
			},
			{
				target: handle,
				coords: { x: start.left + start.width / 2, y: start.top + start.height / 2 + 10 },
			},
			{
				target: destination,
				coords: { x: end.left + end.width / 2, y: end.top + end.height / 2 },
			},
			{ target: destination, keys: "[/MouseLeft]" },
		]);

		await expect(args.onMovePractice).not.toHaveBeenCalled();
	},
});

/**
 * A practice edited in the practice repository takes its definition and group from its folder there.
 * Its menu keeps those actions in view but unavailable, under the label that says why; its order
 * inside the group stays the workspace's.
 */
export const EditedInRepository = meta.story({
	args: {
		practices: practices.map((practice) =>
			practice.slug === longTextPractice.slug
				? { ...practice, editedIn: "REPOSITORY" as const }
				: practice,
		),
	},
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		// Only the practice edited there carries the badge.
		await expect(canvas.getAllByText("Edited in the practice repository")).toHaveLength(1);
		await userEvent.click(
			canvas.getByRole("button", { name: `More actions for ${nameOf(mockPracticeLongText)}` }),
		);
		const menu = within(await screen.findByRole("menu"));
		await expect(menu.getByText("Edited in the practice repository")).toBeVisible();
		await expect(menu.getByRole("menuitem", { name: "Edit practice" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		// Each unavailable item says why on itself: the label sits far from Move to and Delete.
		for (const item of [
			menu.getByRole("menuitem", { name: "Edit practice" }),
			menu.getByRole("menuitem", { name: "Delete practice" }),
			menu.getByRole("menuitemradio", { name: issueAuthoringGroup.name }),
			menu.getByRole("menuitemradio", { name: "Unassigned" }),
		]) {
			await expect(item).toHaveAttribute("aria-disabled", "true");
			await expect(item).toHaveAccessibleDescription("Edited in the practice repository");
		}
		// Download reads the practice and changes nothing, so it stays.
		await expect(menu.getByRole("menuitem", { name: "Download as files" })).not.toHaveAttribute(
			"aria-disabled",
			"true",
		);

		await userEvent.click(menu.getByRole("menuitem", { name: "Move down" }));
		await expect(args.onMovePractice).toHaveBeenCalledTimes(1);
		await expect(args.onMovePractice).toHaveBeenCalledWith(
			mockPracticeLongText.slug,
			longNamedGroup.slug,
			1,
		);
	},
});

const stoppedPractices = practices.map((practice) =>
	practice.slug === longTextPractice.slug ? { ...practice, state: "STOPPED" as const } : practice,
);

/** Only the stopped practice carries the badge. It keeps its feedback mode, and its menu offers the resume. */
export const Stopped = meta.story({
	args: { practices: stoppedPractices },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getAllByText("Stopped")).toHaveLength(1);
		await userEvent.click(
			canvas.getByRole("button", { name: `More actions for ${nameOf(mockPracticeLongText)}` }),
		);
		const menu = within(await screen.findByRole("menu"));
		await expect(menu.queryByRole("menuitem", { name: "Stop practice" })).toBeNull();
		await userEvent.click(menu.getByRole("menuitem", { name: "Resume practice" }));
		await expect(args.onResumePractice).toHaveBeenCalledWith(
			expect.objectContaining({ slug: mockPracticeLongText.slug }),
		);
	},
});

/** Stop does not change the definition, so a practice edited in the practice repository offers it too. */
export const StopsARepositoryPractice = meta.story({
	args: {
		practices: practices.map((practice) =>
			practice.slug === longTextPractice.slug
				? { ...practice, editedIn: "REPOSITORY" as const }
				: practice,
		),
	},
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: `More actions for ${nameOf(mockPracticeLongText)}` }),
		);
		const menu = within(await screen.findByRole("menu"));
		await userEvent.click(menu.getByRole("menuitem", { name: "Stop practice" }));
		await expect(args.onStopPractice).toHaveBeenCalledWith(
			expect.objectContaining({ slug: mockPracticeLongText.slug }),
		);
	},
});

/** While a practice is being stopped or resumed, its menu starts no second change. */
export const ChangingItsState = meta.story({
	args: {
		practices: stoppedPractices,
		pending: { ...idlePending, practiceSlugs: new Set([longTextPractice.slug]) },
	},
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: `More actions for ${nameOf(mockPracticeLongText)}` }),
		);
		const menu = within(await screen.findByRole("menu"));
		await expect(menu.getByRole("menuitem", { name: "Resume practice" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const RepositoryPracticeDragStaysInItsGroup = meta.story({
	args: {
		groups: mockGroups,
		practices: [{ ...prDescriptionPractice, groupSlug: null, editedIn: "REPOSITORY" }],
	},
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		const handle = canvas.getByRole("button", { name: `Reorder ${nameOf(prDescriptionPractice)}` });
		const destinationGroup = canvas
			.getByText(issueAuthoringGroup.name)
			.closest<HTMLElement>('[data-slot="accordion-item"]');
		if (!destinationGroup) {
			throw new Error("Destination group not rendered");
		}
		const destination = within(destinationGroup).getByText("No practices here");
		const start = handle.getBoundingClientRect();
		const end = destination.getBoundingClientRect();

		await userEvent.pointer([
			{
				target: handle,
				coords: { x: start.left + start.width / 2, y: start.top + start.height / 2 },
				keys: "[MouseLeft>]",
			},
			{
				target: handle,
				coords: { x: start.left + start.width / 2, y: start.top + start.height / 2 + 10 },
			},
			{
				target: destination,
				coords: { x: end.left + end.width / 2, y: end.top + end.height / 2 },
			},
			{ target: destination, keys: "[/MouseLeft]" },
		]);

		await expect(args.onMovePractice).not.toHaveBeenCalled();
	},
});

export const FeedbackModeLevels = meta.story({
	args: {
		groups: mockGroups,
		practices: [
			{
				...withDefinition(prDescriptionPractice, { name: "Nobody has touched this one" }),
				slug: "from-workspace",
				feedbackMode: inheritedFeedbackMode("AUTOMATIC"),
			},
			{
				...withDefinition(prDescriptionPractice, { name: "Its group decided" }),
				slug: "from-group",
				feedbackMode: inheritedFeedbackMode("ON_REQUEST", "GROUP"),
			},
			{
				...withDefinition(prDescriptionPractice, { name: "Singled out" }),
				slug: "held",
				feedbackMode: chosenFeedbackMode("OFF"),
			},
		].map((practice) => ({ ...practice, groupSlug: reviewReadyGroup.slug })),
	},
	play: async ({ canvas }) => {
		// Scoped row by row: asserting that all three sentences exist somewhere on the page would pass
		// just as well if every row carried the same one, which is the mix-up this story is about.
		const expected = [
			["Nobody has touched this one", "Automatic", "Follows the workspace default"],
			["Its group decided", "On request", `Follows ${reviewReadyGroup.name}`],
			["Singled out", "Off", "Set for this practice"],
		] as const;

		for (const [name, feedbackMode, decidedBy] of expected) {
			const listitem = canvas.getByText(name).closest('[role="listitem"]');
			if (!(listitem instanceof HTMLElement)) {
				throw new Error(`No row for ${name}`);
			}
			const row = within(listitem);
			await expect(row.getByText(feedbackMode).closest('[data-slot="badge"]')).toBeVisible();
			await expect(row.getByText(decidedBy)).toBeVisible();
		}
		await expectNoPageOverflow();
	},
});

/** Automatic with the work copy off at some level: the row says nothing is posted on the work. */
export const AutomaticWithTheWorkCopyOff = meta.story({
	args: {
		groups: mockGroups,
		practices: [
			{
				...withDefinition(prDescriptionPractice, { name: "Quiet on the work" }),
				slug: "quiet-on-the-work",
				groupSlug: reviewReadyGroup.slug,
				feedbackMode: inheritedFeedbackMode("AUTOMATIC", "WORKSPACE", false),
			},
		],
	},
	play: async ({ canvas }) => {
		const listitem = canvas.getByText("Quiet on the work").closest('[role="listitem"]');
		if (!(listitem instanceof HTMLElement)) {
			throw new Error("No row for the practice");
		}
		const row = within(listitem);
		await expect(row.getByText("Automatic")).toBeVisible();
		await expect(row.getByText("Nothing is posted on the work")).toBeVisible();
	},
});

export const FeedbackModeIsReadOnlyHere = meta.story({
	args: {
		groups: mockGroups,
		practices: [
			{
				...withDefinition(prDescriptionPractice, { name: "Set here" }),
				slug: "held",
				groupSlug: reviewReadyGroup.slug,
				feedbackMode: chosenFeedbackMode("ON_REQUEST"),
			},
		],
	},
	parameters: {
		chromatic: { disableSnapshot: true },
	},
	globals: { viewport: { value: "desktop" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "More actions for Set here" }));
		const menu = within(await screen.findByRole("menu"));
		await expect(menu.getByRole("menuitem", { name: "Change in review settings" })).toHaveAttribute(
			"href",
			"/w/demo/admin/practices/review",
		);
		for (const label of Object.values(FEEDBACK_MODE_LABELS)) {
			await expect(menu.queryByRole("menuitemradio", { name: label })).not.toBeInTheDocument();
			await expect(menu.queryByRole("menuitem", { name: label })).not.toBeInTheDocument();
		}
	},
});
