import { expect, it } from "vite-plus/test";

import { aboutRoleLabel } from "./about-role-labels";

it("displays a neutral label for a role from a newer server", () => {
	expect(aboutRoleLabel("AUTHOR")).toBe("Author");
	expect(aboutRoleLabel("APPROVER")).toBe("Other role");
	expect(aboutRoleLabel("constructor")).toBe("Other role");
});
