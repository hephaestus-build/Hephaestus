import type { Response } from "@playwright/test";

import { expect, loginAsDevAdmin, test } from "./fixtures";

function isFeedbackSettingsWrite(response: Response) {
	return (
		response.url().includes("/workspaces/e2e/feedback-settings") &&
		response.request().method() === "PATCH"
	);
}

test("sending feedback can be paused and resumed", async ({ page }) => {
	await loginAsDevAdmin(page);

	await page.goto("/w/e2e/admin/practices/review?section=feedback-mode");
	await expect(
		page.getByRole("heading", { name: "Workspace settings", exact: true }),
	).toBeVisible();
	await expect(page.getByRole("tab", { name: "Feedback mode", selected: true })).toBeVisible();
	await expect(page.getByRole("heading", { name: "Sending feedback", exact: true })).toBeVisible();

	const send = page.getByRole("switch", { name: "Send feedback" });
	await expect(send).toHaveAttribute("aria-checked", "true");
	// The second change puts the seeded state back for the other tests.
	for (const sending of ["false", "true"]) {
		const [response] = await Promise.all([
			page.waitForResponse(isFeedbackSettingsWrite),
			send.click(),
		]);
		expect(response.status()).toBe(200);
		await expect(send).toHaveAttribute("aria-checked", sending);
	}
});
