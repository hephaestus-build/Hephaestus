import type { ComponentProps } from "react";

import { cn } from "cn";

const widths = {
	standard: "max-w-6xl",
	focused: "max-w-4xl",
	reading: "max-w-3xl",
	narrow: "max-w-xl",
	/** The narrow column, and room beside it for the contents and the facts of a long text. */
	document: "max-w-xl @5xl/surface:max-w-5xl",
	/** `SettingsSections`: its links and a reading column. */
	sections: "max-w-5xl",
};

export interface PageLayoutProps extends ComponentProps<"div"> {
	/**
	 * Use standard for data, focused for editors, reading for prose with controls and narrow for a single
	 * decision or a short document. Use document for a long text with its contents and facts beside it,
	 * and sections for a page of `SettingsSections`.
	 */
	width?: keyof typeof widths;
}

/**
 * The column that a page stands in: one block in the middle of the area beside the sidebar, with title
 * and content on the same left edge.
 *
 * **Use it** as the root of every page under the standard route. Choose `width` by the task.
 * **Not for** the outer margins: the route supplies them once with `StandardPageSurface`.
 *
 * Keep the same width while the page loads, after a failed request and after a retry, so nothing moves.
 */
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
