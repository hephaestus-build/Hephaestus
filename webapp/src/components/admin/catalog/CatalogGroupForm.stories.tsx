import type { Meta, StoryObj } from "@storybook/react-vite";
import { type ReactNode, useState } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";

import { DetailDrawerStack } from "@/components/layout/detail-drawer/DetailDrawerStack";
import { LevelCancel } from "@/components/layout/detail-drawer/LevelCancel";
import {
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { withPageBehind } from "@/stories/decorators";
import { expectDismissed, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow, expectPanelContentInset } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { catalogGroupLevel, GUARDED_CATALOG_LEVEL_KINDS } from "./catalog-search";
import { CatalogFormLevel } from "./CatalogFormLevel";
import { CatalogGroupForm } from "./CatalogGroupForm";
import { catalogGroup } from "./fixtures";

const group = catalogGroup();

/** The group's drawer level over the catalog, as the page opens it. */
function InCatalogDrawer({ slug, children }: { slug: string | undefined; children: ReactNode }) {
	return (
		<Stateful initial={[catalogGroupLevel(slug)]}>
			{(stack, setStack) => (
				<DetailDrawerStack
					stack={stack}
					guardedKinds={GUARDED_CATALOG_LEVEL_KINDS}
					onClose={(depth) => setStack(stack.slice(0, depth))}
				>
					{(entry, level) => (
						<CatalogFormLevel
							kind={entry.kind}
							nested={level.nested}
							path={{
								behind: [{ label: "Practice catalog", depth: 0 }],
								onClose: (depth) => setStack(stack.slice(0, depth)),
							}}
						>
							{children}
						</CatalogFormLevel>
					)}
				</DetailDrawerStack>
			)}
		</Stateful>
	);
}

const meta = {
	component: CatalogGroupForm,
	parameters: { layout: "fullscreen", chromatic: { viewports: [1440] } },
	decorators: [withPageBehind],
	args: { isPending: false, onSubmit: fn(), cancel: <LevelCancel /> },
	argTypes: { cancel: { control: false } },
	render: (args) => (
		<InCatalogDrawer slug={args.mode === "edit" ? args.group.slug : undefined}>
			<CatalogGroupForm {...args} />
		</InCatalogDrawer>
	),
	tags: ["autodocs"],
} satisfies Meta<typeof CatalogGroupForm>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Create: Story = {
	args: { mode: "create" },
	// Axe runs when the play ends, so end on the drawer's settled panel, not mid-fade.
	play: async () => {
		await expect(await settledDrawerPanel()).toBeVisible();
	},
};

export const Edit: Story = {
	args: { mode: "edit", group },
	play: async () => {
		await expect(await settledDrawerPanel()).toBeVisible();
	},
};

export const HephaestusUpdateAvailable: Story = {
	play: async () => {
		await expectPanelContentInset(await settledDrawerPanel());
	},
	args: {
		mode: "edit",
		group: catalogGroup({
			state: "UPDATE_WAITING",
			changeKind: "PRESENTATION",
			shipped: {
				name: "Review-ready work",
				description: "Make every change easy to review.",
				icon: "PackageCheck",
				color: "sky",
			},
		}),
		onUseHephaestusVersion: fn(),
	},
};

export const RefreshFailed: Story = {
	args: {
		mode: "edit",
		group,
		refreshAlert: (
			<QueryErrorAlert
				error={{ status: 503 }}
				title="We could not refresh the group"
				onRetry={fn()}
			/>
		),
	},
	play: async () => {
		await expectPanelContentInset(await settledDrawerPanel());
		await expect(screen.getByText("We could not refresh the group")).toBeVisible();
		await expect(screen.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(screen.getByRole("textbox", { name: /Name/u })).toHaveValue(group.name);
	},
};

export const StaleEdit: Story = {
	args: { mode: "edit", group, conflict: true, onContinueWithDraft: fn() },
	play: async () => {
		await settledDrawerPanel();
		await expect(screen.getByText("This group changed while you were editing")).toBeVisible();
		await expect(screen.getByRole("button", { name: "Save changes" })).toBeDisabled();
	},
};

export const Submitting: Story = {
	args: { mode: "edit", group, isPending: true },
	play: async () => {
		await expect(screen.getByRole("textbox", { name: /Name/u })).toBeDisabled();
	},
};

export const NarrowViewport: Story = {
	args: { mode: "create" },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPanelOverflow(await settledDrawerPanel());
	},
};

const customized = catalogGroup({ state: "EDITED_HERE", name: "Packaging work, our way" });

/**
 * The page's part: restoring the default runs, then the page mounts the form again for the restored
 * group, keyed as the route keys it.
 */
function RestoreThatRemounts({ onRestore }: { onRestore: () => void }) {
	const [state, setState] = useState({ generation: 0, group: customized, restoring: false });
	return (
		<InCatalogDrawer slug={customized.slug}>
			<CatalogGroupForm
				key={state.generation}
				mode="edit"
				group={state.group}
				isPending={false}
				isResetPending={state.restoring}
				onSubmit={fn()}
				cancel={<LevelCancel />}
				onUseHephaestusVersion={() => {
					onRestore();
					setState((current) => ({ ...current, restoring: true }));
					void standInRequest().then(() => {
						setState((current) => ({
							generation: current.generation + 1,
							group: catalogGroup(),
							restoring: false,
						}));
					});
				}}
			/>
		</InCatalogDrawer>
	);
}

const onRestore = fn();

/**
 * Restoring the default from the keyboard. Escape closes only the confirmation, not the drawer, and
 * returns focus to its button. A confirmed restore closes it, and the button keeps focus while the
 * restore runs. Then the form mounts again, the button is gone, and focus goes to the panel's
 * heading, which now says the group uses the Hephaestus default.
 */
export const RestoreDefaultByKeyboard: Story = {
	args: { mode: "edit", group: customized },
	parameters: { chromatic: { disableSnapshot: true } },
	render: () => <RestoreThatRemounts onRestore={onRestore} />,
	play: async () => {
		const panel = await settledDrawerPanel();
		const dialog = await openConfirmByKeyboard(
			within(panel).getByRole("button", { name: "Restore Hephaestus default" }),
			"Restore Hephaestus default?",
		);
		await expect(panel).toBeVisible();
		await userEvent.tab();
		await expect(
			within(dialog).getByRole("button", { name: "Restore Hephaestus default" }),
		).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(onRestore).toHaveBeenCalledOnce();
		await expectDismissed("alertdialog");
		await expectPendingKeepsFocus(panel, "Restoring default…");

		await waitFor(async () =>
			expect(
				within(screen.getByRole("dialog")).getByRole("heading", {
					name: "Uses Hephaestus default",
				}),
			).toHaveFocus(),
		);
	},
};
