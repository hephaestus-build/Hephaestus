import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { NOT_PUBLISHED } from "@/stories/legal-texts";

import { OperatorText } from "./OperatorText";

const meta = preview.meta({
	component: OperatorText,
	parameters: { layout: "padded" },
	args: { name: "privacy notice", reader: "member", state: NOT_PUBLISHED },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/has not published its privacy notice yet/u)).toBeVisible();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadFailed = meta.story({ args: { state: { status: "error" } } });
