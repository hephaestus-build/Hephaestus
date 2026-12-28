import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { storyAvatar } from "@/stories/people-story-data";

import { PeopleLink } from "./PeopleLink";

const meta = preview.meta({
	component: PeopleLink,
	parameters: { layout: "centered" },
});

export const Person = meta.story({
	args: {
		subject: { kind: "person", name: "Alex Rivera", avatarUrl: storyAvatar(1) },
		render: <a href="/w/orbit/people/1" />,
	},
	play: async ({ canvas, userEvent }) => {
		const link = canvas.getByRole("link", { name: "Alex Rivera" });
		await userEvent.tab();
		await expect(link).toHaveFocus();
		await expect(link).toHaveAttribute("href", "/w/orbit/people/1");
	},
});

export const WithoutPhoto = meta.story({
	args: {
		subject: { kind: "person", name: "Theo Marsh" },
		render: <a href="/w/orbit/people/2" />,
	},
});

export const Team = meta.story({
	args: {
		subject: { kind: "team", name: "Telemetry" },
		render: <a href="/w/orbit/teams/1" />,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Telemetry" })).toHaveAttribute(
			"href",
			"/w/orbit/teams/1",
		);
	},
});
