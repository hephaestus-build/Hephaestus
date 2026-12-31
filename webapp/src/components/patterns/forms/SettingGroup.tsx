import { type ComponentProps, type ReactNode, type Ref, useId } from "react";

import { cn } from "cn";
import { FOCUS_RING } from "@/components/ui/focus";
import { Skeleton } from "@/components/ui/skeleton";
import { rendersContent } from "@/lib/react-node";

import { CONTROL, LINE, ROW, SettingMedia, type SettingTextProps, TEXT } from "./setting-parts";

const HEADINGS = { 2: "h2", 3: "h3", 4: "h4" } as const;

export interface SettingGroupProps extends Omit<ComponentProps<"section">, "title"> {
	title: string;
	/** The page or the tab already shows this name. Assistive technology still reads it. */
	titleHidden?: boolean;
	/** One sentence, only where the rows leave a question open. */
	description?: ReactNode;
	/** One control for the whole group, such as Add. */
	actions?: ReactNode;
	level?: keyof typeof HEADINGS;
	/** Receives focus when an action removes the control that had it. */
	headingRef?: Ref<HTMLHeadingElement>;
	/** What the reader must know before the rows, such as a failed read. */
	notice?: ReactNode;
	/** The rows are items of a list, each with `role="listitem"`. A string names the list. */
	list?: boolean | string;
	/** The rows. A line separates one from the next. */
	children?: ReactNode;
}

/**
 * **Use it** for settings that belong together: a heading and its rows, without a box around them.
 * **Not for** a form with one Save for several long fields. Use `FieldGroup`.
 */
export function SettingGroup({
	title,
	titleHidden = false,
	description,
	actions,
	level = 2,
	headingRef,
	notice,
	list = false,
	className,
	children,
	...props
}: SettingGroupProps) {
	const titleId = useId();
	const Heading = HEADINGS[level];
	const headed = !titleHidden || rendersContent(actions) || rendersContent(description);
	return (
		<section
			data-slot="setting-group"
			aria-labelledby={titleId}
			className={cn("min-w-0 scroll-mt-4", className)}
			{...props}
		>
			<div className={cn("flex items-end justify-between gap-4", headed && "pb-3")}>
				<div className="min-w-0 space-y-1">
					<Heading
						ref={headingRef}
						id={titleId}
						tabIndex={headingRef ? -1 : undefined}
						className={cn(
							"rounded-sm text-base font-semibold wrap-anywhere",
							titleHidden && "sr-only",
							FOCUS_RING,
						)}
					>
						{title}
					</Heading>
					{rendersContent(description) && (
						<div className="max-w-prose text-sm text-pretty wrap-anywhere text-muted-foreground">
							{description}
						</div>
					)}
				</div>
				{rendersContent(actions) && <div className="shrink-0">{actions}</div>}
			</div>
			{rendersContent(notice) && <div className="space-y-3 pb-3 empty:hidden">{notice}</div>}
			{rendersContent(children) && (
				<div
					role={list === false ? undefined : "list"}
					aria-label={typeof list === "string" ? list : undefined}
					className={cn("divide-y *:py-3", headed ? "border-t" : "*:first:pt-0")}
				>
					{children}
				</div>
			)}
		</section>
	);
}

// A button leaves room for its text on the narrowest phone.
const BESIDE_BUTTON = "flex-[9999_1_8rem]";

export interface SettingRowProps extends Omit<ComponentProps<"div">, "children">, SettingTextProps {
	label: ReactNode;
	/** What the reader can do: a button, or a state and a button. */
	children?: ReactNode;
}

/** A setting with an action. For one form control, use `SettingField`: it connects the label to it. */
export function SettingRow({
	media,
	label,
	badge,
	description,
	error,
	className,
	children,
	...props
}: SettingRowProps) {
	return (
		<div data-slot="setting-row" className={cn(ROW, className)} {...props}>
			<SettingMedia>{media}</SettingMedia>
			<div className={LINE}>
				<div className={cn(TEXT, BESIDE_BUTTON)}>
					<div className="flex flex-wrap items-center gap-x-2 gap-y-1 text-sm font-medium wrap-anywhere">
						{label}
						{badge}
					</div>
					{rendersContent(description) && (
						<div className="max-w-prose text-sm text-pretty wrap-anywhere text-muted-foreground">
							{description}
						</div>
					)}
					{rendersContent(error) && (
						<p role="alert" className="text-sm text-destructive">
							{error}
						</p>
					)}
				</div>
				{rendersContent(children) && <div className={CONTROL}>{children}</div>}
			</div>
		</div>
	);
}

/** Holds the place of a setting while its value loads. */
export function SettingSkeleton(
	props: Omit<SettingRowProps, "label" | "description" | "children">,
) {
	return (
		<SettingRow
			{...props}
			label={<Skeleton className="my-0.5 h-4 w-40 max-w-full" />}
			description={<Skeleton className="my-0.5 h-4 w-72 max-w-full" />}
		>
			<Skeleton className="h-5 w-9 rounded-full" />
		</SettingRow>
	);
}
