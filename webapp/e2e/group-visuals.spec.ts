import { randomUUID } from "node:crypto";

import { expect, loginAsDevAdmin, test } from "./fixtures";

test("the visual editor of a competency opens", async ({ page }) => {
	const name = `Code quality ${randomUUID().slice(0, 8)}`;
	await loginAsDevAdmin(page);
	await page.goto("/w/e2e/admin/learning/outcomes");

	await page.getByRole("button", { name: "New outcome" }).click();
	const dialog = page.getByRole("dialog", { name: "New competency" });
	await dialog.getByRole("textbox", { name: "Name" }).fill(name);
	await dialog.getByRole("button", { name: "Create competency" }).click();
	await expect(page.getByRole("heading", { level: 1, name })).toBeVisible();

	await page.goto("/w/e2e/admin/learning/outcomes");
	await page.getByRole("button", { name: `Edit the icon and color for ${name}` }).click();
	await expect(page.getByRole("dialog", { name: "Icon and color" })).toBeVisible();
});
