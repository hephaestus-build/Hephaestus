import { fn } from "storybook/test";
import preview from "#.storybook/preview";

import { HOME_BACK_PARENT, PageBack } from "@/components/layout/PageBack";

import { EmailUnsubscribePage } from "./EmailUnsubscribePage";

const meta = preview.meta({
	component: EmailUnsubscribePage,
	tags: ["autodocs"],
	parameters: { layout: "fullscreen" },
	args: {
		back: <PageBack parent={HOME_BACK_PARENT} />,
		state: { status: "confirm", onConfirm: fn() },
	},
	argTypes: { back: { control: false } },
});

export const Default = meta.story();
export const Pending = meta.story({ args: { state: { status: "pending", onConfirm: fn() } } });
export const Complete = meta.story({ args: { state: { status: "complete" } } });
export const Error = meta.story({ args: { state: { status: "error", onConfirm: fn() } } });
export const IncompleteLink = meta.story({ args: { state: { status: "invalid" } } });
export const NarrowDark = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
