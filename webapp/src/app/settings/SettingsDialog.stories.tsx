import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { SettingsExample } from "@/app/settings-example";
import { searchableSettings } from "@/app/settings/searchable-settings";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { settingsLink } from "@/domain/navigation/settings-pages";
import { expectSettledVisible } from "@/stories/overlay";

import { ThemeSetting } from "@/modules/accounts/account/ThemeSetting";
import { SettingSkeleton, SettingsRows } from "@/modules/platform/navigation/shared/SettingsGroup";
import { SettingsDialog } from "./SettingsDialog";

/** Each section has its own address. The links in these stories open it, as in the app. */
const meta = preview.meta({
	component: SettingsDialog,
	// The example reads the open section from the address.
	render: ({ available, onClose }) => <SettingsExample available={available} onClose={onClose} />,
	args: {
		open: true,
		view: "account",
		available: searchableSettings,
		linkTo: settingsLink,
		onBack: fn(),
		onClose: fn(),
		children: null,
	},
	parameters: { docs: isolatedDocs, layout: "fullscreen", controls: { disable: true } },
	tags: ["page"],
});

const settings = async () => within(await screen.findByRole("dialog", { name: "Settings" }));

/** The list and the first section, side by side. Another section replaces the first one. */
export const Account = meta.story({
	parameters: { router: { initialUrl: "/?settings=account" } },
	play: async () => {
		const dialog = await settings();
		await expectSettledVisible(dialog.getByRole("region", { name: "Account" }));
		await expect(dialog.getByRole("link", { name: "Account" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await userEvent.click(dialog.getByRole("link", { name: "General" }));
		await expect(await dialog.findByRole("region", { name: "General" })).toBeVisible();
		await expect(dialog.getAllByRole("link", { current: "page" })).toEqual([
			dialog.getByRole("link", { name: "General" }),
		]);
		await userEvent.click(dialog.getByRole("link", { name: "Account" }));
		await expect(await dialog.findByRole("region", { name: "Account" })).toBeVisible();
	},
});

export const Security = meta.story({
	parameters: { router: { initialUrl: "/?settings=security" } },
});

/** The theme is one small control with three icons. */
export const General = meta.story({
	parameters: { router: { initialUrl: "/?settings=general" } },
	play: async () => {
		const dialog = await settings();
		const theme = dialog.getByRole("radiogroup", { name: "Theme" });
		await userEvent.click(within(theme).getByRole("radio", { name: "Light" }));
		await expect(within(theme).getByRole("radio", { name: "Light" })).toBeChecked();
	},
});

export const Notifications = meta.story({
	parameters: { router: { initialUrl: "/?settings=notifications" } },
});

export const Ai = meta.story({
	name: "AI",
	parameters: { router: { initialUrl: "/?settings=ai" } },
});

export const Privacy = meta.story({ parameters: { router: { initialUrl: "/?settings=privacy" } } });

export const Dark = meta.story({
	parameters: { router: { initialUrl: "/?settings=account" } },
	globals: { theme: "dark" },
});

const search = async (words: string) => {
	const dialog = await settings();
	await userEvent.type(dialog.getByRole("combobox", { name: "Search settings" }), words);
	return dialog;
};

/** The results lie over the list. The first one is active, and the section behind stays as it was. */
export const SearchOpen = meta.story({
	parameters: { router: { initialUrl: "/?settings=account" } },
	play: async () => {
		const dialog = await search("a");
		await expectSettledVisible(dialog.getByRole("listbox"));
		const [first] = dialog.getAllByRole("option");
		await expect(first).toHaveAttribute("data-highlighted");
		await expect(dialog.getByRole("region", { name: "Account" })).toBeVisible();
	},
});

/** The usual words for a setting find it too, and the result says which one matched. */
export const SearchByAnotherWord = meta.story({
	parameters: { router: { initialUrl: "/?settings=account" } },
	play: async () => {
		const dialog = await search("dark");
		await expect(dialog.getByRole("option")).toHaveTextContent("ThemeGeneral · dark mode");
		await userEvent.keyboard("{Enter}");
		await expect(await dialog.findByRole("region", { name: "General" })).toBeVisible();
		await expect(dialog.getByRole("link", { name: "General" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await expect(dialog.getByRole("combobox", { name: "Search settings" })).toHaveValue("");
	},
});

/** The whole name, as the list writes it, opens the setting too. */
export const SearchByWholeName = meta.story({
	parameters: { router: { initialUrl: "/?settings=account" } },
	play: async () => {
		const dialog = await search("Theme");
		await userEvent.keyboard("{Enter}");
		await expect(await dialog.findByRole("region", { name: "General" })).toBeVisible();
	},
});

/** A result moves only the pane to its setting. The title, the search and the list stay in place. */
export const SearchResultFarDown = meta.story({
	parameters: { router: { initialUrl: "/?settings=account" } },
	play: async () => {
		const dialog = await search("export");
		await userEvent.click(dialog.getByRole("option", { name: /^Export data/u }));
		const pane = await dialog.findByRole("region", { name: "Account" });
		await waitFor(async () => expect(pane.scrollTop).toBeGreaterThan(0));
		const setting = within(pane)
			.getByRole("button", { name: "Export data" })
			.getBoundingClientRect();
		const { top, bottom } = pane.getBoundingClientRect();
		await expect(setting.top).toBeGreaterThanOrEqual(top);
		await expect(setting.bottom).toBeLessThanOrEqual(bottom);
		const box = screen.getByRole("dialog", { name: "Settings" });
		await expect(box.scrollTop).toBe(0);
		await expect(box.scrollHeight).toBe(box.clientHeight);
	},
});

export const NothingFound = meta.story({
	parameters: { router: { initialUrl: "/?settings=account" } },
	play: async () => {
		const dialog = await search(" ");
		await userEvent.keyboard("{ArrowDown}");
		await expect(dialog.queryByText(/^No settings match/u)).toBeNull();
		await userEvent.keyboard("{Backspace}");
		await search("billing");
		await expect(dialog.getByText("No settings match “billing”")).toBeVisible();
		await userEvent.keyboard("{Escape}");
		await expect(dialog.getByRole("combobox", { name: "Search settings" })).toHaveValue("");
	},
});

/** A confirmation opens over the settings. Escape closes the confirmation, and then the settings. */
export const ConfirmationInside = meta.story({
	parameters: { router: { initialUrl: "/?settings=account" } },
	play: async ({ args }) => {
		const dialog = await settings();
		await userEvent.click(dialog.getByRole("button", { name: "Delete account" }));
		await screen.findByRole("alertdialog", { name: "Delete your account?" });
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
		await expect(args.onClose).not.toHaveBeenCalled();
		await expect(dialog.getByRole("button", { name: "Delete account" })).toHaveFocus();
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
		await expect(args.onClose).toHaveBeenCalledOnce();
	},
});

export const Loading = meta.story({
	parameters: { router: { initialUrl: "/?settings=general" } },
	render: () => (
		<SettingsExample>
			<SettingsRows>
				<SettingSkeleton />
				<SettingSkeleton />
			</SettingsRows>
		</SettingsExample>
	),
});

/** Only the setting that could not load says so. */
export const LoadFailed = meta.story({
	parameters: { router: { initialUrl: "/?settings=general" } },
	render: () => (
		<SettingsExample>
			<SettingsRows>
				<ThemeSetting theme="system" onThemeChange={fn()} />
				<QueryErrorAlert
					title="We could not load your time zone"
					error={undefined}
					pending={false}
					onRetry={fn()}
				/>
			</SettingsRows>
		</SettingsExample>
	),
	play: async () => {
		const dialog = await settings();
		await expect(dialog.getByRole("button", { name: /Retry/u })).toBeVisible();
	},
});

/** A phone shows the list first. A section replaces it, with a way back, and focus follows. */
export const Phone = meta.story({
	parameters: { router: { initialUrl: "/?settings=menu" } },
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		const list = await settings();
		await expect(list.queryByRole("region")).toBeNull();
		await userEvent.click(list.getByRole("link", { name: "Notifications" }));
		const section = await screen.findByRole("region", { name: "Notifications" });
		await waitFor(async () => expect(section).toHaveFocus());
		await userEvent.click(screen.getByRole("button", { name: "All settings" }));
		await expect(await screen.findByRole("link", { name: "Notifications" })).toBeVisible();
	},
});

/** On a phone the results lie over the list too, and the way back leads to all settings. */
export const PhoneSearch = meta.story({
	parameters: { router: { initialUrl: "/?settings=menu" } },
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		const dialog = await search("export");
		await userEvent.click(dialog.getByRole("option", { name: /^Export data/u }));
		await screen.findByRole("region", { name: "Account" });
		await userEvent.click(screen.getByRole("button", { name: "All settings" }));
		await expect(await screen.findByRole("link", { name: "Notifications" })).toBeVisible();
	},
});

export const PhoneSearchOpen = meta.story({
	parameters: { router: { initialUrl: "/?settings=menu" } },
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		const dialog = await search("a");
		await expectSettledVisible(dialog.getByRole("listbox"));
	},
});

export const PhoneSection = meta.story({
	parameters: { router: { initialUrl: "/?settings=privacy" } },
	globals: { viewport: { value: "phone390" } },
});
