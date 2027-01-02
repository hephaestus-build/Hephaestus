import type { Response } from "@playwright/test";

import { expect, loginAsDevAdmin, test } from "./fixtures";

function isMentoringSettingsWrite(response: Response) {
	return (
		response.url().includes("/workspaces/e2e/mentoring-settings") &&
		response.request().method() === "PATCH"
	);
}

test("shared conversations can be turned off and on", async ({ page }) => {
	await loginAsDevAdmin(page);

	await page.goto("/w/e2e/admin/settings");
	const shared = page.getByRole("switch", { name: "Shared conversations" });
	await expect(shared).toHaveAttribute("aria-checked", "true");
	// The second change puts the seeded state back for the other tests.
	for (const enabled of ["false", "true"]) {
		const [response] = await Promise.all([
			page.waitForResponse(isMentoringSettingsWrite),
			shared.click(),
		]);
		expect(response.status()).toBe(200);
		await expect(shared).toHaveAttribute("aria-checked", enabled);
	}
});
