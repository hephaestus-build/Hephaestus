import type { ReactNode } from "react";

import type { CopyWorkActionProps } from "@/areas/context/queries/CopyWorkAction";

import { Stateful } from "./stateful";

/** The copy dialog with its open state held, as a route holds it. Each change still reaches `onOpenChange`. */
export function HeldCopy({
	copy,
	children,
}: {
	copy: CopyWorkActionProps;
	children: (copy: CopyWorkActionProps) => ReactNode;
}) {
	return (
		<Stateful initial={copy.open}>
			{(open, setOpen) => (
				<>
					{children({
						...copy,
						open,
						onOpenChange: (next) => {
							setOpen(next);
							copy.onOpenChange(next);
						},
					})}
				</>
			)}
		</Stateful>
	);
}
