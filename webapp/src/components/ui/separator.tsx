import { Separator as SeparatorPrimitive } from "@ui-sdk/react/separator";
import type { ComponentProps } from "react";

import { cn } from "cn";

function Separator({
	className,
	orientation = "horizontal",
	...props
}: Omit<ComponentProps<typeof SeparatorPrimitive>, "className"> & { className?: string }) {
	return (
		<SeparatorPrimitive
			orientation={orientation}
			className={cn(
				"shrink-0 bg-border data-[orientation=horizontal]:h-px data-[orientation=horizontal]:w-full data-[orientation=vertical]:w-px data-[orientation=vertical]:self-stretch",
				className,
			)}
			{...props}
		/>
	);
}

export { Separator };
