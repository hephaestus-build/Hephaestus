import { cn } from "cn";
import type { ItemEventOption } from "@/api/types.gen";
import { useWorkGlyph } from "@/domain/integrations/artwork";
import { toolByProvider } from "@/domain/integrations/tools";
import { itemKindLabel } from "@/domain/items/item-kinds";
import { useWorkOptions } from "@/domain/items/work-options";
import { andList } from "@/lib/text";

export interface WorkTypeLabelProps {
	itemKind: string | undefined;
	/** Keep the filter's plural or the count in a summary. */
	label?: string;
	/** The instance catalog has event capabilities but no workspace vocabulary. */
	events?: readonly ItemEventOption[];
	fallbackLabel?: string;
	className?: string;
}

/** The kind of work a practice reviews. A shared kind can belong to more than one tool. */
export function WorkTypeLabel({
	itemKind,
	label,
	events,
	fallbackLabel,
	className,
}: WorkTypeLabelProps) {
	const options = useWorkOptions().filter(
		(option) =>
			itemKind !== undefined && (option.kind === itemKind || option.practiceKind === itemKind),
	);
	const providers = [
		...new Set(
			options.length > 0
				? options.map((option) => option.provider)
				: events?.flatMap((event) => event.raisedBy),
		),
	];
	const Icon = useWorkGlyph(itemKind ?? "", providers.length === 1 ? providers[0] : undefined);
	const tools = providers.flatMap((provider) => toolByProvider.get(provider) ?? []);
	const shared = providers.length > 1 && tools.length === providers.length;
	return (
		<span
			className={cn("inline-flex max-w-full min-w-0 items-center gap-1.5 align-middle", className)}
		>
			{shared ? (
				tools.map((tool) => (
					<tool.mark
						key={tool.provider}
						aria-hidden
						className="size-3.5 shrink-0 text-foreground forced-colors:hidden"
					/>
				))
			) : (
				<Icon className="size-3.5 shrink-0 text-muted-foreground" aria-hidden />
			)}
			<span className="min-w-0 wrap-anywhere">
				{label ??
					(options.length === 0 && fallbackLabel !== undefined
						? fallbackLabel
						: itemKindLabel(itemKind, 1, options))}
			</span>
			{shared && (
				<span className="sr-only forced-colors:not-sr-only">
					{" "}
					({andList.format(tools.map((tool) => tool.name))})
				</span>
			)}
		</span>
	);
}
