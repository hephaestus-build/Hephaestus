import { describe, expect, it } from "vitest";

import { allowPageStep } from "./allow";

describe("allowPageStep", () => {
	it.each(["setValue", "setChecked", "setPressed", "clear", "setOpen", "open", "close", "toggle"])(
		"lets %s change a value on the page",
		(action) => {
			expect(allowPageStep({ action })).toBe(true);
		},
	);

	it("never presses, not even an unmarked button", () => {
		expect(allowPageStep({ action: "press" })).toBe(false);
	});

	it("refuses an action outside the list", () => {
		expect(allowPageStep({ action: "select" })).toBe(false);
		expect(allowPageStep({ action: "submit" })).toBe(false);
		expect(allowPageStep({ action: "" })).toBe(false);
	});

	it("leaves every marked step to the person, whatever its action", () => {
		expect(allowPageStep({ action: "setValue", confirm: "Saves the practice" })).toBe(false);
		expect(allowPageStep({ action: "setChecked", confirm: "" })).toBe(false);
	});
});
