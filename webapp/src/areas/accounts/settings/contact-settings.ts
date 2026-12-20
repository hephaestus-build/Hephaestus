export interface ContactSetting<Value> {
	value: Value;
	/** The setting follows the Hephaestus default; otherwise the person chose `value`. */
	isDefault: boolean;
}

/** A person's contact settings, as the server reads them: every setting always has a value. */
export interface ContactSettings {
	/** `ONLY_WHEN_AGREED`, `SOMETIMES` or `OFTEN`; an open code. */
	initiative: ContactSetting<string>;
	/** `APP` or `SLACK_DM`; an open code. */
	preferredRoute: ContactSetting<string>;
	paused: ContactSetting<boolean>;
	revision: number;
}

export type ContactSettingName = "initiative" | "preferredRoute" | "paused";

/** The reset: the setting follows the Hephaestus default again. */
export const DEFAULT = "DEFAULT";

type Choice<Value> = Value | typeof DEFAULT;

/** The update the server takes: every setting, each a value or the reset, and the revision it was read at. */
export interface ContactSettingsUpdate {
	initiative: Choice<string>;
	preferredRoute: Choice<string>;
	paused: Choice<boolean>;
	revision: number;
}

function current<Value>(setting: ContactSetting<Value>): Choice<Value> {
	return setting.isDefault ? DEFAULT : setting.value;
}

/**
 * The whole update for one change. Every other setting is sent as it is now. A setting that follows
 * the default is sent as the reset, never as its value: the value would make it a choice, and a later
 * change of the default would no longer reach it.
 */
export function contactSettingsUpdate(
	settings: ContactSettings,
	name: ContactSettingName,
	choice: Choice<string | boolean>,
): ContactSettingsUpdate {
	return {
		initiative: current(settings.initiative),
		preferredRoute: current(settings.preferredRoute),
		paused: current(settings.paused),
		revision: settings.revision,
		[name]: choice,
	};
}
