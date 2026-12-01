import { describe, expect, it } from "vitest";

import { type ContactSettings, contactSettingsUpdate, DEFAULT } from "./contact-settings";

const settings: ContactSettings = {
	initiative: { value: "SOMETIMES", isDefault: true },
	preferredRoute: { value: "SLACK_DM", isDefault: false },
	paused: { value: false, isDefault: true },
	revision: 7,
};

describe("contactSettingsUpdate", () => {
	it("keeps a default setting on the default when another setting changes", () => {
		expect(contactSettingsUpdate(settings, "paused", true)).toStrictEqual({
			initiative: DEFAULT,
			preferredRoute: "SLACK_DM",
			paused: true,
			revision: 7,
		});
	});

	it("resets one chosen setting and keeps the other choices", () => {
		expect(
			contactSettingsUpdate(
				{ ...settings, paused: { value: true, isDefault: false } },
				"preferredRoute",
				DEFAULT,
			),
		).toStrictEqual({
			initiative: DEFAULT,
			preferredRoute: DEFAULT,
			paused: true,
			revision: 7,
		});
	});

	it("makes a choice of the default's own value", () => {
		expect(contactSettingsUpdate(settings, "initiative", "SOMETIMES").initiative).toBe("SOMETIMES");
	});
});
