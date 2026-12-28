import type { ComponentProps } from "react";

import { cn } from "cn";

const widths = {
	standard: "max-w-6xl",
	focused: "max-w-4xl",
	reading: "max-w-3xl",
	narrow: "max-w-xl",
};

export interface PageLayoutProps extends ComponentProps<"div"> {
	/** Use standard for data, focused for editors, reading for prose and narrow for a single decision. */
	width?: keyof typeof widths;
}

/** Keep the same width through loading, errors and results. The route supplies the outer inset. */
export function PageLayout({ width = "standard", className, ...props }: PageLayoutProps) {
	return (
		<div
			data-slot="page"
			className={cn(
				"mx-auto flex w-full min-w-0 flex-col gap-6 @3xl/surface:gap-8",
				widths[width],
				className,
			)}
			{...props}
		/>
	);
}
