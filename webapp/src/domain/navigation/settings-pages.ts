import { type HistoryState, linkOptions } from "@tanstack/react-router";

/**
 * The sections of the settings dialog, in groups. Each id ends the address of its section, which
 * sign-in, emails and posted comments return to, so it stays when a label changes.
 */
export const SETTINGS_GROUPS = [
	["account", "security"],
	["general", "notifications"],
	["ai", "privacy"],
] as const;

export type SettingsSectionId = (typeof SETTINGS_GROUPS)[number][number];

/** What the dialog shows: a section, or on a phone the list of them, which a wide window shows beside the first. */
export type SettingsView = SettingsSectionId | "menu";

export const SETTINGS_LABELS = {
	account: "Account",
	security: "Security",
	general: "General",
	notifications: "Notifications",
	ai: "AI",
	privacy: "Privacy",
} satisfies Record<SettingsSectionId, string>;

export const FIRST_SETTINGS_SECTION = "account" satisfies SettingsSectionId;

/**
 * The settings of each section, in their order. Each id is a fragment of its section's address, and it
 * stays like the id of a section.
 */
const SECTION_SETTINGS = {
	account: ["connected-accounts", "workspaces", "export", "delete-account"],
	security: ["passkeys", "sessions"],
	general: ["theme", "time-zone"],
	notifications: ["email"],
	ai: ["ai-choice", "practice-feedback", "browser-assistant"],
	privacy: ["slack", "research", "operator"],
} as const satisfies Record<SettingsSectionId, readonly string[]>;

export type SettingId = (typeof SECTION_SETTINGS)[SettingsSectionId][number];

/** Every setting with its section, in the order of the dialog. */
export const SETTING_PLACES: readonly { id: SettingId; section: SettingsSectionId }[] =
	SETTINGS_GROUPS.flat().flatMap((section) =>
		SECTION_SETTINGS[section].map((id) => ({ id, section })),
	);

export interface SettingWords {
	label: string;
	/** Other words that find the setting. */
	keywords: readonly string[];
}

/** The words of each setting that no tool declares. `app/settings` adds the words of the tools. */
export const SETTINGS = {
	"connected-accounts": {
		label: "Linked accounts",
		keywords: ["connected accounts", "sign-in", "login", "password"],
	},
	workspaces: { label: "Workspaces", keywords: ["leave a workspace"] },
	export: {
		label: "Export data",
		keywords: ["your data", "download", "privacy", "GDPR"],
	},
	"delete-account": { label: "Delete account", keywords: ["erase"] },
	passkeys: {
		label: "Passkeys",
		keywords: ["recovery codes", "two-factor", "password", "login"],
	},
	sessions: {
		label: "Sessions",
		keywords: ["devices", "sign out", "log out"],
	},
	theme: {
		label: "Theme",
		keywords: ["appearance", "color mode", "dark mode", "light mode"],
	},
	"time-zone": { label: "Time zone", keywords: ["dates", "UTC"] },
	email: { label: "Email", keywords: ["e-mail", "mail", "alerts"] },
	"ai-choice": { label: "AI choice", keywords: ["model", "cloud", "No AI"] },
	"practice-feedback": {
		label: "Comments on your work",
		keywords: ["practice feedback"],
	},
	"browser-assistant": { label: "Browser assistant", keywords: ["agent"] },
	research: { label: "Research", keywords: ["study", "consent"] },
	operator: { label: "This server", keywords: ["employer", "who runs it"] },
} as const satisfies Partial<Record<SettingId, SettingWords>>;

/** The setting that a fragment names, and the section it is in. */
export function settingPlace(fragment: string) {
	return SETTING_PLACES.find(({ id }) => id === fragment);
}

export function isSettingsSection(id: string): id is SettingsSectionId {
	return Object.hasOwn(SETTINGS_LABELS, id);
}

/** The view that the `settings` search parameter names. */
export function settingsViewOf(value: unknown): SettingsView | undefined {
	return value === "menu" || (typeof value === "string" && isSettingsSection(value))
		? value
		: undefined;
}

/** The view that the search of a location asks for. */
export function settingsIn(search: object | undefined): SettingsView | undefined {
	return search && "settings" in search ? settingsViewOf(search.settings) : undefined;
}

declare module "@tanstack/react-router" {
	interface HistoryState {
		/** How many entries of the history the settings dialog added to the page it opened on. */
		settingsDepth?: number;
		/** Counts the requests for one setting, because the router ignores a link to where the person already is. */
		settingsVisit?: number;
	}
}

/** What an entry of the settings keeps in the browser's history. */
export function settingsState(settingsDepth: number, setting?: SettingId) {
	return ({ settingsVisit = 0 }: HistoryState): HistoryState => ({
		settingsDepth,
		...(setting && { settingsVisit: settingsVisit + 1 }),
	});
}

/** The address that the browser shows, which a shared link opens on its own. */
export function settingsAddress(view: SettingsView, setting?: SettingId) {
	return view === "menu"
		? linkOptions({ to: "/settings", search: {} })
		: linkOptions({
				to: "/settings/$section",
				params: { section: view },
				search: {},
				...(setting && { hash: setting }),
			});
}

/**
 * Opens the settings over the page that the person is on. The page keeps its address below the one that
 * the browser shows, so a reload brings both back. It loses its fragment there, because the router
 * cannot read a fragment back from below a mask. Closing goes back to the page's own entry, which has it.
 */
export function settingsLink(view: SettingsView, setting?: SettingId, settingsDepth = 1) {
	return {
		to: ".",
		search: <Search extends object>(previous: Search) => ({ ...previous, settings: view }),
		mask: settingsAddress(view, setting),
		state: settingsState(settingsDepth, setting),
		resetScroll: false,
	} as const;
}
