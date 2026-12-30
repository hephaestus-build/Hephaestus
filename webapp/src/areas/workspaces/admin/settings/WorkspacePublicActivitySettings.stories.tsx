import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { ApplyAlertUpdate, expectAlertUpdate } from "@/stories/alert-update";

import { withStandardPage } from "@/stories/decorators";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

import { WorkspacePublicActivitySettings } from "./WorkspacePublicActivitySettings";

const meta = preview.meta({
	component: WorkspacePublicActivitySettings,
	parameters: { layout: "fullscreen", chromatic: { viewports: [320, 1440] } },
	decorators: [withStandardPage],
	args: {
		workspaceName: "Hephaestus",
		address: "https://hephaestus.build/w/hephaestus",
		state: {
			status: "ready",
			enabled: false,
			allowSearchEngines: false,
			contributorsWithoutAccount: false,
			live: false,
			pending: undefined,
		},
		onEnabledChange: fn(),
		onSearchEnginesChange: fn(),
		onContributorsWithoutAccountChange: fn(),
	},
});

const PAGE = "Publish the page";
const WITHOUT_ACCOUNT = "Show contributors without an account";

/** The confirmation, once it has arrived: a dialog fades in, and what is inside it reads as transparent until then. */
async function confirmation() {
	const dialog = await screen.findByRole("alertdialog");
	await expectSettledVisible(dialog);
	return within(dialog);
}

const live = {
	status: "ready",
	enabled: true,
	allowSearchEngines: false,
	contributorsWithoutAccount: false,
	live: true,
	pending: undefined,
} as const;

/** Turning the page on asks first, and says what becomes public. */
export const Off = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByText("Off. This workspace is not set to publish a public activity page."),
		).toBeVisible();
		await expect(canvas.queryByRole("switch", { name: "Allow search engines" })).toBeNull();
		await userEvent.click(canvas.getByRole("switch", { name: PAGE }));
		const dialog = await confirmation();
		await expect(
			dialog.getByRole("heading", { name: "Make the activity of Hephaestus public?" }),
		).toBeVisible();
		await expect(
			dialog.getByText(/^When the page is public, anyone can see it without signing in\./u),
		).toBeVisible();
		await expect(dialog.getByText(/the public repositories of this workspace/u)).toBeVisible();
		await expect(dialog.getByText(/code changes each person opened and reviewed/u)).toBeVisible();
		await expect(
			dialog.getByText(/People without an account are counted, not named, until you choose/u),
		).toBeVisible();
		await expect(args.onEnabledChange).not.toHaveBeenCalled();
		await userEvent.click(dialog.getByRole("button", { name: "Make public" }));
		await expect(args.onEnabledChange).toHaveBeenCalledWith(true);
	},
});

export const ConfirmationCancelled = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("switch", { name: PAGE }));
		const dialog = await confirmation();
		await userEvent.click(dialog.getByRole("button", { name: "Cancel" }));
		await expect(args.onEnabledChange).not.toHaveBeenCalled();
		await expect(canvas.getByRole("switch", { name: PAGE })).not.toBeChecked();
	},
});

/** The page is on and public: its address, the search engines' choice, and how many people are left out. */
export const On = meta.story({
	args: { state: live },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("switch", { name: PAGE })).toBeChecked();
		await expect(
			canvas.getByText("On. Anyone can see it at https://hephaestus.build/w/hephaestus."),
		).toBeVisible();
		// The page never counts the people it leaves out: a count would tell an admin who hid themselves.
		await expect(canvas.queryByText("People left out of the page")).toBeNull();
		await expect(canvas.getByRole("switch", { name: "Allow search engines" })).not.toBeChecked();
		await userEvent.click(canvas.getByRole("switch", { name: "Allow search engines" }));
		await expect(args.onSearchEnginesChange).toHaveBeenCalledWith(true);
		await expect(canvas.getByRole("switch", { name: WITHOUT_ACCOUNT })).not.toBeChecked();
		await expect(
			canvas.getByText("Off. People without an account are counted on the page, not named."),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("switch", { name: WITHOUT_ACCOUNT }));
		const dialog = await confirmation();
		await expect(dialog.getByText(/These people have not chosen to be named here/u)).toBeVisible();
		await expect(args.onContributorsWithoutAccountChange).not.toHaveBeenCalled();
		await userEvent.click(dialog.getByRole("button", { name: "Show contributors" }));
		await expect(args.onContributorsWithoutAccountChange).toHaveBeenCalledWith(true);
		// Turning the page off is a change of mind, not a decision to confirm.
		await userEvent.click(canvas.getByRole("switch", { name: PAGE }));
		await expect(args.onEnabledChange).toHaveBeenCalledWith(false);
		await expectDismissed("alertdialog");
	},
});

export const ContributorConfirmationCancelled = meta.story({
	args: { state: live },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("switch", { name: WITHOUT_ACCOUNT }));
		const dialog = await confirmation();
		await expect(
			dialog.getByRole("heading", { name: "Show contributors without an account?" }),
		).toBeVisible();
		await userEvent.click(dialog.getByRole("button", { name: "Cancel" }));
		await expect(canvas.getByRole("switch", { name: WITHOUT_ACCOUNT })).not.toBeChecked();
	},
});

/**
 * Just turned off: the workspace list may still read from before the change. The saved Off decides,
 * so no address, preview or search choice is shown.
 */
export const OffWhileStatusCatchesUp = meta.story({
	args: { state: { ...live, enabled: false } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: PAGE })).not.toBeChecked();
		await expect(
			canvas.getByText("Off. This workspace is not set to publish a public activity page."),
		).toBeVisible();
		await expect(canvas.queryByRole("switch", { name: "Allow search engines" })).toBeNull();
		await expect(canvas.queryByRole("switch", { name: WITHOUT_ACCOUNT })).toBeNull();
		await expect(canvas.queryByText(/Anyone can see it/u)).toBeNull();
		await expect(canvas.queryByText(/private window/u)).toBeNull();
	},
});

export const SearchEnginesAllowed = meta.story({
	args: { state: { ...live, allowSearchEngines: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Allow search engines" })).toBeChecked();
	},
});

/** The page names people without an account, and turning that off counts them again. */
export const ContributorsWithoutAccountShown = meta.story({
	args: { state: { ...live, contributorsWithoutAccount: true } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("switch", { name: WITHOUT_ACCOUNT })).toBeChecked();
		await expect(
			canvas.getByText("On. People without an account are named on the page until they object."),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("switch", { name: WITHOUT_ACCOUNT }));
		await expect(args.onContributorsWithoutAccountChange).toHaveBeenCalledWith(false);
	},
});

/**
 * The workspace turned the page on, but the workspace list does not confirm that it is public. The
 * screen says the choice is on, names what a public page also needs, and guesses no reason.
 */
export const OnPublicationUnconfirmed = meta.story({
	args: { state: { ...live, live: false } },
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<WorkspacePublicActivitySettings
					{...args}
					state={updated ? args.state : { ...live, enabled: false, live: false }}
				/>
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas, userEvent }) => {
		await expectAlertUpdate(canvas, /Public availability is not confirmed/u, async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
		await expect(canvas.getByRole("switch", { name: PAGE })).toBeChecked();
		await expect(canvas.getByText("On for this workspace.")).toBeVisible();
		await expect(
			canvas.getByText(
				"Public availability is not confirmed. Public pages also require instance permission and an active workspace.",
			),
		).toBeVisible();
		await expect(canvas.getByRole("switch", { name: "Allow search engines" })).not.toBeChecked();
		await expect(
			canvas.getByText(
				"Off. A public page asks search engines not to list it. This is a request, not an access restriction.",
			),
		).toBeVisible();
		await expect(canvas.queryByText(/Anyone can see it/u)).toBeNull();
		await expect(canvas.queryByText(/private window/u)).toBeNull();
		await expect(canvas.queryByText(/instance administrator/u)).toBeNull();
	},
});

/** Allowing search engines is a choice for when the page is public, not a claim that it is listed. */
export const OnPublicationUnconfirmedSearchAllowed = meta.story({
	args: { state: { ...live, live: false, allowSearchEngines: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Allow search engines" })).toBeChecked();
		await expect(
			canvas.getByText("On. Search engines are allowed to list the page when it is public."),
		).toBeVisible();
		await expect(canvas.queryByText(/Anyone can see it/u)).toBeNull();
	},
});

/** A failed refresh of the settings keeps the last ones, says so, and offers Retry. */
export const SettingsRefreshFailed = meta.story({
	args: {
		state: {
			...live,
			refreshFailure: { error: { status: 503 }, onRetry: fn(), pending: false },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("These settings may be out of date")).toBeVisible();
		await expect(canvas.getByRole("button", { name: /Retry/u })).toBeEnabled();
		await expect(canvas.getByRole("switch", { name: PAGE })).toBeChecked();
	},
});

export const RefusedDuringRetry = meta.story({
	args: { state: { status: "error", error: { status: 403 }, pending: true, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("You do not have access to the public activity page settings"),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.queryByRole("switch", { name: PAGE })).toBeNull();
	},
});

/** Refused settings show no switch and no retry that would be refused again. */
export const Refused = meta.story({
	args: { state: { pending: false, status: "error", error: { status: 403 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("You do not have access to the public activity page settings"),
		).toBeVisible();
		await expect(canvas.queryByRole("switch")).toBeNull();
		await expect(canvas.queryByRole("button", { name: /Retry/u })).toBeNull();
	},
});

/** While a change saves, its switch waits and says so. */
export const Saving = meta.story({
	args: { state: { ...live, pending: "enabled" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: PAGE })).toHaveAttribute(
			"aria-readonly",
			"true",
		);
		await expect(canvas.getByRole("switch", { name: "Allow search engines" })).toBeEnabled();
	},
});

export const SavingContributorsWithoutAccount = meta.story({
	args: { state: { ...live, pending: "contributors-without-account" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: WITHOUT_ACCOUNT })).toHaveAttribute(
			"aria-readonly",
			"true",
		);
		await expect(canvas.getByRole("switch", { name: PAGE })).not.toHaveAttribute(
			"aria-readonly",
			"true",
		);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("switch")).toBeNull();
	},
});

export const Failed = meta.story({
	args: {
		state: { pending: false, status: "error", error: new Error("Network down"), onRetry: fn() },
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(
			args.state.status === "error" ? args.state.onRetry : undefined,
		).toHaveBeenCalledOnce();
	},
});

/** At 320 px the confirmation keeps its text left-aligned, bullets included. */
export const ConfirmationNarrow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("switch", { name: PAGE }));
		const dialog = await confirmation();
		await expect(
			getComputedStyle(dialog.getByText(/^When the page is public/u)).textAlign,
		).not.toBe("center");
	},
});

export const Dark = meta.story({
	args: { state: live },
	globals: { theme: "dark" },
});

export const Reflow = meta.story({
	args: { state: live },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
