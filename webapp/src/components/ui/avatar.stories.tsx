import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import alicePhoto from "@/assets/alice_developer.jpg";
import bobPhoto from "@/assets/bob_builder.jpg";
import {
	AvatarBadge,
	AvatarGroup,
	AvatarGroupCount,
	Avatar,
	AvatarFallback,
	AvatarImage,
	PersonAvatar,
} from "@/components/ui/avatar";
import { expectNoPageOverflow } from "@/stories/reflow";

const initials = (
	<AvatarFallback role="img" aria-label="Alice Developer">
		<span aria-hidden>AD</span>
	</AvatarFallback>
);

const meta = preview.meta({
	component: Avatar,
	subcomponents: {
		AvatarBadge,
		AvatarFallback,
		AvatarGroup,
		AvatarGroupCount,
		AvatarImage,
		PersonAvatar,
	},
	parameters: { layout: "centered" },
	globals: { viewport: { value: "reflow" } },
	argTypes: { size: { control: "inline-radio", options: ["sm", "default", "lg", "xl"] } },
	args: {
		size: "default",
		children: (
			<>
				<AvatarImage src={alicePhoto} alt="Alice Developer" />
				{initials}
			</>
		),
	},
});

export const NamedPhoto = meta.story({
	play: async ({ canvas }) => {
		await waitFor(async () => {
			const photo = canvas.getByAltText("Alice Developer");
			await expect(photo).toHaveAttribute("data-loading-status", "loaded");
			await expect(canvas.getByRole("img", { name: "Alice Developer" })).toBe(photo);
		});
		await expect(canvas.queryByText("AD")).toBeNull();
		await expectNoPageOverflow();
	},
});

// A lazy image without a box stays pending in Chromium unless the browser already has
// the photo in its cache. Give this example its own URL, separate from the member lists.
export const LoadingPhoto = meta.story({
	args: {
		children: (
			<>
				<AvatarImage
					src={`${bobPhoto}?example=pending`}
					alt="Bob Builder"
					loading="lazy"
					className="hidden"
				/>
				<AvatarFallback role="img" aria-label="Bob Builder">
					<span aria-hidden>BB</span>
				</AvatarFallback>
			</>
		),
	},
	play: async ({ canvas }) => {
		const fallback = canvas.getByRole("img", { name: "Bob Builder" });
		await expect(fallback).toHaveAttribute("data-loading-status", "loading");
		await expect(fallback).toHaveTextContent("BB");
		await expect(fallback).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const FailedPhoto = meta.story({
	args: {
		children: (
			<>
				<AvatarImage src="data:image/png;base64,AAAA" alt="Alice Developer" />
				{initials}
			</>
		),
	},
	play: async ({ canvas }) => {
		const fallback = canvas.getByRole("img", { name: "Alice Developer" });
		await waitFor(async () => expect(fallback).toHaveAttribute("data-loading-status", "error"));
		await expect(fallback).toHaveTextContent("AD");
		await expect(fallback).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const NoPhoto = meta.story({
	args: {
		children: (
			<>
				<AvatarImage src="" alt="Alice Developer" />
				{initials}
			</>
		),
	},
	play: async ({ canvas }) => {
		const fallback = canvas.getByRole("img", { name: "Alice Developer" });
		await expect(fallback.parentElement?.querySelector("img")).toBeNull();
		await expect(fallback).toHaveAttribute("data-loading-status", "idle");
		await expect(fallback).toHaveTextContent("AD");
		await expect(fallback).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const DecorativePhoto = meta.story({
	args: {
		children: (
			<>
				<AvatarImage render={<img src={alicePhoto} alt="" />} />
				<AvatarFallback aria-hidden>AD</AvatarFallback>
			</>
		),
	},
	render: (args) => (
		<div className="flex items-center gap-2">
			<Avatar {...args} />
			<span>Alice Developer</span>
		</div>
	),
	play: async ({ canvas }) => {
		const photo = canvas.getByAltText("");
		await waitFor(async () => expect(photo).toHaveAttribute("data-loading-status", "loaded"));
		await expect(photo).toBeVisible();
		await expect(canvas.queryByRole("img")).toBeNull();
		await expect(canvas.getByText("Alice Developer")).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** The visible name carries the identity even when a photo fails to load. */
export const BesideName = meta.story({
	render: ({ size }) => (
		<div className="flex items-center gap-2">
			<PersonAvatar person={{ login: "alice-developer" }} size={size} />
			<span>alice-developer</span>
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("AD")).toBeVisible();
		await expect(canvas.getByText("AD").closest("[aria-hidden]")).toHaveAttribute(
			"aria-hidden",
			"true",
		);
		await expect(canvas.getByText("alice-developer")).toBeVisible();
	},
});

export const DarkMode = meta.story({
	...NoPhoto.input,
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
