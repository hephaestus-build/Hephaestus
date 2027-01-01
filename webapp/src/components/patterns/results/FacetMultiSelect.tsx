import type { ChangeDetails } from "@ui-sdk/core";
import { type LucideIcon, PlusCircleIcon } from "lucide-react";
import type { ReactNode } from "react";

import { cn } from "cn";
import type { Glyph } from "@/components/patterns/status/status-def";
import { Badge } from "@/components/ui/badge";
import { Select, SelectContent, SelectItem, SelectTrigger } from "@/components/ui/select";
import {
	SelectClear,
	SelectEmpty,
	SelectInput,
	SelectList,
	SelectStatus,
} from "@/components/ui/select-search";
import { Separator } from "@/components/ui/separator";
import { hasText } from "@/lib/text";

export interface FacetOption<TValue extends string | number = string> {
	value: TValue;
	label: string;
	/** Noninteractive display of the label. Keep the text for search. */
	content?: ReactNode;
	description?: string;
	descriptionContent?: ReactNode;
	/**
	 * The same icon the value's badge carries elsewhere, so a filter reads as the thing it filters.
	 * Options built from a status registry get this for free; see `statusFacetOptions`.
	 */
	icon?: LucideIcon | Glyph;
	/** Tone for `icon`, matching its badge variant. */
	iconClassName?: string;
}

export interface FacetMultiSelectProps<TValue extends string | number> {
	title: string;
	options: FacetOption<TValue>[];
	selected: readonly TValue[];
	/** `details` is UI SDK's: its `reason` and `source` say how the change came, and `cancel()` refuses it. */
	onChange: (values: TValue[], details: ChangeDetails) => void;
	variant?: "toolbar" | "field";
	/** The height of the trigger. Use `sm` in a bar whose other controls are small. */
	size?: "sm" | "default";
	id?: string;
	disabled?: boolean;
	className?: string;
	emptyLabel?: string;
	/** Whether the options are there. Without it, they are. */
	status?: FacetStatus;
	/** The server searches the options. Without it, the list searches the ones that it has. */
	search?: {
		query: string;
		onQueryChange: (query: string) => void;
		/** What the server found. A chosen option that is not in it hides while the reader searches. */
		found: readonly TValue[];
		/** The next options, asked for at the end of the list. */
		onLoadMore?: () => void;
	};
	/** Called as the list opens, for options that load only then. */
	onOpen?: () => void;
	/** What a chosen value is called that no option names. It stays in the list, so the reader can remove it. */
	unknownLabel?: string;
}

/** `failure` says in one sentence what could not load. */
export type FacetStatus = { status: "ready" | "loading" } | { status: "error"; failure: string };

export function toFacetOptions<TValue extends string>(
	labels: Record<TValue, string>,
): FacetOption<TValue>[] {
	const options: FacetOption<TValue>[] = [];
	for (const value in labels) {
		if (Object.hasOwn(labels, value)) {
			options.push({ value, label: labels[value] });
		}
	}
	return options;
}

const MAX_INLINE_CHIPS = 2;
const READY: FacetStatus = { status: "ready" };

/**
 * A filter that takes several values of one field: a button with the field's name that opens a list to search and check.
 *
 * **Use it** in a `FilterToolbar` for a field with many values, such as people, practices or statuses.
 * **Not for** one value of a few: use `FilterToggle`. Not for a span of days: use `DateRangeFacet`.
 *
 * `variant="toolbar"` is the dashed button of a filter bar, and `variant="field"` fills a form row. The
 * button shows up to two chosen names and then a count. `status` shows the options loading or failed,
 * and `search` lets the server find them. A chosen value that no option names stays in the list under
 * `unknownLabel`, so the reader can remove it.
 */
export function FacetMultiSelect<TValue extends string | number>({
	title,
	options: named,
	selected,
	onChange,
	variant = "toolbar",
	size,
	id,
	disabled = false,
	className,
	emptyLabel = "No matches. Try a different search.",
	status = READY,
	search,
	onOpen,
	unknownLabel,
}: FacetMultiSelectProps<TValue>) {
	const options =
		unknownLabel === undefined
			? named
			: [
					...selected
						.filter((value) => named.every((option) => option.value !== value))
						.map((value): FacetOption<TValue> => ({ value, label: unknownLabel })),
					...named,
				];
	const selectedOptions = options.filter((option) => selected.includes(option.value));
	const showLabels = selectedOptions.length <= MAX_INLINE_CHIPS;
	const count = `${selectedOptions.length} selected`;
	const empty =
		options.length === 0 && !hasText(search?.query)
			? emptyLabel
			: "No matches. Try a different search.";
	return (
		<Select
			multiple
			id={id}
			items={options.map((option) => ({
				value: option.value,
				label: option.label,
				keywords: hasText(option.description) ? [option.description] : undefined,
			}))}
			value={[...selected]}
			onValueChange={onChange}
			disabled={disabled}
			status={status.status === "ready" ? "idle" : status.status}
			// Only a chosen option can hide. The list tests a new option before it has the new filter.
			filter={search && (({ value }) => !selected.includes(value) || search.found.includes(value))}
			query={search?.query}
			onQueryChange={search?.onQueryChange}
			onLoadMore={search?.onLoadMore}
			onOpenChange={(open) => {
				if (open) {
					onOpen?.();
				}
			}}
		>
			<div className={cn("flex min-w-0 items-center gap-0.5", variant === "field" && "w-full")}>
				<SelectTrigger
					aria-label={title}
					icon={variant === "toolbar" ? null : undefined}
					size={size}
					className={cn(
						variant === "toolbar" ? "data-placeholder:border-dashed" : "flex-1",
						className,
					)}
				>
					{/* With no choice the trigger mutes its text, which here is the facet's title, not a placeholder. */}
					{variant === "toolbar" ? (
						<>
							<PlusCircleIcon aria-hidden className="text-foreground" />
							<span className="shrink-0 text-foreground">{title}</span>
							{selectedOptions.length > 0 && (
								<>
									<Separator
										decorative
										orientation="vertical"
										className="data-[orientation=vertical]:h-4 data-[orientation=vertical]:self-center"
									/>
									<Badge variant="highlight" className={showLabels ? "sm:hidden" : undefined}>
										{count}
									</Badge>
									{showLabels &&
										selectedOptions.map((option) => (
											<Badge
												key={option.value}
												variant="secondary"
												className={cn(
													"hidden min-w-0 shrink sm:inline-flex",
													selectedOptions.length === 1 ? "max-w-56" : "max-w-36",
												)}
											>
												{option.icon && (
													<option.icon aria-hidden className={option.iconClassName} />
												)}
												<span className="truncate" title={option.label}>
													{option.content ?? option.label}
												</span>
											</Badge>
										))}
								</>
							)}
						</>
					) : (
						<span className="min-w-0 truncate text-left">
							<span className="text-foreground">{title}</span>
							{selectedOptions.length > 0 && (
								<span className="text-muted-foreground">
									:{" "}
									{selectedOptions.length === 1 && selectedOptions[0]
										? (selectedOptions[0].content ?? selectedOptions[0].label)
										: count}
								</span>
							)}
						</span>
					)}
				</SelectTrigger>
				<SelectClear aria-label={`Clear ${title.toLowerCase()}`} />
			</div>

			<SelectContent
				align="start"
				alignItemWithTrigger={false}
				className="w-auto max-w-[min(24rem,var(--available-width))] min-w-[max(14rem,var(--anchor-width))]"
				aria-label={`${title} filters`}
			>
				<SelectInput placeholder="Search…" aria-label={`Search ${title.toLowerCase()} options`} />
				<SelectEmpty>{status.status === "ready" ? empty : null}</SelectEmpty>
				<SelectList aria-label={`${title} options`}>
					{options.map((option) => (
						<SelectItem key={option.value} value={option.value} label={option.label}>
							{option.icon && (
								<option.icon
									aria-hidden
									className={cn("size-3.5 shrink-0", option.iconClassName)}
								/>
							)}
							<span className="min-w-0 wrap-anywhere whitespace-normal">
								{option.content ?? option.label}
								{hasText(option.description) && (
									<span className="ml-1.5 text-xs text-muted-foreground">
										{option.descriptionContent ?? option.description}
									</span>
								)}
							</span>
						</SelectItem>
					))}
				</SelectList>
				{/* A mounted SelectStatus keeps UI SDK from announcing results, so only a failure has one. */}
				{status.status === "loading" && (
					<p className="px-2 py-1.5 text-sm text-muted-foreground">Loading…</p>
				)}
				{status.status === "error" && <SelectStatus>{status.failure}</SelectStatus>}
			</SelectContent>
		</Select>
	);
}
