import { refProps, type RefProps } from "@/integrations/items/ItemReference";
import { samples } from "@/stories/integrations/ladder-examples";

export function referenceExample(level: "short" | "rich" | "preview" | "evidence"): RefProps {
	const document = samples.find(({ prefix }) => prefix === "OL");
	const props = document && refProps(document.to, level, document.facts);
	if (!props) {
		throw new Error("The Outline example has no document or recorded passage.");
	}
	return props;
}
