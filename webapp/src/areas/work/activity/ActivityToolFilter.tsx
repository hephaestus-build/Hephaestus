import type { ProviderOrigin } from "@/api/types.gen";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	requireSelection,
} from "@/components/ui/select";
import { SourceLabel } from "@/integrations/items/SourceLabel";
import { byProvider } from "@/integrations/registry";

interface ActivityToolFilterProps {
	choices: readonly ProviderOrigin[];
	selected?: ProviderOrigin;
	onChange: (source?: string) => void;
}
const allTools = { value: "", label: "All tools" };

export function ActivityToolFilter({ choices, selected, onChange }: ActivityToolFilterProps) {
	if (choices.length < 2) {
		return null;
	}
	const options = toolOptions(choices);
	const current = options.find((item) => item.value === selected?.sourceKey);
	return (
		<Select
			items={[allTools, ...options]}
			value={current?.value ?? allTools.value}
			onValueChange={requireSelection((value) =>
				onChange(value === allTools.value ? undefined : value),
			)}
		>
			<SelectTrigger aria-label="Tool" size="sm" className="max-w-60 font-normal">
				{current ? <SourceLabel source={current.source} /> : allTools.label}
			</SelectTrigger>
			<SelectContent align="start" aria-label="Tool">
				<SelectItem value={allTools.value}>{allTools.label}</SelectItem>
				{options.map(({ value, source }) => (
					<SelectItem key={value} value={value}>
						<SourceLabel source={source} />
					</SelectItem>
				))}
			</SelectContent>
		</Select>
	);
}

export function toolOptions(choices: readonly ProviderOrigin[]) {
	return choices.map((origin) => {
		const tool = byProvider.get(origin.provider);
		const related = choices.filter((item) => item.provider === origin.provider);
		const peers = related.filter((item) => item.host === origin.host && item.name === origin.name);
		const ordinal = peers.findIndex((item) => item.sourceKey === origin.sourceKey) + 1;
		const base = related.length > 1 ? origin.name : (tool?.name ?? origin.name);
		const name = peers.length > 1 ? `${base} (${ordinal})` : base;
		const server = related.length > 1 ? origin.host : undefined;
		return {
			value: origin.sourceKey,
			label: [name, server].filter(Boolean).join(" "),
			source: {
				provider: origin.provider,
				mark: tool?.mark,
				name,
				server,
				connectionId: undefined,
			},
		};
	});
}
