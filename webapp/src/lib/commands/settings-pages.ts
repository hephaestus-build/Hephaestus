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

/** The settings that Search finds one by one. Each id is a fragment of its section's address. */
export const SETTINGS = {
	"connected-accounts": {
		section: "account",
		label: "Connected accounts",
		keywords: ["GitHub", "GitLab", "Slack", "sign-in", "login", "password"],
	},
	workspaces: { section: "account", label: "Workspaces", keywords: ["leave a workspace"] },
	export: {
		section: "account",
		label: "Export data",
		keywords: ["your data", "download", "privacy", "GDPR"],
	},
	"delete-account": { section: "account", label: "Delete account", keywords: ["erase"] },
	passkeys: {
		section: "security",
		label: "Passkeys",
		keywords: ["recovery codes", "two-factor", "password", "login"],
	},
	sessions: {
		section: "security",
		label: "Sessions",
		keywords: ["devices", "sign out", "log out"],
	},
	theme: {
		section: "general",
		label: "Theme",
		keywords: ["appearance", "color mode", "dark mode", "light mode"],
	},
	"time-zone": { section: "general", label: "Time zone", keywords: ["dates", "UTC"] },
	email: { section: "notifications", label: "Email", keywords: ["e-mail", "mail", "alerts"] },
	"ai-choice": { section: "ai", label: "AI choice", keywords: ["model", "cloud", "No AI"] },
	"practice-feedback": {
		section: "ai",
		label: "Comments on your work",
		keywords: ["practice feedback", "pull requests", "merge requests"],
	},
	"browser-assistant": { section: "ai", label: "Browser assistant", keywords: ["agent"] },
	"public-activity": { section: "privacy", label: "Public activity", keywords: ["visitors"] },
	slack: { section: "privacy", label: "Slack messages", keywords: ["channels"] },
	"product-feedback": {
		section: "privacy",
		label: "Public GitHub issues",
		keywords: ["product feedback", "reports", "mention"],
	},
	research: { section: "privacy", label: "Research", keywords: ["study", "consent"] },
	operator: { section: "privacy", label: "This server", keywords: ["employer", "who runs it"] },
} as const satisfies Record<
	string,
	{ section: SettingsSectionId; label: string; keywords: readonly string[] }
>;

export type SettingId = keyof typeof SETTINGS;

/** Names that an earlier release wrote into comments, emails and bookmarks. */
const EARLIER_FRAGMENTS: Readonly<Record<string, SettingId>> = {
	preferences: "practice-feedback",
	appearance: "theme",
	"danger-zone": "delete-account",
};

/** The setting that a fragment names, also one of an earlier release. */
export function settingOf(fragment: string): SettingId | undefined {
	const id = EARLIER_FRAGMENTS[fragment] ?? fragment;
	return isSetting(id) ? id : undefined;
}

function isSetting(id: string): id is SettingId {
	return Object.hasOwn(SETTINGS, id);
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
