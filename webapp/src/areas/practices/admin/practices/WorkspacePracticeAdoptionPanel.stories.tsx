import { expect, fn, screen, userEvent, within } from "storybook/test";
import storybookPreview, { isolatedDocs } from "#.storybook/preview";

import { mockDefinitionOptions } from "@/areas/practices/admin/practice-editor/fixtures";
import type { PracticeAdoptionPreview } from "@/areas/practices/admin/practices/catalog-adoption";
import { definitionOf } from "@/mocks/fixtures/practice";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow } from "@/stories/reflow";
import { expectGenuinelyDisabled } from "@/test/controls";

import { handOffWorkflow } from "@/areas/practices/admin/catalog/fixtures";
import { practiceScript } from "./fixtures";
import {
	WorkspacePracticeAdoptionPanel,
	type PracticeAdoptionState,
} from "./WorkspacePracticeAdoptionPanel";

const preview: PracticeAdoptionPreview = {
	slug: "describe-what-and-why",
	kind: "scm.pull_request",
	availability: "AVAILABLE",
	etag: '"adoption-plan"',
	inheritedFeedbackMode: "AUTOMATIC",
	inheritedFeedbackModeSource: "WORKSPACE",
	inheritedWorkCopyEnabled: false,
	offeredDigest: "sha256:describe-what-and-why",
	group: {
		slug: "review-ready-work",
		disposition: "CREATE_CATALOG_GROUP",
		definition: {
			name: "Review-ready work",
			description: "Work prepared for useful review.",
			icon: null,
			color: null,
		},
	},
	definition: definitionOf({
		name: "Describe what changed and why",
		criteria: "Confirm the pull request explains both the change and its motivation.",
		script: practiceScript(),
	}),
};

type ReadyState = Extract<PracticeAdoptionState, { status: "ready" }>;

const ready = (over: Partial<ReadyState> = {}): ReadyState => ({
	status: "ready",
	preview,
	definitionOptions: mockDefinitionOptions,
	action: "idle",
	...over,
});

/**
 * The panel has no page of its own, so every story mounts a real drawer over a real page.
 */
const meta = storybookPreview.meta({
	component: WorkspacePracticeAdoptionPanel,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		state: ready(),
		onAdopt: fn(),
		path: { behind: [{ label: "Practice setup", depth: 0 }], onClose: fn() },
	},
	argTypes: {
		// A discriminated union renders as a free-text box, which cannot produce a valid value.
		state: { control: false },
		path: { control: false },
	},
	// A real stack, so Escape, an outside press and the header control really close the panel instead
	// of firing an inert spy.
	render: (args) => (
		<InLevelStack entry={{ kind: "catalog-practice", id: preview.slug }} path={args.path}>
			{(level) => <WorkspacePracticeAdoptionPanel {...args} {...level} />}
		</InLevelStack>
	),
});

export const Available = meta.story({
	play: async ({ args }) => {
		const adopt = await screen.findByRole("button", { name: "Add practice" });
		await expectSettledVisible(adopt);
		await expect(screen.getByText("Automatic")).toBeVisible();
		await expect(screen.getByText("Follows the workspace default")).toBeVisible();
		await expect(screen.getByText("Create “Review-ready work”")).toBeVisible();
		await userEvent.click(adopt);
		await expect(args.onAdopt).toHaveBeenCalledOnce();
	},
});

export const ReusesExistingGroup = meta.story({
	args: {
		state: ready({
			preview: { ...preview, group: { ...preview.group, disposition: "REUSE_EXISTING_GROUP" } },
		}),
	},
	play: async () => {
		await expectSettledVisible(await screen.findByText("Join “Review-ready work”"));
	},
});

export const AlreadyAdded = meta.story({
	args: { state: ready({ preview: { ...preview, availability: "ADOPTED" } }) },
	play: async () => {
		const open = await screen.findByRole("link", { name: "Open workspace practice" });
		await expectSettledVisible(open);
		await expect(screen.queryByRole("button", { name: "Add practice" })).not.toBeInTheDocument();
		// The workspace copy opens as another level rather than a page, so the reader never leaves
		// the catalog to look at what is already in it.
		await expect(
			new URL(open.getAttribute("href") ?? "", "https://example.test").searchParams.get("detail"),
		).toContain("practice:describe-what-and-why");
	},
});

export const NameUnavailable = meta.story({
	args: { state: ready({ preview: { ...preview, availability: "SLUG_CONFLICT" } }) },
	play: async () => {
		// Words, colour and icon all come from one registry entry, so the alert and the chip agree.
		const panel = within(await settledDrawerPanel());
		await expectSettledVisible(
			panel.getByText("Another workspace practice already uses this identifier."),
		);
		await expect(screen.getAllByText("Name in use")).toHaveLength(2);
		await expect(screen.queryByRole("button", { name: "Add practice" })).not.toBeInTheDocument();
	},
});

export const Adding = meta.story({
	args: { state: ready({ action: "adding" }) },
	play: async () => {
		await expectGenuinelyDisabled(await screen.findByRole("button", { name: "Adding…" }));
	},
});

export const PreviewWentStale = meta.story({
	args: { state: ready({ action: "stale" }) },
	play: async () => {
		const changed = await screen.findByText("The catalog changed while you were reading");
		await expectSettledVisible(changed);
		await expect(changed.closest('[role="status"]')).toBeVisible();
	},
});

export const UnassignedAndOff = meta.story({
	args: {
		state: ready({
			preview: {
				...preview,
				inheritedFeedbackMode: "OFF",
				inheritedFeedbackModeSource: "WORKSPACE",
				inheritedWorkCopyEnabled: false,
				group: { disposition: "UNASSIGNED" },
			},
		}),
	},
	play: async () => {
		await expectSettledVisible(await screen.findByText("Stay unassigned"));
		await expect(screen.getByText("Off")).toBeVisible();
		await expect(
			screen.getByText(
				"Reviews still record observations. Hephaestus sends no feedback on the work, on practice pages, or in conversations.",
			),
		).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async () => {
		// A skeleton holding the shape the definition will take, so nothing jumps when it lands.
		// It is `aria-hidden`, so the proof is the DOM, not a role.
		const panel = await settledDrawerPanel();
		await expect(panel.querySelectorAll('[data-slot="skeleton"]').length).toBeGreaterThan(0);
		await expect(within(panel).queryByRole("status")).not.toBeInTheDocument();
		await expect(screen.getByRole("heading", { level: 2 })).toHaveTextContent(
			"Loading catalog practice",
		);
	},
});

export const FailedToLoad = meta.story({
	args: {
		state: { status: "error", pending: false, error: new Error("offline"), onRetry: fn() },
	},
	play: async ({ args }) => {
		const retry = await screen.findByRole("button", { name: "Retry" });
		await expectSettledVisible(retry);
		await userEvent.click(retry);
		const { state } = args;
		await expect(state.status === "error" && state.onRetry).toHaveBeenCalledOnce();
	},
});

export const LongContent = meta.story({
	args: {
		state: ready({
			preview: {
				...preview,
				definition: {
					...definitionOf(),
					criteria:
						"Confirm that the pull request explains the behavior change, the operational constraints that shaped it, the alternatives considered, and the evidence used to verify the result. Stay silent when the change is generated automatically and no meaningful author decision exists.",
				},
			},
		}),
	},
});

export const NarrowViewport = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPanelOverflow(await settledDrawerPanel());
	},
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});

export const WorkflowPackage = meta.story({
	args: {
		state: ready({
			preview: {
				...preview,
				definition: { ...preview.definition, script: null },
				workflowPackage: handOffWorkflow,
			},
		}),
	},
	play: async () => {
		await expectSettledVisible(
			await screen.findByText(/Issue handoff · Read the description → Check the issue link/u),
		);
		await expect(screen.queryByText("Built-in")).toBeNull();
	},
});
