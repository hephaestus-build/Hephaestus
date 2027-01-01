import { cva, type VariantProps } from "class-variance-authority";
import { ChevronRight } from "lucide-react";
import { type ComponentProps, type ReactElement, type ReactNode, type Ref, useId } from "react";

import { cn } from "cn";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { FOCUS_RING } from "@/components/ui/focus";
import { rendersContent } from "@/lib/react-node";

import { useSectionOpen } from "./section-folds";

/** The section title classes, for a heading that names a group without being a region of its own. */
export const sectionTitleVariants = cva("text-foreground", {
	variants: {
		size: {
			/** A subsection inside a panel or a page region. */
			sm: "text-sm font-medium",
			/** A quiet label over a group of related facts. */
			label: "text-sm font-semibold text-muted-foreground",
			/** A section of an admin page, one step below the page title. */
			md: "text-lg font-semibold tracking-tight",
			/** A major section on a long page. */
			lg: "text-xl type-display",
		},
	},
	defaultVariants: { size: "md" },
});

interface SectionOwnProps
	extends Omit<ComponentProps<"section">, "title">, VariantProps<typeof sectionTitleVariants> {
	title: ReactNode;
	description?: ReactNode;
	/** Return focus here when an action removes the control that had focus. */
	headingRef?: Ref<HTMLHeadingElement>;
	/** An (i) beside the title, outside the heading, for what the section is for (an `InfoTip`). */
	info?: ReactNode;
	actions?: ReactElement | undefined;
	/** `h3` when the section sits inside another one, `h4` one step further, so the outline stays truthful. */
	level?: 2 | 3 | 4;
	/**
	 * Base for `${id}-title` and `${id}-description`, for a nested control that has to be named or
	 * described by them — a `role="radiogroup"` is not named by an enclosing heading.
	 */
	id?: string;
	/**
	 * Lets the reader fold the section away: the heading becomes a button and the choice is kept in
	 * this browser under this key, one per page and section ("practice-reviews-overview:queue").
	 * Only for admin pages and for guidance such as Get started; a developer's practice surface never
	 * hides its feedback.
	 */
	foldKey?: string;
}

/** One owner of a fold: this browser's record under `foldKey`, or the caller's state under `fold`. */
export type SectionProps = SectionOwnProps &
	(
		| { fold?: never }
		| {
				foldKey?: never;
				/**
				 * Folds the section from the caller's state, for a page that changes what it shows while
				 * the section is folded. The caller keeps the choice, such as with `useSectionOpen`.
				 */
				fold: { open: boolean; onOpenChange: (open: boolean) => void };
		  }
	);

const HEADINGS = { 2: "h2", 3: "h3", 4: "h4" } as const;

/**
 * A heading with its description, its actions and its content, as one named region.
 *
 * **Use it** for each part of a page or a panel that has a title. Choose `size` by the weight of the
 * title and `level` by the outline: a nested section takes the next level.
 * **Not for** the title of the page: use `PageHeader`. Not for rows of settings: use `SettingGroup`.
 *
 * With `foldKey` or `fold`, the heading is a button that shows or hides the content. A developer's
 * practice page never folds its feedback away.
 */
export function Section({
	title,
	headingRef,
	description,
	info,
	actions,
	level = 2,
	size,
	className,
	id,
	foldKey,
	fold,
	children,
	...props
}: SectionProps) {
	// A rich description can include a popover with a heading and paragraphs of its own.
	const Description = typeof description === "string" ? "p" : "div";
	const generatedId = useId();
	const base = id ?? generatedId;
	const Heading = HEADINGS[level];
	const stored = useSectionOpen(fold === undefined ? foldKey : undefined);
	const [open, setOpen] = fold === undefined ? stored : [fold.open, fold.onOpenChange];
	const fixed = foldKey === undefined && fold === undefined;

	const section = (
		<section
			id={id}
			aria-labelledby={`${base}-title`}
			className={cn(size === "label" ? "space-y-2" : "space-y-3", className)}
			{...props}
		>
			<div className="flex flex-wrap items-start justify-between gap-x-4 gap-y-2">
				<div className="min-w-0 space-y-1">
					<div className="flex items-center gap-1">
						<Heading
							ref={headingRef}
							data-slot={size === "label" ? "section-label" : undefined}
							tabIndex={headingRef ? -1 : undefined}
							id={`${base}-title`}
							className={cn(
								sectionTitleVariants({ size }),
								"min-w-0 wrap-anywhere",
								"rounded-sm focus:ring-2 focus:ring-ring focus:ring-offset-2 focus:outline-hidden",
							)}
						>
							{fixed ? (
								title
							) : (
								<CollapsibleTrigger
									className={cn(
										"group/fold inline-flex max-w-full items-center gap-1.5 rounded-sm text-start",
										FOCUS_RING,
									)}
								>
									{title}
									<ChevronRight
										aria-hidden
										className="size-4 shrink-0 text-muted-foreground group-data-open/fold:rotate-90 motion-safe:transition-transform motion-safe:duration-150 motion-safe:ease-out rtl:rotate-180 rtl:group-data-open/fold:rotate-90"
									/>
								</CollapsibleTrigger>
							)}
						</Heading>
						{info}
					</div>
					{rendersContent(description) && (
						<Description
							id={`${base}-description`}
							className="max-w-2xl text-sm text-pretty wrap-anywhere text-muted-foreground"
						>
							{description}
						</Description>
					)}
				</div>
				{actions}
			</div>
			{fixed ? (
				children
			) : (
				<CollapsibleContent keepMounted className="space-y-3">
					{children}
				</CollapsibleContent>
			)}
		</section>
	);
	return fixed ? section : <Collapsible open={open} onOpenChange={setOpen} render={section} />;
}
