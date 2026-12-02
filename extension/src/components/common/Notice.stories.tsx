import { CircleAlertIcon, CircleDashedIcon, InfoIcon, ScrollTextIcon } from "lucide-react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "~/components/common/Button";
import { Notice } from "~/components/common/Notice";

const meta = preview.meta({
	component: Notice,
	tags: ["autodocs"],
	args: {
		icon: CircleDashedIcon,
		title: "Nothing recorded yet",
		children: "Hephaestus follows this work but has not recorded anything about it.",
	},
});

export const Neutral = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Nothing recorded yet" })).toBeVisible();
	},
});

export const Info = meta.story({
	args: {
		tone: "info",
		icon: InfoIcon,
		title: "Sign-in was canceled",
		children: "Nothing changed. To try again, choose a way to sign in.",
	},
});

export const Warning = meta.story({
	args: {
		tone: "warning",
		icon: ScrollTextIcon,
		title: "One step left in Hephaestus",
		children: "Read and accept the current notice in the web app, then come back.",
	},
});

export const WithAction = meta.story({
	args: {
		tone: "destructive",
		icon: CircleAlertIcon,
		title: "We could not reach Hephaestus",
		children: "Check your connection, then select Retry.",
		action: <Button size="sm">Retry</Button>,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});
