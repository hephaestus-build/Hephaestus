import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Navigation } from "@/stories/navigation/Navigation";

const meta = preview.meta({
	component: Navigation,
	parameters: {
		layout: "fullscreen",
		docs: { story: { inline: false, height: "900px" } },
		chromatic: { viewports: [390, 1440] },
	},
});

/** Main supplies the web shell and workspace switcher. PR #8256 explores personal support. The shared order and Profile in the account menu are proposed. */
export const Member = meta.story({
	args: { start: "Mentoring", reader: "member" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Mentoring", level: 1 })).toBeVisible();
	},
});

/** Main has the web shell and practice setup. PR #8255 adds Overview and PR #8260 has workflow tests. The proposed admin group puts Runs and Workflows beside Overview. Open Workflows for pull requests, Outline documents and Slack threads. Tests are inside the pull request workflow. */
export const Admin = meta.story({
	args: { start: "Overview" },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Overview", level: 1 })).toBeVisible();
		if (import.meta.env.MODE !== "test") {
			return;
		}
		await userEvent.click(canvas.getByRole("link", { name: /2 reviews running/u }));
		await expect(canvas.getByRole("heading", { name: "Queue · 2" })).toBeVisible();
		await userEvent.click(canvas.getByRole("link", { name: /Release checklist/u }));
		await expect(canvas.getByRole("link", { name: "Document review v1" })).toBeVisible();
		await userEvent.click(canvas.getByRole("link", { name: "Work" }));
		await expect(canvas.queryByRole("button", { name: /Back to/u })).toBeNull();
		await userEvent.click(canvas.getByRole("link", { name: /Friday handoff/u }));
		await expect(canvas.getByRole("button", { name: "Back to Work" })).toBeVisible();
	},
});

/** Main supplies the web shell and workspace switcher. PR #8256 explores personal support. The shared order and Profile in the account menu are proposed. Selecting a different workspace opens its own Mentoring page. */
export const SeveralWorkspaces = meta.story({
	args: { start: "Mentoring", workspaces: "several" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Mentoring", level: 1 })).toBeVisible();
	},
});

/** Main supplies the web shell and workspace switcher. PR #8256 explores personal support. The shared order and Profile in the account menu are proposed. Profile stays available without membership. */
export const NoWorkspace = meta.story({
	args: { start: "No workspace", workspaces: "none", reader: "member" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No workspace", level: 1 })).toBeVisible();
	},
});

/** Main supplies the web shell and workspace switcher. PR #8256 explores personal support. The shared order and Profile in the account menu are proposed. The web drawer opens above the current page. */
export const Phone = meta.story({
	args: { start: "Mentoring", phone: true },
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Mentoring", level: 1 })).toBeVisible();
	},
});

/** Main has the web shell. PR #8260 has workflow versions and tests. Compare the proposed names Workflows and Automations in the sidebar. Both open the same page. */
export const WorkflowNames = meta.story({
	args: { start: "Workflows", compareNames: true },
	play: async ({ canvas, userEvent }) => {
		for (const name of ["Automations", "Workflows"]) {
			await userEvent.click(canvas.getByRole("radio", { name }));
			await expect(canvas.getByRole("heading", { name, level: 1 })).toBeVisible();
			if (import.meta.env.MODE === "test") {
				await expect(canvas.getByRole("link", { name })).toHaveAttribute("aria-current", "page");
			}
		}
	},
});
