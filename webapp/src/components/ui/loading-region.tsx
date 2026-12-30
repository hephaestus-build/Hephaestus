import { useEffect, useRef, type ReactNode } from "react";

interface LoadingRegionProps {
	/** What the user is waiting for, such as “Loading documents…”. */
	label: string;
	/** Decorative placeholders only. */
	children: ReactNode;
	/** Keep a named section available to assistive technology while it loads. */
	role?: "region" | "group";
}

/**
 * **Use it** to announce a first load once for a group of skeletons.
 * **Not for** a refresh. Keep the existing results and mark their region busy.
 */
export function LoadingRegion({ label, children, role }: LoadingRegionProps) {
	const status = useRef<HTMLSpanElement>(null);
	// A live region must exist before its text changes. A busy ancestor can hold the announcement.
	useEffect(() => {
		const frame = requestAnimationFrame(() => {
			if (status.current) {
				status.current.textContent = label;
			}
		});
		return () => cancelAnimationFrame(frame);
	}, [label]);
	const shapes = (
		<div className="contents" aria-hidden="true" aria-busy={role ? undefined : true}>
			{children}
		</div>
	);
	return (
		<>
			<span ref={status} role="status" className="sr-only" />
			{role ? (
				<div role={role} aria-label={label} aria-busy="true">
					{shapes}
				</div>
			) : (
				shapes
			)}
		</>
	);
}
