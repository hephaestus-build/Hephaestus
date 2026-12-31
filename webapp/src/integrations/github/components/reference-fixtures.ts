import { refProps, type RefProps } from "@/integrations/items/ItemReference";
import { samples } from "@/stories/integrations/ladder-examples";

export function referenceExample(level: "short" | "rich" | "preview" | "evidence"): RefProps {
	const sample = samples.find((item) => item.prefix === "GH");
	const props = sample && refProps(sample.to, level, sample.facts);
	if (!props) {
		throw new Error(`Missing GitHub example for ${level}`);
	}
	return props;
}
