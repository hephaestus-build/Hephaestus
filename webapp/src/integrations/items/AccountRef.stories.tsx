import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { AccountRef } from "./AccountRef";

const meta = preview.meta({
	component: AccountRef,
	args: { name: "Maya Chen", provider: "GITHUB", login: "mchen" },
});
export const Person = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Maya Chen")).toBeVisible();
		await expect(canvas.getByText("@mchen")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
export const Group = meta.story({
	args: {
		kind: "group",
		name: "harbor/tools",
		login: undefined,
		provider: "GITLAB",
		host: "code.example.org",
	},
});
export const Channel = meta.story({
	args: { kind: "channel", provider: "SLACK", name: "engineering", login: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("#engineering")).toBeVisible();
	},
});
export const WithoutProvider = meta.story({
	args: { provider: undefined, name: "mchen" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("mchen")).toBeVisible();
		await expect(canvas.queryByText("@mchen")).toBeNull();
	},
});
