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

/** Main has the shell and practice setup. PR #8260 has version files and comparison results. The three separate administration entries are proposed. */
export const ThreeEntries = meta.story({
	args: { start: "Overview" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Overview", level: 1 })).toBeVisible();
	},
});

/** Main has the shell and practice setup. PR #8260 has saved cases and comparisons. In this proposal, save work from a review or a URL. Workflows → Saved cases holds copies, notes, expiry and deletion. Open a case to plan a test. A workflow has Definition, Versions, Tests and Used by. Tests shows the plan, scope, model, expected answers, comparisons, evidence, steps and costs. Agent runs shows attempts and links to cancellation or retry. Practice setup controls activation. */
export const TwoEntries = meta.story({
	args: { start: "Overview", integrated: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Overview", level: 1 })).toBeVisible();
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
