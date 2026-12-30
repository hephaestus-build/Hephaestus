import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { SiteAccessList } from "~/components/options/SiteAccessList";
import { expectNoHorizontalOverflow } from "~/stories/reflow";
import { site } from "~/testing/references";

const meta = preview.meta({
	component: SiteAccessList,
	tags: ["autodocs"],
	args: {
		state: {
			status: "ready",
			entries: [
				{
					origin: "https://github.com",
					sources: [
						{
							reference: site("GITHUB", "github.com"),
							workspaces: ["Octo team", "Research pilot"],
						},
					],
					granted: true,
				},
				{
					origin: "https://gitlab.lrz.de",
					sources: [
						{
							reference: site("GITLAB", "gitlab.lrz.de"),
							workspaces: ["Intro Course 2026", "Research pilot"],
						},
					],
					granted: false,
				},
			],
		},
		webAppOrigin: "https://hephaestus.example.test",
		onGrant: fn(),
		onRevoke: fn(),
	},
});

export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Allow on https://gitlab.lrz.de" }));
		await expect(args.onGrant).toHaveBeenCalledWith("https://gitlab.lrz.de");
		await userEvent.click(
			canvas.getByRole("button", { name: "Remove access to https://github.com" }),
		);
		await expect(args.onRevoke).toHaveBeenCalledWith("https://github.com");
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", entries: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No sites to allow yet" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Open Hephaestus/u })).toHaveAttribute(
			"href",
			"https://hephaestus.example.test",
		);
	},
});

export const Granting = meta.story({
	args: { activity: { origin: "https://gitlab.lrz.de", status: "pending" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Allow on https://gitlab.lrz.de" }),
		).toBeDisabled();
		await expect(
			canvas.getByRole("button", { name: "Remove access to https://github.com" }),
		).toBeEnabled();
	},
});

export const PermissionDenied = meta.story({
	args: { activity: { origin: "https://gitlab.lrz.de", status: "denied" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(/Chrome did not allow access/u);
		await expect(
			canvas.getByRole("button", { name: "Allow on https://gitlab.lrz.de" }),
		).toBeEnabled();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const Failed = meta.story({
	args: { state: { status: "error", message: "Sign in to Hephaestus again.", onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "We could not load sites" })).toBeVisible();
	},
});

export const Narrow = meta.story({
	parameters: { reflow: true },
	args: {
		state: {
			status: "ready",
			entries: [
				{
					origin: "https://gitlab.department-of-informatics.example-university.de:8443",
					sources: [
						{
							reference: site(
								"GITLAB",
								"gitlab.department-of-informatics.example-university.de:8443",
							),
							workspaces: ["Software Engineering Practical Course 2026", "Research pilot"],
						},
					],
					granted: false,
				},
			],
		},
	},
	play: async ({ canvasElement, canvas, userEvent, args }) => {
		await expectNoHorizontalOverflow(canvasElement);
		await expect(
			canvas.getByText("gitlab.department-of-informatics.example-university.de:8443"),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Allow on .*:8443/u }));
		await expect(args.onGrant).toHaveBeenCalledWith(
			"https://gitlab.department-of-informatics.example-university.de:8443",
		);
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		await expect(document.documentElement).toHaveClass("dark");
		await expect(canvas.getByText("Allowed")).toBeVisible();
	},
});
