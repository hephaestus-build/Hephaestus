import type { ChangeDetails } from "@ui-sdk/core";
import { type LucideIcon, PlusCircleIcon } from "lucide-react";
import type { ReactNode } from "react";

import { cn } from "cn";
import type { Glyph } from "@/components/patterns/status/status-def";
import { Badge } from "@/components/ui/badge";
import { Select, SelectContent, SelectItem, SelectTrigger } from "@/components/ui/select";
import { SelectClear, SelectEmpty, SelectInput, SelectList } from "@/components/ui/select-search";
import { Separator } from "@/components/ui/separator";
import { hasText } from "@/lib/text";

export interface FacetOption<TValue extends string | number = string> {
	value: TValue;
	label: string;
	/** Noninteractive display of the label. Keep the text for search and accessible names. */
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
}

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

export function FacetMultiSelect<TValue extends string | number>({
	title,
	options,
	selected,
	onChange,
	variant = "toolbar",
	size,
	id,
	disabled = false,
	className,
	emptyLabel = "No matches. Try a different search.",
}: FacetMultiSelectProps<TValue>) {
	const selectedOptions = options.filter((option) => selected.includes(option.value));
	const showLabels = selectedOptions.length <= MAX_INLINE_CHIPS;
	const count = `${selectedOptions.length} selected`;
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
				<SelectEmpty>
					{options.length === 0 ? emptyLabel : "No matches. Try a different search."}
				</SelectEmpty>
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
			</SelectContent>
		</Select>
	);
}
