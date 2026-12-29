import { expect, it } from "vitest";

import { removalReasonLabel } from "./research-labels";

it("names a removal reason and falls back to Unknown for a new reason", () => {
	expect(removalReasonLabel("COURT_ORDER")).toBe("Unknown");
	expect(removalReasonLabel("ACCOUNT_ERASED")).toBe("Account erased");
});
