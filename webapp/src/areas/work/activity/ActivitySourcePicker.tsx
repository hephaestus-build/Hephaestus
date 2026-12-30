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
}

export function ActivitySourcePicker({ choices, selected, onChange }: ActivitySourcePickerProps) {
	if (!selected) {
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
	if (choices.length === 1) {
		return label(selected);
	}
	return (
		<Select
			items={choices.map((choice) => ({
				value: choice.sourceKey,
				label: [choice.name, choice.host].join(" "),
			}))}
			value={selected.sourceKey}
			onValueChange={requireSelection((source) => onChange(source))}
		>
			<SelectTrigger aria-label="Activity source" size="sm">
				{label(selected)}
			</SelectTrigger>
			<SelectContent align="start" aria-label="Activity source">
				{choices.map((choice) => (
					<SelectItem key={choice.sourceKey} value={choice.sourceKey}>
						{label(choice)}
					</SelectItem>
				))}
			</SelectContent>
		</Select>
	);
}
