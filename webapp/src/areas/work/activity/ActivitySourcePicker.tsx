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

export interface ActivitySourcePickerProps {
	choices: readonly ProviderOrigin[];
	selected?: ProviderOrigin;
	onChange: (source: string) => void;
	onSelectAll?: () => void;
}

const allSources = { value: "", label: "All sources" };

export function ActivitySourcePicker({
	choices,
	selected,
	onChange,
	onSelectAll,
}: ActivitySourcePickerProps) {
	if (!selected && (!onSelectAll || choices.length < 2)) {
		return null;
	}
	function label(origin: ProviderOrigin) {
		const peers = choices.filter(
			(item) =>
				item.provider === origin.provider && item.host === origin.host && item.name === origin.name,
		);
		const ordinal = peers.findIndex((item) => item.sourceKey === origin.sourceKey) + 1;
		const name = peers.length > 1 ? `${origin.name} (${ordinal})` : origin.name;
		return (
			<SourceLabel
				source={{
					provider: origin.provider,
					mark: byProvider.get(origin.provider)?.mark,
					name,
					server: origin.host,
					connectionId: undefined,
				}}
			/>
		);
	}
	if (choices.length === 1 && selected) {
		return label(selected);
	}
	const items = choices.map((choice) => ({
		value: choice.sourceKey,
		label: [choice.name, choice.host].join(" "),
	}));
	return (
		<Select
			items={onSelectAll ? [allSources, ...items] : items}
			value={selected?.sourceKey ?? allSources.value}
			onValueChange={requireSelection((key) => {
				if (key === allSources.value && onSelectAll) {
					onSelectAll();
				} else {
					onChange(key);
				}
			})}
		>
			<SelectTrigger aria-label="Activity source" size="sm">
				{selected ? label(selected) : allSources.label}
			</SelectTrigger>
			<SelectContent align="start" aria-label="Activity source">
				{onSelectAll && <SelectItem value={allSources.value}>{allSources.label}</SelectItem>}
				{choices.map((choice) => (
					<SelectItem key={choice.sourceKey} value={choice.sourceKey}>
						{label(choice)}
					</SelectItem>
				))}
			</SelectContent>
		</Select>
	);
}
