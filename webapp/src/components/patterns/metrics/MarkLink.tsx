import { renderElement } from "@ui-sdk/react/primitive";
import type { CSSProperties, ReactElement, ReactNode } from "react";

export interface MarkLinkProps {
	/** The page's link for this mark. Without one the mark is plain. */
	link: ReactElement | undefined;
	/** What the mark stands for, in words: its accessible name and its pointer hint. */
	label: string;
	className?: string;
	/** Where the picture puts the mark. */
	style?: CSSProperties;
	children?: ReactNode;
}

/**
 * One pressable mark of a picture: a dot, a cell, a segment. The picture draws it and the page
 * says where it leads, so a part of the metrics library never knows a route or a drawer.
 * The keyboard does not stop on it: a picture has many marks, and rows of text give the same places.
 */
export function MarkLink({ link, label, className, style, children }: MarkLinkProps) {
	if (link === undefined) {
		return (
			<span className={className} style={style} title={label}>
				{children}
			</span>
		);
	}
	return renderElement(
		"a",
		{ className, style, children, title: label, "aria-label": label, tabIndex: -1 },
		link,
	);
}
