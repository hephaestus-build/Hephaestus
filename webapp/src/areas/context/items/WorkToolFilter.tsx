import type { Tool } from "@/api/types.gen";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
} from "@/components/ui/select";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { SourceLabel } from "@/domain/items/SourceLabel";
import { byProvider } from "@/domain/integrations/registry";

import { toolKey } from "./work-address";

export type WorkToolChoice = Pick<Tool, "key" | "name">;

export interface WorkToolFilterProps {
	/** The tools whose work the reader may see. */
	tools: readonly WorkToolChoice[];
	/** The chosen tools as the address names them, `github`. Without one the page shows every tool. */
	selected?: readonly string[];
	onChange: (tool?: string) => void;
}

const ALL_TOOLS = { value: "", label: "All tools" };
const TRIGGER_ID = "work-tool-filter";

/** Narrows Work to one tool. A workspace with one tool has no choice, so it shows no filter. */
export function WorkToolFilter({ tools, selected, onChange }: WorkToolFilterProps) {
	// Another tool can bring another page, and with it another bar. Its filter takes the focus over.
	const keepFocus = useFocusOnLeave(TRIGGER_ID);
	const count = selected?.length ?? 0;
	if (tools.length < 2 && count === 0) {
		return null;
	}
	const current = count === 1 ? tools.find(({ key }) => toolKey(key) === selected?.[0]) : undefined;
	const everyTool = count === 0 ? ALL_TOOLS.value : null;
	return (
		<Select
			items={[ALL_TOOLS, ...tools.map(({ key, name }) => ({ value: toolKey(key), label: name }))]}
			// An address can name several tools, or one that the reader does not see. Neither is a choice.
			value={current ? toolKey(current.key) : everyTool}
			onValueChange={requireSelection((value) =>
				onChange(value === ALL_TOOLS.value ? undefined : value),
			)}
		>
			<SelectTrigger
				ref={keepFocus}
				id={TRIGGER_ID}
				aria-label="Tool"
				size="sm"
				className="max-w-60 font-normal"
			>
				{current ? <ToolName tool={current} /> : triggerText(count)}
			</SelectTrigger>
			<SelectContent align="start" aria-label="Tool">
				<SelectItem value={ALL_TOOLS.value}>{ALL_TOOLS.label}</SelectItem>
				{tools.map((tool) => (
					<SelectItem key={tool.key} value={toolKey(tool.key)}>
						<ToolName tool={tool} />
					</SelectItem>
				))}
			</SelectContent>
		</Select>
	);
}

function triggerText(count: number) {
	if (count === 0) {
		return ALL_TOOLS.label;
	}
	return count === 1 ? "Unknown tool" : `${count} tools`;
}

function ToolName({ tool: { key, name } }: { tool: WorkToolChoice }) {
	const mark = byProvider.get(key)?.mark;
	return <SourceLabel source={{ provider: key, mark, name }} />;
}
