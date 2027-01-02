import { cn } from "cn";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import { ColorChip, type Swatch } from "./ColorChip";
import s from "@/integrations/figma/foundations/tokens.module.css";

export type Value =
	| { type: "color"; color: Swatch }
	| { type: "boolean"; enabled: boolean }
	| { type: "number"; value: number }
	| { type: "string"; text: string }
	| { type: "alias"; name: string };
export function VariableValue({ value }: { value: Value }) {
	switch (value.type) {
		case "color": {
			return <ColorChip color={value.color} />;
		}
		case "alias": {
			return (
				<span className={cn(s.root, s.choice, s.purple)}>
					<SymbolIcon name="variable" />
					<bdi>{value.name}</bdi>
				</span>
			);
		}
		case "boolean": {
			return (
				<span className={cn(s.root, s.inline)}>
					<SymbolIcon name="boolean" />
					{value.enabled ? "True" : "False"}
				</span>
			);
		}
		case "number": {
			return (
				<bdi dir="ltr" className={s.root}>
					{value.value}
				</bdi>
			);
		}
		case "string": {
			return <bdi className={s.root}>{value.text}</bdi>;
		}
	}
}
