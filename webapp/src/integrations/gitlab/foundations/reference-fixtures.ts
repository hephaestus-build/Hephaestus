import { refProps, type RefProps } from "@/integrations/items/ItemReference";
import { samples } from "@/stories/integrations/ladder-examples";

export function referenceExample(level: "short" | "rich" | "preview" | "evidence"): RefProps {
	const sample = samples.find(({ prefix }) => prefix === "GL");
	const props = sample && refProps(sample.to, level, sample.facts);
	if (!props) {
		throw new Error(`Missing GitLab example for ${level}`);
	}
	return props;
}
