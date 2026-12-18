import type { ChangeDetails } from "@ui-sdk/core";
import { ChevronsUpDownIcon, type LucideIcon, PlusCircleIcon } from "lucide-react";
import type { ReactNode } from "react";

import { cn } from "cn";
import type { BrandIcon } from "@/components/icons/brand";
import { Badge } from "@/components/ui/badge";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectSeparator,
	SelectTrigger,
} from "@/components/ui/select";
import { SelectClear, SelectEmpty, SelectInput, SelectList } from "@/components/ui/select-search";
import { Separator } from "@/components/ui/separator";
import { hasText } from "@/lib/text";

export interface FacetOption<TValue extends string | number = string> {
	value: TValue;
	label: string;
	description?: string;
	/**
	 * The same icon the value's badge carries elsewhere, so a filter reads as the thing it filters.
	 * Options built from a status registry get this for free; see `statusFacetOptions`.
	 */
	icon?: LucideIcon | BrandIcon;
	/** Tone for `icon`, matching its badge variant. */
	iconClassName?: string;
}

/**
 * A facet whose options are fetched — the workspace's own catalogue rather than a fixed registry —
 * so it can be empty for two different reasons and has to say which.
 *
 * Whoever fetches owes all three fields; the control never learns where they came from. The flags
 * are required rather than optional on purpose: "absent" and `false` would otherwise be two
 * spellings of "loaded fine", and a caller that forgot one would render an empty facet as a
 * finished one.
 *
 * Generic over the option, because a facet that offers people offers a person
 * (`ReviewPeople extends FacetSource<PersonOption>`), not a `{value, label}`.
 */
export interface FacetSource<TOption = FacetOption> {
	options: TOption[];
	loading: boolean;
	isError: boolean;
}

export interface FacetMultiSelectProps<TValue extends string | number> {
	title: string;
	options: FacetOption<TValue>[];
	selected: readonly TValue[];
	/** `details` is UI SDK's: its `reason` and `source` say how the change came, and `cancel()` refuses it. */
	onChange: (values: TValue[], details: ChangeDetails) => void;
	variant?: "toolbar" | "field";
	id?: string;
	disabled?: boolean;
	className?: string;
	emptyLabel?: string;
	/** Below the options, inside the popup: a control that changes which options there are. */
	footer?: ReactNode;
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
	id,
	disabled = false,
	className,
	emptyLabel = "No matches. Try a different search.",
	footer,
}: FacetMultiSelectProps<TValue>) {
	const selectedOptions = options.filter((option) => selected.includes(option.value));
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
					icon={
						variant === "toolbar" ? null : (
							<ChevronsUpDownIcon
								aria-hidden
								className="size-4 shrink-0 text-muted-foreground opacity-50"
							/>
						)
					}
					className={cn(
						variant === "toolbar"
							? "h-8 min-w-0 border-dashed font-normal"
							: "min-w-0 flex-1 justify-between font-normal",
						className,
					)}
				>
					{variant === "toolbar" ? (
						<>
							<PlusCircleIcon aria-hidden />
							{title}
							{selectedOptions.length > 0 && (
								<>
									<Separator
										orientation="vertical"
										className="mx-0.5 data-[orientation=vertical]:h-4"
									/>
									{selectedOptions.length > MAX_INLINE_CHIPS ? (
										<Badge variant="secondary" size="xs">
											{selectedOptions.length} selected
										</Badge>
									) : (
										<>
											{/* A phone shows the count; the chips need the room of a wider screen. */}
											<Badge variant="secondary" size="xs" className="sm:hidden">
												{selectedOptions.length} selected
											</Badge>
											{selectedOptions.map((option) => (
												<Badge
													key={option.value}
													variant="secondary"
													size="xs"
													className="hidden max-w-36 sm:inline-flex"
												>
													{option.icon && (
														<option.icon aria-hidden className={option.iconClassName} />
													)}
													<span className="truncate">{option.label}</span>
												</Badge>
											))}
										</>
									)}
								</>
							)}
						</>
					) : (
						<span className="min-w-0 truncate text-left">
							<span>{title}</span>
							{selectedOptions.length > 0 && (
								<span className="text-muted-foreground">
									:{" "}
									{selectedOptions.length === 1 && selectedOptions[0]
										? selectedOptions[0].label
										: `${selectedOptions.length} selected`}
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
				className="min-w-56"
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
							<span className="min-w-0 truncate">
								{option.label}
								{hasText(option.description) && (
									<span className="ml-1.5 text-xs text-muted-foreground">{option.description}</span>
								)}
							</span>
						</SelectItem>
					))}
				</SelectList>
				{footer !== undefined && (
					<>
						<SelectSeparator />
						<div className="px-2 py-1">{footer}</div>
					</>
				)}
			</SelectContent>
		</Select>
	);
}
