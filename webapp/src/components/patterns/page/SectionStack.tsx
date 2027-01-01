import type { ComponentProps } from "react";

import { cn } from "cn";

/**
 * A column of sections with one thin line between each two and the same room above and below each line.
 *
 * **Use it** for the sections of a record in a drawer level, and for a long settings page.
 * **Not for** cards: a card has its own border, so space them without a line.
 *
 * The line belongs to the stack, not to a section. None sits above the first child, and a section
 * that renders nothing leaves none behind.
 */
export function SectionStack({ className, ...props }: ComponentProps<"div">) {
	return (
		<div
			data-slot="section-stack"
			className={cn(
				"flex flex-col gap-8 [&>*+*]:border-t [&>*+*]:border-border [&>*+*]:pt-8",
				className,
			)}
			{...props}
		/>
	);
}
