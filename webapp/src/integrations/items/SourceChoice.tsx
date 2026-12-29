import { type ComponentProps, useId } from "react";
import { Checkbox } from "@/components/ui/checkbox";
import { Label } from "@/components/ui/label";
import type { Source } from "./grammar";
import { SourceLabel } from "./SourceLabel";

/** A controlled filter choice. The parent keeps the selection by stable source ID. */
export function SourceChoice({
	source,
	checked,
	onCheckedChange,
}: {
	source: Source;
	checked: boolean;
	onCheckedChange: NonNullable<ComponentProps<typeof Checkbox>["onCheckedChange"]>;
}) {
	const id = useId();

	return (
		<div className="flex min-w-0 items-center gap-2">
			<Checkbox id={id} checked={checked} onCheckedChange={onCheckedChange} />
			<Label htmlFor={id} className="min-w-0 gap-1.5 py-2">
				<SourceLabel source={source} />
			</Label>
		</div>
	);
}
