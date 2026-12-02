import { fn } from "storybook/test";
import preview from "#.storybook/preview";

import { EmailUnsubscribePage } from "./EmailUnsubscribePage";

const meta = preview.meta({
	component: EmailUnsubscribePage,
	tags: ["autodocs"],
	parameters: { layout: "fullscreen" },
	args: { state: { status: "confirm", onConfirm: fn() } },
});

export const Default = meta.story();
export const Pending = meta.story({ args: { state: { status: "pending", onConfirm: fn() } } });
export const Complete = meta.story({ args: { state: { status: "complete" } } });
export const Error = meta.story({ args: { state: { status: "error", onConfirm: fn() } } });
export const IncompleteLink = meta.story({ args: { state: { status: "invalid" } } });
export const NarrowDark = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
