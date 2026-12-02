import { mergeProps, renderElement } from "@ui-sdk/react/primitive";
import type { ComponentProps, ReactNode } from "react";

import { cn } from "cn";
import { INLINE_LINK_CLASS, OutboundMark } from "@/components/common/outbound-link";
import type { ElementProps } from "@/components/ui/element-props";
import { hasText } from "@/lib/text";

export interface InlineLinkProps extends Omit<ElementProps<"a">, "href" | "onClick" | "children"> {
	/**
	 * An address makes it an `<a>`; with `onClick` instead it is a `<button>`; with neither, a
	 * `<span>` of plain text.
	 */
	href?: string;
	/** Another site: the link opens in a new tab, says so, and carries the outbound icon. */
	external?: boolean;
	/** `count`: a figure that opens the rows it counts, underlined at rest (§ Practice surfaces palette). */
	tone?: "default" | "count";
	onClick?: () => void;
	children: ReactNode;
}

/**
 * A link inside running text — a practice name, a work reference, a crumb in a level's path —
 * drawn to the practice surfaces' link rule (`webapp/DESIGN.md` § Practice surfaces palette), so a
 * name that opens a level and one that opens the provider's page look alike. A reference with
 * nowhere to go is a word, and a word that answers no press gets no hover. Rendered through
 * UI SDK's `renderElement`, so it can stand in a `render=` slot such as a tooltip trigger's.
 */
export function InlineLink({
	href,
	external = false,
	tone = "default",
	onClick,
	className,
	children,
	render,
	...props
}: InlineLinkProps) {
	const defaultTagName = tagNameFor(href, onClick);
	// A `render=` slot is a control of its own (a router link, say), so it takes the hover and ring
	// too.
	const interactive = defaultTagName !== "span" || render !== undefined;
	// Only a real address opens elsewhere; a reference with no address is a word, icon and all.
	const outbound = hasText(href) && external;
	const ownProps: ComponentProps<"a"> & { type?: "button" } = {
		className: cn(
			"text-foreground",
			interactive && INLINE_LINK_CLASS,
			tone === "count" && [
				"text-muted-foreground",
				interactive &&
					"underline decoration-border underline-offset-4 hover:decoration-current focus-visible:decoration-current",
			],
			className,
		),
	};
	if (hasText(href)) {
		ownProps.href = href;
		if (outbound) {
			ownProps.target = "_blank";
			ownProps.rel = "noopener noreferrer";
		}
	} else if (onClick) {
		ownProps.type = "button";
		ownProps.onClick = onClick;
	}
	return renderElement(
		defaultTagName,
		mergeProps(ownProps, props, {
			children: outbound ? (
				<>
					{children}
					<OutboundMark />
				</>
			) : (
				children
			),
		}),
		render,
	);
}

/** An address makes it a link and a handler a button; with neither it is a word. */
function tagNameFor(
	href: string | undefined,
	onClick: InlineLinkProps["onClick"],
): "a" | "button" | "span" {
	if (hasText(href)) {
		return "a";
	}
	return onClick ? "button" : "span";
}
