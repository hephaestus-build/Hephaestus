import { cn } from "cn";
import { LockKeyholeIcon } from "lucide-react";
import type { ReactNode } from "react";

import { TipPopover } from "@/components/patterns/content/TipPopover";
import { FOCUS_RING } from "@/components/ui/focus";
import { PopoverTitle } from "@/components/ui/popover";
import type { ProviderReference } from "@/domain/items/item-reference";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { formatNumber } from "@/lib/numbers";
import { andList } from "@/lib/text";
import { ItemReference, ItemScope, SymbolFor, useRefScope } from "./ItemReference";
import { refProps } from "./ladder";
import { groupCount, groupCounts, groupList, groupText, type RefGroupProps } from "./phrasing";

export type { RefGroupProps } from "./phrasing";

function GroupButton({
	items,
	title = groupCount(items),
	children,
	name,
}: {
	items: readonly ProviderReference[];
	children: ReactNode;
	name: string;
	title?: string;
}) {
	return (
		<TipPopover
			container={document.body}
			trigger={
				<button
					type="button"
					aria-label={name}
					className={cn(
						FOCUS_RING,
						"inline-flex max-w-full cursor-pointer items-center rounded-sm align-middle text-muted-foreground hover:text-highlight hover:underline",
					)}
				/>
			}
			content={
				<>
					<PopoverTitle>{title}</PopoverTitle>
					<ul className="grid gap-2">
						{items.map((to, index) => (
							<li className="min-w-0" key={index}>
								<ItemReference to={to} level="placed" />
							</li>
						))}
					</ul>
				</>
			}
		>
			{children}
		</TipPopover>
	);
}

function GroupContents(props: RefGroupProps) {
	const scope = useRefScope();
	const { variant, items, interactive = true } = props;
	if (variant === "count") {
		if (!interactive) {
			return groupCount(items);
		}
		const groups = groupCounts(items);
		return andList.formatToParts(groups.map((_, index) => String(index))).map(({ type, value }) => {
			if (type === "literal") {
				return value;
			}
			const group = groups[Number(value)];
			if (!group || group.key === "unavailable") {
				return group?.label;
			}
			return (
				<GroupButton key={group.key} items={group.pieces} name={group.label} title={group.label}>
					{group.label}
				</GroupButton>
			);
		});
	}
	const { shown, rest, parts } = groupList(props);
	if (variant === "stack") {
		const name = groupText(props, scope);
		if (!interactive) {
			return name;
		}
		return (
			<GroupButton
				items={items}
				name={rest.length > 0 ? `${name} +${formatNumber(rest.length)}` : name}
			>
				<span className="inline-flex max-w-full flex-wrap -space-x-1.5">
					{shown.map((to, index) => (
						<span key={index} className="rounded-full bg-background ring-2 ring-background">
							{isAvailableReference(to) ? (
								<SymbolFor to={to} />
							) : (
								<LockKeyholeIcon aria-hidden className="size-6" />
							)}
						</span>
					))}
				</span>
				{rest.length > 0 && (
					<span className="ms-1 text-xs tabular-nums">+{formatNumber(rest.length)}</span>
				)}
			</GroupButton>
		);
	}
	return parts.map((part, index) => {
		if (typeof part === "string") {
			return part;
		}
		if ("rest" in part) {
			return interactive ? (
				<GroupButton key="more" name={part.text} items={part.rest}>
					{part.text}
				</GroupButton>
			) : (
				part.text
			);
		}
		const token = refProps(part.to, props.level ?? "short");
		return token && <ItemReference key={index} {...token} interactive={interactive} />;
	});
}

/** The limit affects layout only. A hidden sibling still disambiguates a visible one. */
export function RefGroup(props: RefGroupProps) {
	if (props.items.length === 0) {
		return null;
	}
	return (
		<ItemScope items={props.items}>
			<GroupContents {...props} />
		</ItemScope>
	);
}
