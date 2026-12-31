import { Suspense, useState, type ReactNode } from "react";

export interface LoadOnOpenProps {
	open: boolean;
	/** A lazy dialog. It loads on the first open and then stays, so that it can close with its motion. */
	children: ReactNode;
}

/** Keeps the code of a dialog out of the page until a reader opens it. */
export function LoadOnOpen({ open, children }: LoadOnOpenProps) {
	const [opened, setOpened] = useState(open);
	if (open && !opened) {
		setOpened(true);
	}
	return opened && <Suspense fallback={null}>{children}</Suspense>;
}
