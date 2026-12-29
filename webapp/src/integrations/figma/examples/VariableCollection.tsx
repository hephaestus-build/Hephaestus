import { cn } from "cn";
import { Counter } from "@/integrations/figma/components/Counter";
import { VariableValue, type Value } from "@/integrations/figma/components/VariableValue";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import type { Surface } from "./Design";
import v from "./VariableCollection.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

interface Values<T extends Value["type"]> {
	name: string;
	type: T;
	light: Extract<Value, { type: T | "alias" }>;
	dark: Extract<Value, { type: T | "alias" }>;
}
export type Variable = Values<"color"> | Values<"boolean"> | Values<"number"> | Values<"string">;
const symbols = { color: "color", boolean: "boolean", number: "frame", string: "text" } as const;
export function VariableCollection({
	title,
	variables,
	register = "native",
}: Surface & { title: string; variables: readonly Variable[] }) {
	return (
		<div className={cn(s.root, v.collection, register === "native" && s.panel)}>
			<div className={s.split}>
				<strong className={s.inline}>
					<SymbolIcon name="variable" />
					Variables
				</strong>
				<span className={s.inline}>
					{title}
					<Counter value={variables.length} />
				</span>
			</div>
			{variables.length === 0 ? (
				<span className={s.muted}>No variables</span>
			) : (
				variables.map((variable) => (
					<div key={variable.name} className={v.row}>
						<strong className={s.inline}>
							<SymbolIcon name={symbols[variable.type]} size={14} />
							<bdi>{variable.name}</bdi>
						</strong>
						<span>
							<span className={s.subtitle}>Light</span>
							<VariableValue value={variable.light} />
						</span>
						<span>
							<span className={s.subtitle}>Dark</span>
							<VariableValue value={variable.dark} />
						</span>
					</div>
				))
			)}
		</div>
	);
}
