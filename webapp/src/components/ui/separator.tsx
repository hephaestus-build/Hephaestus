import { Separator as SeparatorPrimitive } from "@ui-sdk/react/separator";
import type { ComponentProps } from "react";

import { cn } from "cn";
import { partClass } from "@/components/ui/part-class";

/**
 * **Use it** to mark the boundary between two groups of related content.
 * **Not for** space alone. Use a layout gap.
 *
 * Use `decorative` when the surrounding structure already conveys the boundary.
 * A vertical separator stretches to the height of its row.
 *
 * [UI SDK](https://ui-sdk.dev/docs/react/components/separator)
 */
function Separator({
	className,
	orientation = "horizontal",
	...props
}: ComponentProps<typeof SeparatorPrimitive>) {
	return (
		<SeparatorPrimitive
			orientation={orientation}
			className={partClass(
				"shrink-0 bg-border data-[orientation=horizontal]:h-px data-[orientation=horizontal]:w-full data-[orientation=vertical]:w-px data-[orientation=vertical]:self-stretch",
				className,
			)}
			{...props}
		/>
	);
}

/** A decorative dot between short facts. Use inline spacing only in running text. */
function DotSeparator({
	inline = false,
	muted = false,
	className,
}: {
	inline?: boolean;
	/** Use a quieter mark when the surrounding text has strong contrast. */
	muted?: boolean;
	className?: string;
}) {
	return (
		<span
			aria-hidden="true"
			data-dot-separator
			className={cn(
				"inline-block size-0.5 shrink-0 rounded-full bg-current align-middle",
				inline && "mx-[0.35em]",
				muted && "text-muted-foreground",
				className,
			)}
		>
			{/* Keep the separator in copied text. */}
			<span className="sr-only">{" · "}</span>
		</span>
	);
}

export { Separator, DotSeparator };
