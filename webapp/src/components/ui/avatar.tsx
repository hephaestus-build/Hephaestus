import {
	AvatarFallback as AvatarFallbackPrimitive,
	AvatarImage as AvatarImagePrimitive,
	Avatar as AvatarPrimitive,
} from "@ui-sdk/react/avatar";
import type * as React from "react";

import { cn } from "cn";
import { partClass } from "@/components/ui/part-class";
import { getInitials } from "@/lib/avatar";

/**
 * **Use it** to identify a person from a photo or initials.
 * **Not for** a project logo. Use an image with appropriate alternative text.
 *
 * Give the image and fallback the same accessible name. When the name is already alongside,
 * use PersonAvatar to hide the redundant photo and initials from assistive technology.
 *
 * [UI SDK](https://ui-sdk.dev/docs/react/components/avatar)
 */
function Avatar({
	className,
	size = "default",
	shape = "round",
	...props
}: React.ComponentProps<typeof AvatarPrimitive> & {
	/** `xl` introduces a person, such as on the About page. A list of people takes a smaller one. */
	size?: "default" | "sm" | "lg" | "xl";
	/** `square` for an organization or a workspace, so that a round picture always is a person. */
	shape?: "round" | "square";
}) {
	return (
		<AvatarPrimitive
			data-size={size}
			data-shape={shape}
			className={partClass(
				"group/avatar relative flex size-8 shrink-0 rounded-full select-none after:absolute after:inset-0 after:rounded-[inherit] after:border after:border-border after:mix-blend-darken data-[size=lg]:size-10 data-[size=xl]:size-28 data-[shape=square]:rounded-md data-[size=sm]:size-6 dark:after:mix-blend-lighten",
				className,
			)}
			{...props}
		/>
	);
}

/** Leave the initials in place for a blank URL. The SDK handles loading and failed requests. */
function AvatarImage({
	className,
	src,
	...props
}: React.ComponentProps<typeof AvatarImagePrimitive>) {
	const source = typeof src === "string" && src.trim() === "" ? undefined : src;
	if (
		props.render == null &&
		source == null &&
		(props.srcSet == null || props.srcSet.trim() === "")
	) {
		return null;
	}
	return (
		<AvatarImagePrimitive
			src={source}
			className={partClass("aspect-square size-full rounded-[inherit] object-cover", className)}
			{...props}
		/>
	);
}

/** Initials or an icon for a missing, pending or failed photo. */
function AvatarFallback({
	className,
	...props
}: React.ComponentProps<typeof AvatarFallbackPrimitive>) {
	return (
		<AvatarFallbackPrimitive
			className={partClass(
				"flex size-full items-center justify-center rounded-[inherit] bg-muted text-sm font-medium text-muted-foreground group-data-[size=sm]/avatar:text-xs group-data-[size=xl]/avatar:text-3xl",
				className,
			)}
			{...props}
		/>
	);
}

/** A decorative photo beside a name. Without a usable image, show initials from the name or login. */
function PersonAvatar({
	person,
	...props
}: Pick<React.ComponentProps<typeof Avatar>, "size" | "className" | "ref"> & {
	person: {
		avatarUrl?: string | null;
		name?: string | null;
		login?: string | null;
	};
}) {
	return (
		<Avatar {...props} aria-hidden>
			<AvatarImage src={person.avatarUrl ?? undefined} alt="" />
			<AvatarFallback>{getInitials(person.name, person.login)}</AvatarFallback>
		</Avatar>
	);
}

/** A corner mark. Describe a meaningful status in text as well. */
function AvatarBadge({ className, ...props }: React.ComponentProps<"span">) {
	return (
		<span
			data-slot="avatar-badge"
			className={cn(
				"absolute end-0 bottom-0 z-10 inline-flex items-center justify-center rounded-full bg-primary text-primary-foreground bg-blend-color ring-2 ring-background select-none",
				"group-data-[size=sm]/avatar:size-2 group-data-[size=sm]/avatar:[&>svg]:hidden",
				"group-data-[size=default]/avatar:size-2.5 group-data-[size=default]/avatar:[&>svg]:size-2",
				"group-data-[size=lg]/avatar:size-3 group-data-[size=lg]/avatar:[&>svg]:size-2",
				className,
			)}
			{...props}
		/>
	);
}

/** Overlapping photos in reading order. Give a named group a group role. */
function AvatarGroup({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="avatar-group"
			className={cn(
				"group/avatar-group flex -space-x-2 *:data-[slot=avatar]:ring-2 *:data-[slot=avatar]:ring-background",
				className,
			)}
			{...props}
		/>
	);
}

/** How many people remain after the visible photos. */
function AvatarGroupCount({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="avatar-group-count"
			className={cn(
				"relative flex h-8 min-w-8 shrink-0 items-center justify-center rounded-full bg-muted px-1 text-sm font-medium text-muted-foreground tabular-nums ring-2 ring-background group-has-data-[size=lg]/avatar-group:h-10 group-has-data-[size=lg]/avatar-group:min-w-10 group-has-data-[size=sm]/avatar-group:h-6 group-has-data-[size=sm]/avatar-group:min-w-6 group-has-data-[size=sm]/avatar-group:text-xs [&>svg]:size-4 group-has-data-[size=lg]/avatar-group:[&>svg]:size-5 group-has-data-[size=sm]/avatar-group:[&>svg]:size-3",
				className,
			)}
			{...props}
		/>
	);
}

export {
	Avatar,
	AvatarBadge,
	AvatarFallback,
	AvatarGroup,
	AvatarGroupCount,
	AvatarImage,
	PersonAvatar,
};
