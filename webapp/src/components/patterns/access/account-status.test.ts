import { expect, it } from "vitest";

import { accountStatusLabel } from "./account-status";

it("names an account status and falls back to Unknown for a new status", () => {
	expect(accountStatusLabel("SUSPENDED_BY_PROVIDER")).toBe("Unknown");
	expect(accountStatusLabel("ACTIVE")).toBe("Active");
});
