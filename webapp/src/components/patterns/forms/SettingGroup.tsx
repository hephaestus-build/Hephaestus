import { type ComponentProps, type ReactNode, type Ref, useId } from "react";

import { cn } from "cn";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { FOCUS_RING } from "@/components/ui/focus";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import { rendersContent } from "@/lib/react-node";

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

// The text takes the free space of a shared line. A control that does not fit beside it moves below
// and takes that line for itself, so it starts at the edge of the text and a field fills the row.
const ROW = "flex min-w-0 scroll-mt-4 flex-row items-start gap-4";
const LINE = "flex min-h-9 min-w-0 flex-1 flex-wrap items-center gap-x-4 gap-y-2.5";
const TEXT = "min-w-0 space-y-0.5";
// A button leaves room for its text on the narrowest phone. A field needs the width itself.
const BESIDE_BUTTON = "flex-[9999_1_8rem]";
const BESIDE_FIELD = "flex-[9999_1_12rem]";
const CONTROL = "flex max-w-full min-w-0 flex-auto flex-wrap items-center gap-2 text-sm";
const FIELD_CONTROL =
	"[&>:first-child:not([role=switch],[role=checkbox],[role=radiogroup])]:w-56 [&>:first-child:not([role=switch],[role=checkbox],[role=radiogroup])]:min-w-0 [&>:first-child:not([role=switch],[role=checkbox],[role=radiogroup])]:flex-auto";

interface SettingTextProps {
	/** A provider mark or an icon. It repeats the label, so assistive technology does not read it. */
	media?: ReactNode;
	/** Beside the label, such as "This device". */
	badge?: ReactNode;
	/** One line, only where the label is not enough. It can hold a link or a time. */
	description?: ReactNode;
	/** Why the last change did not save. */
	error?: ReactNode;
}

function SettingMedia({ children }: { children: ReactNode }) {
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

export interface SettingFieldProps
	extends Omit<ComponentProps<typeof Field>, "children" | "orientation">, SettingTextProps {
	label: string;
	/** One control, such as `Input` or `SelectTrigger`, and the button that saves it. */
	children: ReactNode;
}

/** A setting with one form control. The label names it, and the description and the error describe it. */
export function SettingField({
	media,
	label,
	badge,
	description,
	error,
	className,
	children,
	...props
}: SettingFieldProps) {
	const failed = rendersContent(error);
	return (
		<Field
			orientation="horizontal"
			invalid={failed ? true : undefined}
			invalidTint="error"
			className={cn(ROW, className)}
			{...props}
		>
			<SettingMedia>{media}</SettingMedia>
			<div className={LINE}>
				<div className={cn(TEXT, BESIDE_FIELD)}>
					<div className="flex flex-wrap items-center gap-x-2 gap-y-1">
						<FieldLabel className="leading-5">{label}</FieldLabel>
						{badge}
					</div>
					{rendersContent(description) && (
						<FieldDescription render={<div />} className="mt-0! max-w-prose leading-5 text-pretty">
							{description}
						</FieldDescription>
					)}
					{failed && (
						<FieldError match role="alert">
							{error}
						</FieldError>
					)}
				</div>
				<div className={cn(CONTROL, FIELD_CONTROL)}>{children}</div>
			</div>
		</Field>
	);
}

export interface SettingSwitchProps
	extends
		Omit<SettingFieldProps, "children" | "onChange">,
		Pick<ComponentProps<typeof Switch>, "aria-describedby" | "readOnly"> {
	/** The saved value. */
	checked: boolean;
	/** Asks for the change. The switch moves when the saved value does. */
	onChange: (next: boolean) => void;
	/** The change is on its way. The switch keeps its focus. */
	pending?: boolean;
	/** The saved value is not known yet. */
	loading?: boolean;
	/** Tells an assistant in the browser what the switch does, before it asks the person. */
	"data-agent-confirm"?: string;
	/** A choice that only the person makes (ADR 0170 decision 4). */
	"data-agent-hidden"?: boolean;
}

/** A setting that is on or off. */
export function SettingSwitch({
	checked,
	onChange,
	pending = false,
	loading = false,
	disabled = false,
	readOnly,
	"aria-label": label,
	"aria-describedby": describedBy,
	"data-agent-confirm": agentConfirm,
	"data-agent-hidden": agentHidden,
	...props
}: SettingSwitchProps) {
	return (
		<SettingField disabled={disabled} {...props}>
			<Switch
				aria-label={label}
				aria-describedby={describedBy}
				data-agent-confirm={agentConfirm}
				data-agent-hidden={agentHidden}
				checked={checked}
				onCheckedChange={(next, details) => {
					details.cancel();
					onChange(next);
				}}
				disabled={disabled || loading}
				readOnly={readOnly}
				pending={pending}
				aria-busy={loading || pending}
			/>
		</SettingField>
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
