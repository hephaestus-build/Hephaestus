import type { ComponentProps } from "react";

import { cn } from "cn";

export const PAGE_GUTTERS = "px-4 sm:px-6 xl:px-8";

/** Align a notice above the route with the page below it. */
export function PageNotice({ children }: Pick<ComponentProps<"div">, "children">) {
	return (
		<div data-slot="page-notice" className={cn("pt-3", PAGE_GUTTERS)}>
			<div className="mx-auto max-w-6xl">{children}</div>
		</div>
	);
}

/** Apply the outer inset once, at the route boundary. */
export function StandardPageSurface({ className, ...props }: ComponentProps<"div">) {
	return (
		<div
			data-slot="page-surface"
			className={cn(
				"@container/surface flex w-full min-w-0 flex-col pt-2 pb-10 md:pt-6 xl:pt-8",
				PAGE_GUTTERS,
				className,
			)}
			{...props}
		/>
	);
}
