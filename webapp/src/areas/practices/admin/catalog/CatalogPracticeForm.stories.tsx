import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import { LevelCancel } from "@/components/patterns/details/drawer/LevelCancel";
import { mockMergeReviewFields, mockPracticeDefinitionOptions } from "@/mocks/fixtures/practice";
import {
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { withPageBehind } from "@/stories/decorators";
import { expectDismissed, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow, expectPanelContentInset } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { catalogPracticeLevel, GUARDED_CATALOG_LEVEL_KINDS } from "./catalog-search";
import { CatalogFormLevel } from "./CatalogFormLevel";
import { CatalogPracticeForm, type CatalogPracticeFormProps } from "./CatalogPracticeForm";
import { catalogPractice, catalogPracticeDefinition, handOffWorkflow } from "./fixtures";

const groups = [
	{ slug: "communication", name: "Communication" },
	{ slug: "version-control", name: "Version control" },
];

const practice = catalogPractice({
	slug: "clear-pr-description",
	groupSlug: "communication",
	definition: catalogPracticeDefinition({ name: "Write a clear pull request description" }),
});

/** The form in its catalog drawer, as the catalog opens it. */
function PracticeFormInDrawer({
	failure,
	...args
}: CatalogPracticeFormProps & { failure?: RefreshFailure }) {
	return (
		<Stateful
			initial={[catalogPracticeLevel(args.mode === "edit" ? args.practice.slug : undefined)]}
		>
			{(stack, setStack) => (
				<DetailDrawerStack
					stack={stack}
					guardedKinds={GUARDED_CATALOG_LEVEL_KINDS}
					onClose={(depth) => setStack(stack.slice(0, depth))}
				>
					{(entry, level) => (
						<CatalogFormLevel
							kind={entry.kind}
							failure={failure}
							nested={level.nested}
							path={{
								behind: [{ label: "Practice catalog", depth: 0 }],
								onClose: (depth) => setStack(stack.slice(0, depth)),
							}}
						>
							<CatalogPracticeForm {...args} />
						</CatalogFormLevel>
					)}
				</DetailDrawerStack>
			)}
		</Stateful>
	);
}

const meta = preview.meta({
	component: CatalogPracticeForm,
	parameters: { docs: isolatedDocs, layout: "fullscreen", chromatic: { viewports: [1440] } },
	decorators: [withPageBehind],
	args: {
		definitionOptions: mockPracticeDefinitionOptions,
		cancel: <LevelCancel />,
		groups,

		onSubmit: fn(),
	},
	argTypes: { cancel: { control: false } },
	render: (args) => <PracticeFormInDrawer {...args} />,
});

export const Create = meta.story({
	args: { mode: "create" },
	parameters: {
		chromatic: { viewports: [320, 1440] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPanelOverflow(await settledDrawerPanel());
	},
});

export const Edit = meta.story({
	args: { mode: "edit", practice },
	// Axe runs when the play ends, so end on the drawer's settled panel, not mid-fade.
	play: async () => {
		await expect(await settledDrawerPanel()).toBeVisible();
	},
});

export const MergerWithAppliesWhen = meta.story({
	args: {
		mode: "edit",
		practice: catalogPractice({
			...practice,
			definition: catalogPracticeDefinition({
				...mockMergeReviewFields,
				about: "MERGER",
				appliesWhen: {
					anyOf: [{ changedPath: ["**/*.swift"] }],
					otherwise: "The change has no Swift code.",
				},
			}),
		}),
	},
	// Axe runs when the play ends, so end on the drawer's settled panel, not mid-fade.
	play: async () => {
		await expect(await settledDrawerPanel()).toBeVisible();
	},
});

export const ReviewedByPeople = meta.story({
	args: {
		mode: "edit",
		practice: catalogPractice({
			...practice,
			definition: catalogPracticeDefinition({
				reads: { sources: [] },
				reviewedBy: {
					by: "PEOPLE",
					humanReason: {
						code: "NEEDS_PRODUCT_CONTEXT",
						description: "Only the team knows the product context.",
					},
					limits: [],
				},
			}),
		}),
	},
	// Axe runs when the play ends, so end on the drawer's settled panel, not mid-fade.
	play: async () => {
		await expect(await settledDrawerPanel()).toBeVisible();
	},
});

export const EarlierScriptWithScan = meta.story({
	args: {
		mode: "edit",
		practice: catalogPractice({
			...practice,
			definition: catalogPracticeDefinition({
				script: "export default function practiceScript() { return {}; }",
				scan: {
					itemKind: "scm.file",
					include: ["src/**/*.ts"],
					exclude: ["**/*.test.ts"],
					context: [],
					reads: { sources: [] },
				},
			}),
		}),
	},
	// Axe runs when the play ends, so end on the drawer's settled panel, not mid-fade.
	play: async () => {
		await expect(await settledDrawerPanel()).toBeVisible();
		await expect(screen.queryByRole("button", { name: /^Script/u })).toBeNull();
		await expect(
			screen.getByText("Saving removes the old practice script from this entry."),
		).toBeVisible();
		await expect(screen.getByText("Copy it first if you still need it.")).toBeVisible();
		await expect(screen.getByText(/export default function practiceScript/u)).toBeVisible();
		await expect(screen.getByRole("button", { name: "Copy practice script" })).toBeEnabled();
		await expect(screen.queryByText(/The old version keeps it/u)).toBeNull();
	},
});

export const StaleEdit = meta.story({
	args: { mode: "edit", practice, conflict: true, onContinueWithDraft: fn() },
	play: async () => {
		await settledDrawerPanel();
		await expect(screen.getByText("This practice changed while you were editing")).toBeVisible();
		await expect(screen.getByRole("button", { name: "Save changes" })).toBeDisabled();
	},
});

export const RestoringTheHephaestusDefault = meta.story({
	args: {
		mode: "edit",
		practice: catalogPractice({
			...practice,
			state: "EDITED_HERE",
			shipped: catalogPracticeDefinition({ criteria: "The Hephaestus criteria" }),
		}),
		onUseHephaestusVersion: fn(),
	},
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args }) => {
		await settledDrawerPanel();
		await userEvent.click(screen.getByRole("button", { name: "Restore Hephaestus default" }));
		const dialog = await screen.findByRole("alertdialog");
		await expect(dialog).toHaveAccessibleDescription(/discards unsaved changes/u);
		await userEvent.click(
			within(dialog).getByRole("button", { name: "Restore Hephaestus default" }),
		);
		await expect(args.onUseHephaestusVersion).toHaveBeenCalledOnce();
	},
});

const customized = catalogPractice({
	...practice,
	state: "EDITED_HERE",
	shipped: catalogPracticeDefinition({ criteria: "The Hephaestus criteria" }),
});

/**
 * Restoring the default from the keyboard. Escape closes only the confirmation, not the drawer. A
 * confirmed restore closes it, and its button keeps focus while the restore runs. Then the button
 * is gone, and focus goes to the panel's heading.
 */
export const RestoreDefaultByKeyboard = meta.story({
	args: { mode: "edit", practice: customized, onUseHephaestusVersion: fn() },
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => (
		<Stateful initial={{ practice: customized, restoring: false }}>
			{(current, set) => (
				<PracticeFormInDrawer
					{...args}
					mode="edit"
					practice={current.practice}
					pending={current.restoring ? "restore" : undefined}
					onUseHephaestusVersion={() => {
						args.onUseHephaestusVersion?.();
						set({ ...current, restoring: true });
						void standInRequest().then(() => {
							set({ practice: catalogPractice({ ...practice }), restoring: false });
						});
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args }) => {
		const panel = await settledDrawerPanel();
		const dialog = await openConfirmByKeyboard(
			within(panel).getByRole("button", { name: "Restore Hephaestus default" }),
			"Restore Hephaestus default?",
		);
		await expect(panel).toBeVisible();
		await userEvent.tab();
		await userEvent.keyboard("{Enter}");
		await expect(args.onUseHephaestusVersion).toHaveBeenCalledOnce();
		await expectDismissed("alertdialog");
		await expect(dialog.isConnected).toBe(false);
		await expectPendingKeepsFocus(panel, "Restoring default…");

		await waitFor(async () =>
			expect(within(panel).getByRole("heading", { name: "Uses Hephaestus default" })).toHaveFocus(),
		);
	},
});

export const HephaestusUpdateAvailable = meta.story({
	args: {
		mode: "edit",
		practice: catalogPractice({
			...practice,
			state: "UPDATE_WAITING",
			changeKind: "REVIEW",
			shipped: catalogPracticeDefinition({ criteria: "The updated default criteria" }),
		}),
		releaseReview: <p>Compare the adopted, saved, and proposed fields.</p>,
		onUseHephaestusVersion: fn(),
		onKeepCurrentDefinition: fn(),
	},
	play: async () => {
		const popup = await settledDrawerPanel();
		await expectPanelContentInset(popup);
		await expect(
			screen.getByText("Compare the adopted, saved, and proposed fields."),
		).toBeVisible();
		await expect(
			screen.queryByRole("button", { name: "Keep saved version" }),
		).not.toBeInTheDocument();
	},
});

export const Submitting = meta.story({
	args: { mode: "edit", practice, pending: "save" },
	// Axe runs when the play ends, so end on the drawer's settled panel, not mid-fade.
	play: async () => {
		await expect(await settledDrawerPanel()).toBeVisible();
	},
});

export const RefreshFailed = meta.story({
	args: {
		mode: "edit",
		practice,
	},
	render: (args) => (
		<PracticeFormInDrawer
			{...args}
			failure={{ error: { status: 503 }, pending: false, onRetry: fn() }}
		/>
	),
	play: async () => {
		await expectPanelContentInset(await settledDrawerPanel());
		await expect(screen.getByText("We could not refresh the practice editor")).toBeVisible();
		await expect(screen.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(screen.getByRole("textbox", { name: "Name *" })).toHaveValue(
			practice.definition.name,
		);
	},
});

export const CurrentWorkflow = meta.story({
	args: { mode: "edit", practice: catalogPractice({ workflowPackage: handOffWorkflow }) },
	play: async () => {
		await settledDrawerPanel();
		await expect(
			screen.getByText(/Issue handoff · Read the description → Check the issue link/u),
		).toBeVisible();
		await expect(screen.queryByRole("button", { name: /^Script/u })).toBeNull();
	},
});
