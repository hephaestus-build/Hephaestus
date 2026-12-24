import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { levelsOpenedBy } from "@/test/detail-stack";

import { PracticeScriptFixLink } from "./PracticeScriptFixLink";

const meta = preview.meta({
	component: PracticeScriptFixLink,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		workspaceSlug: "demo",
		practiceSlug: "thin-controllers",
		practiceName: "Thin controllers",
		fix: { kind: "EDIT" },
	},
});

export const EditTheScript = meta.story({
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: "Edit the script for Thin controllers" });
		await expect(levelsOpenedBy(link)).toStrictEqual(["practice-edit:thin-controllers"]);
	},
});

/** Time and budget are limits of the server, so the link opens the guide and not the script. */
export const StoppedEarly = meta.story({
	args: { fix: { kind: "GUIDE", guide: "STOPPED_EARLY" } },
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", {
			name: /^Why scripts stop early for Thin controllers/u,
		});
		await expect(new URL(link.getAttribute("href") ?? "").hash).toBe("#the-trace-line");
	},
});
