import { Separator as SeparatorPrimitive } from "@ui-sdk/react/separator";
import type { ComponentProps } from "react";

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

export { Separator };
