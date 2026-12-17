import type { ChangeDetails } from "@ui-sdk/core";
import { ChevronsUpDownIcon, type LucideIcon, PlusCircleIcon } from "lucide-react";
import type { ReactNode } from "react";

import { cn } from "cn";
import type { BrandIcon } from "@/components/icons/brand";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	Combobox,
	ComboboxContent,
	ComboboxEmpty,
	ComboboxIcon,
	ComboboxItem,
	ComboboxItemIndicator,
	ComboboxList,
	ComboboxSearchInput,
	ComboboxSeparator,
	ComboboxTrigger,
} from "@/components/ui/combobox";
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
	/**
	 * `details` is UI SDK's: its `source` says how the change came, and `cancel()` refuses it. The
	 * Clear button is no UI SDK change, so it sends none.
	 */
	onChange: (values: TValue[], details?: ChangeDetails) => void;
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
		<Combobox
			multiple
			items={options}
			value={selectedOptions}
			isItemEqualToValue={(option, value) => option.value === value.value}
			onValueChange={(next: FacetOption<TValue>[], details) =>
				onChange(
					next.map((option) => option.value),
					details,
				)
			}
			itemToSearchText={(option) =>
				hasText(option.description) ? `${option.label} ${option.description}` : option.label
			}
			itemToStringLabel={(option) => option.label}
			disabled={disabled}
		>
			<ComboboxTrigger
				id={id}
				type="button"
				disabled={disabled}
				className={cn(
					variant === "toolbar"
						? "h-8 max-w-full border-dashed font-normal"
						: "w-full justify-between font-normal",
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
					<>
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
						<ComboboxIcon>
							<ChevronsUpDownIcon className="size-4 shrink-0 opacity-50" aria-hidden />
						</ComboboxIcon>
					</>
				)}
			</ComboboxTrigger>

			<ComboboxContent align="start" className="min-w-56" aria-label={`${title} filters`}>
				<ComboboxSearchInput
					placeholder="Search…"
					aria-label={`Search ${title.toLowerCase()} options`}
				/>
				<ComboboxEmpty>
					{options.length === 0 ? emptyLabel : "No matches. Try a different search."}
				</ComboboxEmpty>
				{/* The list is its own `role="listbox"`, so labelling the popup around it does not name
				    it: a screen reader arriving on the options hears "listbox" and nothing else. Every
				    other combobox in the app already labels its list; this one did not. */}
				<ComboboxList aria-label={`${title} options`}>
					{(option: FacetOption<TValue>) => (
						<ComboboxItem key={option.value} value={option}>
							<ComboboxItemIndicator />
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
						</ComboboxItem>
					)}
				</ComboboxList>
				{footer !== undefined && (
					<>
						<ComboboxSeparator />
						<div className="px-2 py-1">{footer}</div>
					</>
				)}
				{selectedOptions.length > 0 && (
					<>
						<ComboboxSeparator />
						<Button
							variant="ghost"
							size="sm"
							className="h-8 w-full font-normal"
							onClick={() => onChange([])}
						>
							Clear selection
						</Button>
					</>
				)}
			</ComboboxContent>
		</Combobox>
	);
}
