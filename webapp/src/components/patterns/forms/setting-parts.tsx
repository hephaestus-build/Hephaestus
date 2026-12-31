import type { ReactNode } from "react";

import { rendersContent } from "@/lib/react-node";

// The text takes the free space of a shared line. A control that does not fit beside it moves below
// and takes that line for itself, so it starts at the edge of the text and a field fills the row.
export const ROW = "flex min-w-0 scroll-mt-4 flex-row items-start gap-4";
export const LINE = "flex min-h-9 min-w-0 flex-1 flex-wrap items-center gap-x-4 gap-y-2.5";
export const TEXT = "min-w-0 space-y-0.5";
export const CONTROL = "flex max-w-full min-w-0 flex-auto flex-wrap items-center gap-2 text-sm";

export interface SettingTextProps {
	/** A provider mark or an icon. It repeats the label, so assistive technology does not read it. */
	media?: ReactNode;
	/** Beside the label, such as "This device". */
	badge?: ReactNode;
	/** One line, only where the label is not enough. It can hold a link or a time. */
	description?: ReactNode;
	/** Why the last change did not save. */
	error?: ReactNode;
}

export function SettingMedia({ children }: { children: ReactNode }) {
	return (
		rendersContent(children) && (
			<span
				aria-hidden
				className="flex min-h-9 shrink-0 items-center text-muted-foreground [&_svg]:size-5"
			>
				{children}
			</span>
		)
	);
}
