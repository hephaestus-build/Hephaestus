import { mergeProps, renderElement } from "@ui-sdk/react/primitive";
import type { ComponentProps, MouseEventHandler, ReactNode } from "react";

import { cn } from "cn";
import { ExternalLinkIcon } from "lucide-react";
import type { ElementProps } from "@/components/ui/element-props";
import { FOCUS_RING } from "@/components/ui/focus";
import { hasText } from "@/lib/text";

const linkStyle =
	"cursor-pointer rounded-sm text-start decoration-1 underline-offset-3 hover:text-highlight hover:underline focus-visible:text-highlight focus-visible:underline";

export interface OutboundMarkProps {
	/** For a link that is a person, a logo or an icon, where the arrow would be a second picture. */
	wordsOnly?: boolean;
}

/** Use inside a custom new-tab target. InlineLink adds the icon and announcement for you. */
export function OutboundMark({ wordsOnly = false }: OutboundMarkProps) {
	return (
		<>
			{!wordsOnly && (
				// A word joiner: without it, the icon can wrap to a line of its own. Copied text omits it.
				<span className="shrink-0 whitespace-nowrap select-none" aria-hidden>
					{"\u2060"}
					<ExternalLinkIcon className="ms-0.5 inline size-3 align-baseline" />
				</span>
			)}
			<span className="sr-only"> (opens in a new tab)</span>
		</>
	);
}

export interface InlineLinkProps extends Omit<ElementProps<"a">, "href" | "onClick" | "children"> {
	/**
	 * An address makes it an `<a>`; with `onClick` instead it is a `<button>`; with neither, a
	 * `<span>` of plain text.
	 */
	href?: string;
	/** Another site: the link opens in a new tab, says so, and carries the outbound icon. */
	external?: boolean;
	/** In dense lists, reserve the arrow’s space and show it on hover or focus. Touch devices keep it. */
	revealArrowOnIntent?: boolean;
	/** Use prose inside a sentence, action for a short label with an icon, and count for linked figures. */
	tone?: "default" | "prose" | "action" | "muted" | "count" | "inherit";
	/** Inherit the surrounding type size unless the link supplies its own label. */
	size?: "xs" | "sm";
	/** Limit a long name inside a constrained row. Leave unset to wrap naturally. */
	lines?: 1 | 2;
	onClick?: MouseEventHandler<HTMLElement>;
	children?: ReactNode;
}

/**
 * **Use it** for a destination or action within text. Use 'render' for a router link.
 * **Not for** a standalone command. Use Button.
 *
 * An address creates a link. With a handler alone, this renders a button.
 * A missing destination leaves plain text. External links announce the new tab.
 */
export function InlineLink({
	href,
	external = false,
	revealArrowOnIntent = false,
	tone = "default",
	size,
	lines,
	onClick,
	className,
	children,
	render,
	...props
}: InlineLinkProps) {
	const ownProps: ComponentProps<"a"> & { type?: "button" } = {};
	let defaultTagName: "a" | "button" | "span" = "span";
	if (hasText(href)) {
		defaultTagName = "a";
		ownProps.href = href;
		if (external) {
			ownProps.target = "_blank";
			ownProps.rel = "noopener noreferrer";
		}
	} else if (onClick) {
		defaultTagName = "button";
		ownProps.type = "button";
		// Safari otherwise skips buttons in the default Tab order.
		ownProps.tabIndex = props.tabIndex ?? 0;
	}
	const interactive = defaultTagName !== "span" || render !== undefined;
	ownProps.className = cn(
		tone !== "inherit" && "text-foreground",
		size === "xs" && "text-xs",
		size === "sm" && "text-sm",
		lines === 1 && "min-w-0 truncate",
		lines === 2 && "line-clamp-2 break-words whitespace-normal",
		tone === "muted" && "font-normal text-muted-foreground",
		tone === "action" &&
			"inline-flex min-w-0 items-center gap-1.5 font-medium group-hover/link:text-highlight group-hover/link:underline",
		tone === "prose" &&
			interactive &&
			"underline decoration-muted-foreground/60 hover:decoration-current focus-visible:decoration-current",
		interactive && [linkStyle, FOCUS_RING],
		external &&
			revealArrowOnIntent &&
			"[@media(hover:hover)]:[&:not(:hover,:focus-visible)>span[aria-hidden]>svg]:opacity-0",
		tone === "count" && [
			"text-muted-foreground",
			interactive &&
				"underline decoration-border underline-offset-4 hover:decoration-current focus-visible:decoration-current",
		],
		className,
	);
	return renderElement(
		defaultTagName,
		mergeProps(props, ownProps, {
			onClick,
			children:
				ownProps.target === "_blank" ? (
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
