import { refProps, type RefProps } from "@/domain/items/ItemReference";
import type { NativeProps } from "@/domain/integrations/contract/native";
import { samples } from "@/stories/integrations/ladder-examples";

function boardSample(): NativeProps {
	const sample = samples.find((example) => example.prefix === "FG");
	if (!sample) {
		throw new Error("Missing FigJam reference example");
	}
	return { to: sample.to, facts: sample.facts };
}
export const boardLink = boardSample();

export function boardReference(
	level: "short" | "rich" | "preview" | "evidence",
	{ to, facts }: NativeProps = boardLink,
): RefProps {
	const props = refProps(to, level, facts);
	if (!props) {
		throw new Error(`Cannot render the FigJam example at level ${level}`);
	}
	return props;
}
